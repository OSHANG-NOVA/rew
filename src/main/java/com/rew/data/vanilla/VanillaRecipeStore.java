package com.rew.data.vanilla;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.rew.RewMod;

import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * 原版配方的落盘仓库 —— {@code /rew ss} 的「存」与冷启动的「读」。
 *
 * <h2>目录布局</h2>
 * <pre>
 * &lt;gamedir&gt;/rew-recipe/
 * ├── index.json                  ← 指纹索引：id → 内容指纹，增量判定的唯一依据
 * └── &lt;把 id 里的 : 与 / 换成 _&gt;.json
 * </pre>
 *
 * <p><strong>刻意不是数据包结构。</strong>早先版本用 {@code data/<ns>/recipes/<path>.json}
 * 并附 {@code pack.mcmeta}，好处是能直接丢进 {@code datapacks/}。但那等于让游戏自己再解析
 * 一遍我们刚写完的东西：读盘要 walk 三层目录、路径拼接一路拆 namespace，而这份数据只有
 * 本模组会读。改成扁平文件名后，读一遍就是「列一个目录 + 逐个 parse」，
 * 名字本身就是配方 id，不需要从路径反推。
 *
 * <h2>为什么单独存 index.json</h2>
 * 冷启动时要比「硬盘上的配方」与「游戏里现在的配方」有没有差异。逐条反序列化再比内容
 * 代价与直接读文件差不多，但**指纹表可以只读一个文件就完成判定**，命中「无新增」时
 * 连配方目录都不必打开——这正是用户要的「没有就直接读取硬盘上的」。
 */
public final class VanillaRecipeStore {

    /** 索引格式版本。改 index.json 结构时 +1，旧索引会被当作「没有缓存」。 */
    public static final int FORMAT_VERSION = 1;

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private VanillaRecipeStore() {}

    // ------------------------------------------------------------------ 路径

    public static Path dir() {
        return FMLPaths.GAMEDIR.get().resolve("rew-recipe");
    }

    public static Path indexFile() {
        return dir().resolve("index.json");
    }

    /** 配方 JSON 全放在 dir() 根下，扁平命名；本常量仅供文档/测试引用。 */
    public static Path dataDir() {
        return dir();
    }

    /**
     * 配方 id → 扁平文件名。
     *
     * <p>{@code minecraft:oak_planks} → {@code minecraft_oak_planks.json}。
     * 冒号换成下划线是唯一必需的处理（Windows 文件名不允许冒号）；
     * 斜杠也一并换掉，好在有些模组会用 {@code ns:path/sub_path} 这种 id。
     * 还原时靠 {@link #idFromFileName(String)} 把第一个下划线换回冒号。
     */
    public static Path fileOf(String recipeId) {
        return dir().resolve(fileNameOf(recipeId));
    }

    public static String fileNameOf(String recipeId) {
        String flat = recipeId.replace(':', '_').replace('/', '_').replace('\\', '_');
        return flat + ".json";
    }

    /**
     * 扁平文件名 → 配方 id。
     *
     * <p>只把**第一个**下划线换回冒号：namespace 里不会有下划线以外的分隔符，
     * 而 path 部分的下划线必须原样保留（{@code minecraft:oak_planks} 不能变成
     * {@code minecraft:oak:planks}）。{@code index.json} 不在此列，调用方需自行跳过。
     */
    public static String idFromFileName(String fileName) {
        String base = fileName.endsWith(".json")
                ? fileName.substring(0, fileName.length() - 5) : fileName;
        int us = base.indexOf('_');
        return us > 0 ? base.substring(0, us) + ":" + base.substring(us + 1) : base;
    }

    /**
     * 建好 {@code rew-recipe/}，返回是否新建。
     *
     * <p>不再写 {@code pack.mcmeta} —— 这个目录不是数据包，是本模组自己的缓存目录。
     */
    public static boolean ensureDirs() {
        boolean created = !Files.isDirectory(dir());
        try {
            Files.createDirectories(dir());
            // 老版本留下的数据包布局（data/ 与 pack.mcmeta）如果还在，清掉，
            // 否则那些文件会永远躺在那里迷惑用户，还可能被误当成有效数据。
            removeLegacyLayout();
        } catch (IOException e) {
            RewMod.LOGGER.error("[{}] 创建配方固化目录失败: {}", RewMod.MOD_ID, e.toString());
            return false;
        }
        return created;
    }

    /** 删掉 0.3.5 及更早版本的 {@code data/} 子树与 {@code pack.mcmeta}。 */
    private static void removeLegacyLayout() {
        try {
            Path legacyMeta = dir().resolve("pack.mcmeta");
            if (Files.isRegularFile(legacyMeta)) Files.deleteIfExists(legacyMeta);
            Path legacyData = dir().resolve("data");
            if (Files.isDirectory(legacyData)) {
                List<Path> doomed = new ArrayList<>();
                try (Stream<Path> walk = Files.walk(legacyData)) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(doomed::add);
                }
                for (Path p : doomed) {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                        // 删不掉就算了：不阻断固化，只是留了些垃圾。
                    }
                }
                RewMod.LOGGER.info("[{}] 已清理旧版数据包布局 {}", RewMod.MOD_ID, legacyData);
            }
        } catch (IOException e) {
            RewMod.LOGGER.warn("[{}] 清理旧版布局失败: {}", RewMod.MOD_ID, e.toString());
        }
    }

    // ------------------------------------------------------------------ 读写

    /** 索引文件。{@code recipes} 的键是配方 id，值是 {@link VanillaRecipeSnapshot#fingerprint()}。 */
    public static final class Index {

        public int version = FORMAT_VERSION;
        public String modVersion = "";
        public String gtVersion = "";
        public String mcVersion = "";
        public long timestamp;
        /** 用 TreeMap 保证落盘顺序稳定，diff 好看、指纹也稳定。 */
        public Map<String, String> recipes = new TreeMap<>();
        /**
         * 被禁用的配方 id（含既有配方）。
         *
         * <p>单独存一份的原因：禁用既有配方时**不写配方文件**（那条配方本来就在游戏里，
         * 重写一遍等于把它从「游戏资源」变成「本模组的资产」，模组一卸就没了）。
         * 所以「禁用」这个动作必须有自己的落盘位置，否则固化之后重启就失效。
         */
        public List<String> disabled = new ArrayList<>();

        /**
         * 本模组新建的配方 id。
         *
         * <p>来源标记存在这里而不是写进配方 JSON：{@code data/} 整个目录是一个**合法数据包**，
         * 玩家可能直接把它丢进 {@code datapacks/} 由原版加载。往配方 JSON 里塞自定义键
         * 虽然原版 codec 会忽略，但会让文件不再是「干净的数据包配方」，对拍/工具就容易出岔子。
         * 索引文件是本模组的私有元数据，放这里最合适。
         */
        public List<String> userAdded = new ArrayList<>();

        /**
         * 全量镜像下来的配方 id（{@code /rew ss all} 写的）。
         *
         * <p>这些文件是**游戏自带原配方的磁盘副本**，用途是冷启动免扫描 / 人工比对 / 备份，
         * 不是「我要覆盖它」。所以它们在 {@link com.rew.data.vanilla.VanillaRecipeInjector}
         * 眼里既不是 {@code userAdded} 也不是 {@code modified}，不会被注入回运行库 ——
         * 否则一次全量固化就会把所有「任意木板」这类多候选材料压成单一物品再顶替原配方。
         */
        public List<String> mirrored = new ArrayList<>();

        /** 上一次是不是做了全量镜像（供 info / 冷启动判断用）。 */
        public boolean fullMirror;

        public boolean isUsable() {
            return version == FORMAT_VERSION && recipes != null;
        }
    }

    /** 读索引；不存在或损坏返回 null（调用方据此决定「必须全量重建」）。 */
    public static Index loadIndex() {
        Path f = indexFile();
        if (!Files.isRegularFile(f)) return null;
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            Index idx = GSON.fromJson(r, Index.class);
            if (idx == null || !idx.isUsable()) {
                RewMod.LOGGER.warn("[{}] 配方索引格式不符（{} → 需要重扫）", RewMod.MOD_ID, FORMAT_VERSION);
                return null;
            }
            return idx;
        } catch (Exception e) {
            RewMod.LOGGER.warn("[{}] 读取配方索引失败: {}", RewMod.MOD_ID, e.toString());
            return null;
        }
    }

    /**
     * 把内存里的配方写成索引 + 逐条 JSON。返回写出的条数。
     *
     * <p><strong>只写 {@code userAdded} 的配方。</strong>从运行库吸纳来的既有配方不写文件：
     * 它们本来就在游戏里，写一遍只是把「游戏自带的资源」复制成「本模组的私有资产」，
     * 既占体积又让玩家卸掉模组后配方凭空消失。既有配方需要改的时候，作者会在编辑器里
     * 动它，此时它仍标着 {@code userAdded=false}——那类「覆盖」会以同 id 写入，
     * 由 {@link com.rew.data.vanilla.VanillaRecipeInjector} 在应用时顶替原配方。
     *
     * <p>禁用表（含禁用的既有配方）无条件写入：它体积小，而且是纯本模组的状态。
     */
    public static int saveAll(Iterable<VanillaRecipeSnapshot> snaps) {
        return saveAll(snaps, null);
    }

    /**
     * @param disabledIds 需要一起落盘的禁用 id；{@code null} 表示保留索引里原有的禁用表
     */
    public static int saveAll(Iterable<VanillaRecipeSnapshot> snaps, Collection<String> disabledIds) {
        return saveAll(snaps, disabledIds, false);
    }

    /**
     * @param disabledIds 需要一起落盘的禁用 id；{@code null} 表示保留索引里原有的禁用表
     * @param full        {@code true} = 全量镜像（{@code /rew ss all}）：**所有**能转成原版
     *                    配方的条目都写盘，包括从运行库吸纳来的既有配方。这些条目记进
     *                    {@link Index#mirrored}，不带 {@code userAdded}/{@code modified} 语义，
     *                    所以不会被当成「覆盖」注入回运行库。
     */
    public static int saveAll(Iterable<VanillaRecipeSnapshot> snaps, Collection<String> disabledIds,
                              boolean full) {
        if (!ensureDirs()) return 0;
        Index previous = loadIndex();
        Index idx = new Index();
        idx.modVersion = RewMod.modVersion();
        idx.gtVersion = RewMod.gtVersion();
        idx.mcVersion = "1.20.1";
        idx.timestamp = System.currentTimeMillis();
        idx.fullMirror = full;
        if (disabledIds != null) {
            idx.disabled = new ArrayList<>(new TreeSet<>(disabledIds));
        } else if (previous != null && previous.disabled != null) {
            idx.disabled = new ArrayList<>(previous.disabled);
        }
        // 非全量保存时，把上一次的镜像条目原样继承下来。
        // 不继承的话 pruneOrphans 会把它们当成孤Orphan删掉——用户先 /rew ss all 再 /rew ss，
        // 一千多个镜像文件就没了，而索引里也已经不记得它们。
        if (!full && previous != null && previous.mirrored != null) {
            for (String mid : previous.mirrored) {
                if (mid == null || mid.isEmpty()) continue;
                idx.mirrored.add(mid);
                String fp = previous.recipes == null ? null : previous.recipes.get(mid);
                if (fp != null) idx.recipes.put(mid, fp);
            }
        }

        int written = 0;
        for (VanillaRecipeSnapshot s : snaps) {
            if (s == null || s.id == null || s.id.isEmpty()) continue;
            s.normalize();
            boolean changes = s.userAdded || s.modified;
            // 既有且没改过 → 默认不落盘（见方法注释）；全量模式才照抄一份。
            if (!changes && !full) continue;
            try {
                Path f = fileOf(s.id);
                Files.createDirectories(f.getParent());
                JsonObject json;
                try {
                    json = VanillaRecipeWriter.toJson(s);
                } catch (VanillaRecipeWriter.BadRecipeException e) {
                    // 半成品（没设产物 / 没材料）不落盘，避免下次进游戏时炸在加载阶段。
                    RewMod.LOGGER.debug("[{}] 跳过不完整的配方 {}: {}",
                            RewMod.MOD_ID, s.id, e.getMessage());
                    continue;
                }
                writeText(f, GSON.toJson(json));
                idx.recipes.put(s.id, s.fingerprint());
                // 这条原来只是镜像，现在被用户改过了：从镜像表里摘掉，
                // 否则读回时会被当成「纯副本」而不注入，改动就白费了。
                idx.mirrored.remove(s.id);
                if (s.userAdded) {
                    idx.userAdded.add(s.id);
                } else if (!changes) {
                    // 纯镜像：既不是新建也不是覆盖，单独记一份，注入时会被跳过。
                    idx.mirrored.add(s.id);
                }
                written++;
            } catch (Exception e) {
                RewMod.LOGGER.warn("[{}] 写出配方 {} 失败: {}", RewMod.MOD_ID, s.id, e.toString());
            }
        }
        // 磁盘上残留了这次没写到的旧文件（配方被删了）：一并清掉，否则下次读回来又出现。
        pruneOrphans(idx.recipes.keySet());
        try {
            writeText(indexFile(), GSON.toJson(idx));
        } catch (IOException e) {
            RewMod.LOGGER.error("[{}] 写配方索引失败: {}", RewMod.MOD_ID, e.toString());
        }
        return written;
    }

    /** 删掉目录下不在 {@code keep} 里的配方 JSON（只删本模组自己写的那一层）。 */
    private static void pruneOrphans(Set<String> keep) {
        Path root = dataDir();
        if (!Files.isDirectory(root)) return;
        List<Path> doomed = new ArrayList<>();
        try (Stream<Path> list = Files.list(root)) {
            list.filter(p -> Files.isRegularFile(p)
                            && p.toString().endsWith(".json")
                            && !p.getFileName().toString().equals("index.json"))
                    .forEach(p -> {
                        if (!keep.contains(idFromFileName(p.getFileName().toString()))) doomed.add(p);
                    });
        } catch (IOException e) {
            RewMod.LOGGER.warn("[{}] 扫描孤立配方文件失败: {}", RewMod.MOD_ID, e.toString());
            return;
        }
        for (Path p : doomed) {
            try {
                Files.deleteIfExists(p);
            } catch (IOException e) {
                RewMod.LOGGER.warn("[{}] 删除孤立配方文件 {} 失败: {}",
                        RewMod.MOD_ID, p.getFileName(), e.toString());
            }
        }
    }

    /**
     * 从硬盘读回全部配方。
     *
     * <p>读的是目录下的扁平 JSON 原文再反解成快照 —— 刻意不复用
     * {@code index.json} 里的指纹来构造对象，因为指纹是**校验用**的（能比对但重建不了内容）。
     */
    public static List<VanillaRecipeSnapshot> loadAll() {
        List<VanillaRecipeSnapshot> out = new ArrayList<>();
        Path root = dataDir();
        if (!Files.isDirectory(root)) return out;
        try (Stream<Path> list = Files.list(root)) {
            list.filter(p -> Files.isRegularFile(p)
                            && p.toString().endsWith(".json")
                            && !p.getFileName().toString().equals("index.json"))
                    .sorted()
                    .forEach(p -> {
                        VanillaRecipeSnapshot s = readOne(p);
                        if (s != null) out.add(s);
                    });
        } catch (IOException e) {
            RewMod.LOGGER.warn("[{}] 遍历配方目录失败: {}", RewMod.MOD_ID, e.toString());
        }
        return out;
    }

    private static VanillaRecipeSnapshot readOne(Path file) {
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonObject json = JsonParser.parseReader(r).getAsJsonObject();
            return fromJson(file, json);
        } catch (Exception e) {
            RewMod.LOGGER.warn("[{}] 读取配方文件 {} 失败: {}",
                    RewMod.MOD_ID, file.getFileName(), e.toString());
            return null;
        }
    }

    /**
     * 数据包 JSON → 快照。
     *
     * <p>这是 {@link VanillaRecipeWriter#toJson(VanillaRecipeSnapshot)} 的逆运算，
     * 但**刻意不追求万能**：只认本模组自己写出的那种结构（item/count/nbt、ingredient/tag、
     * 数组形态的 ingredient），足以支持「读回自己存的东西」。玩家手写的数据包配方
     * 走的是游戏自己的加载器，不经过这里。
     */
    private static VanillaRecipeSnapshot fromJson(Path file, JsonObject json) {
        VanillaRecipeSnapshot s = new VanillaRecipeSnapshot();
        s.id = idFromPath(file);
        s.type = json.has("type") ? json.get("type").getAsString() : VanillaRecipeSnapshot.T_SHAPED;
        if (!VanillaRecipeSnapshot.ALL_TYPES.contains(s.type)) return null;
        s.group = json.has("group") ? json.get("group").getAsString() : "";
        s.category = json.has("category") ? json.get("category").getAsString() : "misc";
        s.userAdded = false;

        if (json.has("result")) {
            var res = json.get("result");
            if (res.isJsonObject()) {
                JsonObject o = res.getAsJsonObject();
                s.resultId = o.has("item") ? o.get("item").getAsString()
                        : (o.has("id") ? o.get("id").getAsString() : "");
                s.resultCount = o.has("count") ? o.get("count").getAsInt() : 1;
                if (o.has("nbt")) {
                    s.resultNbt = o.get("nbt").toString();
                }
            } else {
                // 切石机：result 直接是物品 id。
                s.resultId = res.getAsString();
                s.resultCount = json.has("count") ? json.get("count").getAsInt() : 1;
            }
        }

        switch (s.type) {
            case VanillaRecipeSnapshot.T_SHAPED -> {
                JsonObject key = json.has("key") ? json.getAsJsonObject("key") : new JsonObject();
                var pattern = json.getAsJsonArray("pattern");
                s.width = 1;
                s.height = pattern == null ? 1 : Math.max(1, pattern.size());
                for (int row = 0; row < s.height && row < 3; row++) {
                    String line = pattern.get(row).getAsString();
                    s.width = Math.max(s.width, Math.min(3, line.length()));
                    for (int col = 0; col < line.length() && col < 3; col++) {
                        char c = line.charAt(col);
                        if (c == ' ') continue;
                        if (key.has(String.valueOf(c))) {
                            s.setSlot(row, col, ingredientKeyOf(key.get(String.valueOf(c))));
                        }
                    }
                }
                if (json.has("show_notification")) {
                    s.showNotification = json.get("show_notification").getAsBoolean();
                }
            }
            case VanillaRecipeSnapshot.T_SHAPELESS -> {
                var ings = json.getAsJsonArray("ingredients");
                if (ings != null) {
                    for (int i = 0; i < ings.size() && i < 9; i++) {
                        s.grid[i] = ingredientKeyOf(ings.get(i));
                    }
                }
                s.width = 3;
                s.height = 3;
            }
            case VanillaRecipeSnapshot.T_SMELTING, VanillaRecipeSnapshot.T_BLASTING,
                 VanillaRecipeSnapshot.T_SMOKING -> {
                if (json.has("ingredient")) s.grid[0] = ingredientKeyOf(json.get("ingredient"));
                if (json.has("experience")) s.experience = json.get("experience").getAsFloat();
                if (json.has("cookingtime")) s.cookingTime = json.get("cookingtime").getAsInt();
                else if (json.has("cooking_time")) s.cookingTime = json.get("cooking_time").getAsInt();
                s.width = 1;
                s.height = 1;
            }
            case VanillaRecipeSnapshot.T_STONECUTTING -> {
                if (json.has("ingredient")) s.grid[0] = ingredientKeyOf(json.get("ingredient"));
                s.width = 1;
                s.height = 1;
            }
            case VanillaRecipeSnapshot.T_SMITHING -> {
                if (json.has("template")) s.grid[0] = ingredientKeyOf(json.get("template"));
                if (json.has("base")) s.grid[1] = ingredientKeyOf(json.get("base"));
                if (json.has("addition")) s.grid[2] = ingredientKeyOf(json.get("addition"));
                s.width = 1;
                s.height = 1;
            }
            default -> {
                return null;
            }
        }
        return s.normalize();
    }

    /** {@code {"tag": "..."}} / {@code {"item": "..."}} / {@code [ ... ]} 统一压成格子字符串。 */
    private static String ingredientKeyOf(com.google.gson.JsonElement el) {
        if (el == null || el.isJsonNull()) return null;
        if (el.isJsonArray()) {
            var arr = el.getAsJsonArray();
            return arr.isEmpty() ? null : ingredientKeyOf(arr.get(0));
        }
        if (!el.isJsonObject()) return null;
        JsonObject o = el.getAsJsonObject();
        if (o.has("tag")) return "#" + o.get("tag").getAsString();
        if (o.has("item")) {
            String id = o.get("item").getAsString();
            if (o.has("nbt")) return id + "[" + o.get("nbt").toString() + "]";
            return id;
        }
        return null;
    }

    private static String idFromPath(Path file) {
        // 扁平布局：文件名本身就是 id，只是冒号被换成了下划线。
        return idFromFileName(file.getFileName().toString());
    }

    // ------------------------------------------------------------------ 增量

    /** 一次「硬盘 vs 内存」比对的结论，直接驱动 {@code /rew rr} 的控制台提示。 */
    public static final class Diff {

        public final List<String> added = new ArrayList<>();
        public final List<String> changed = new ArrayList<>();
        public final List<String> removed = new ArrayList<>();

        public boolean isClean() {
            return added.isEmpty() && changed.isEmpty() && removed.isEmpty();
        }

        public int total() {
            return added.size() + changed.size() + removed.size();
        }

        @Override
        public String toString() {
            return "新增 " + added.size() + " / 改动 " + changed.size() + " / 删除 " + removed.size();
        }
    }

    /**
     * 硬盘索引 vs 当前内存配方的差异。
     *
     * <p>索引不可用（第一次跑、格式升级、被手删）时把所有条目都算「新增」——
     * 这正是「没有缓存就全量写一次」的语义。
     */
    public static Diff diff(Iterable<VanillaRecipeSnapshot> current) {
        Diff d = new Diff();
        Map<String, String> now = new TreeMap<>();
        for (VanillaRecipeSnapshot s : current) {
            if (s == null || s.id == null || s.id.isEmpty()) continue;
            now.put(s.id, s.fingerprint());
        }
        Index idx = loadIndex();
        if (idx == null) {
            d.added.addAll(now.keySet());
            return d;
        }
        for (Map.Entry<String, String> e : now.entrySet()) {
            String old = idx.recipes.get(e.getKey());
            if (old == null) d.added.add(e.getKey());
            else if (!old.equals(e.getValue())) d.changed.add(e.getKey());
        }
        for (String id : idx.recipes.keySet()) {
            if (!now.containsKey(id)) d.removed.add(id);
        }
        return d;
    }

    /** 读回全部配方并包装成 {@code id → 快照}（保持插入顺序，便于 UI 列表稳定）。 */
    /**
     * 按 id 读回全部配方。
     *
     * <p>读回后按索引里的 {@code userAdded} 表回填来源标记 —— 配方 JSON 本身是
     * 「干净的数据包配方」，不带本模组的元数据。不回填的话，从硬盘读回来的新建配方会被
     * 当成既有配方，下一次 {@code /rew ss} 就被「非新建不落盘」过滤掉，看起来像固化失效。
     */
    public static Map<String, VanillaRecipeSnapshot> loadById() {
        Index idx = loadIndex();
        java.util.Set<String> userAddedIds = idx == null || idx.userAdded == null
                ? java.util.Set.of() : new java.util.HashSet<>(idx.userAdded);
        java.util.Set<String> mirroredIds = idx == null || idx.mirrored == null
                ? java.util.Set.of() : new java.util.HashSet<>(idx.mirrored);
        Map<String, VanillaRecipeSnapshot> out = new LinkedHashMap<>();
        for (VanillaRecipeSnapshot s : loadAll()) {
            if (userAddedIds.contains(s.id)) {
                s.userAdded = true;
            } else if (!mirroredIds.contains(s.id)) {
                s.modified = true; // 写了文件的既有配方 = 被覆盖过
            }
            // mirrored 的那批：两个标记都不打 = 纯副本，注入时会被 isEffective 挡掉。
            out.put(s.id, s);
        }
        return out;
    }

    /**
     * 删掉硬盘上的某条配方（含索引条目）。
     *
     * <p>只删文件不删索引会让「索引里还有、文件没了」——下次 {@code /rew ss} 时
     * 这条会被算成「新增」重新写回来，看起来像删不掉。所以两处必须一起改。
     */
    public static boolean delete(String recipeId) {
        if (recipeId == null || recipeId.isEmpty()) return false;
        boolean removed = false;
        try {
            removed = Files.deleteIfExists(fileOf(recipeId));
        } catch (IOException e) {
            RewMod.LOGGER.warn("[{}] 删除配方文件 {} 失败: {}", RewMod.MOD_ID, recipeId, e.toString());
        }
        Index idx = loadIndex();
        boolean touched = false;
        if (idx != null) {
            touched |= idx.recipes.remove(recipeId) != null;
            touched |= idx.userAdded.remove(recipeId);
            touched |= idx.disabled.remove(recipeId);
            touched |= idx.mirrored.remove(recipeId);
        }
        if (touched) {
            try {
                writeText(indexFile(), GSON.toJson(idx));
            } catch (IOException e) {
                RewMod.LOGGER.warn("[{}] 回写配方索引失败: {}", RewMod.MOD_ID, e.toString());
            }
        }
        return removed;
    }

    /** 一行人类可读的路径说明，给界面的空状态提示用。 */
    public static String describePaths() {
        return "硬盘目录 " + dir().toAbsolutePath()
                + "（扁平 JSON，index.json 存指纹与禁用表）";
    }

    private static void writeText(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            w.write(text);
        }
    }
}
