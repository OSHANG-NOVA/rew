package com.rew.data.vanilla;

import com.rew.RewMod;

import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

/**
 * 原版配方的**热注入器** —— {@code /rew rr} 的执行体。
 *
 * <h2>为什么不用 {@code server.reloadResources()}</h2>
 * 资源重载会 fire {@code AddPackFindersEvent}，而 GTCEu 在
 * {@code CommonProxy.registerPackFinders} 里对 SERVER_DATA 分支做了
 * {@code clearServer + recipeRemoval + recipeAddition} 全套重烘焙 —— 实测 15.6 秒。
 * 本模组要改的原版配方与 GT 的配方库毫无关系，却要连带付这 15.6 秒，完全不可接受。
 *
 * <p>所以这里走 {@link RecipeManager#replaceRecipes(Iterable)}（原版公开方法）：
 * 它只重建 {@code byName} / {@code byType} 两张索引表，**不触发** GT 的 mixin
 * （GT 的 {@code RecipeManagerMixin} 挂在 {@code apply(Map, ResourceManager, ProfilerFiller)} 的
 * {@code @At("TAIL")} 上，只有资源重载才会经过）。代价是 GT 自己的配方查找库
 * 不会因为这次替换而刷新 —— 但我们没动任何 GT 配方，本来也不需要它刷新。
 *
 * <h2>本地单机限定</h2>
 * 用户明确要求「只要单人」：编辑器本身是纯客户端指令，注入也只对
 * {@code mc.getSingleplayerServer()} 生效。没有向服务端发包的通道，也就不存在
 * 「客户端做了配方服务器不认」的错位。
 */
public final class VanillaRecipeInjector {

    /** 当前内存里的原版配方（id → 快照）。UI 的列表就是它。 */
    private static final Map<String, VanillaRecipeSnapshot> RECIPES = new LinkedHashMap<>();

    /** 被禁用的既有原版配方 id（不删除，只是注入时跳过，可随时恢复）。 */
    private static final Set<String> DISABLED = new LinkedHashSet<>();

    /** 上次成功应用到服务端时的指纹，用于判断「有变化才重注入」。 */
    private static volatile String lastAppliedSignature = "";

    /** 是否已经从硬盘/运行库初始化过。 */
    private static volatile boolean loaded = false;

    private VanillaRecipeInjector() {}

    // ------------------------------------------------------------------ 访问

    public static Map<String, VanillaRecipeSnapshot> recipes() {
        return RECIPES;
    }

    @Nullable
    public static VanillaRecipeSnapshot get(String id) {
        return RECIPES.get(id);
    }

    public static void put(VanillaRecipeSnapshot snap) {
        if (snap == null || snap.id == null || snap.id.isEmpty()) return;
        snap.normalize();
        RECIPES.put(snap.id, snap);
    }

    public static void remove(String id) {
        RECIPES.remove(id);
        DISABLED.remove(id);
    }

    public static boolean isDisabled(String id) {
        return DISABLED.contains(id);
    }

    public static void setDisabled(String id, boolean disabled) {
        if (disabled) DISABLED.add(id);
        else DISABLED.remove(id);
    }

    public static Set<String> disabledIds() {
        return DISABLED;
    }

    public static List<VanillaRecipeSnapshot> all() {
        return new ArrayList<>(RECIPES.values());
    }

    // ------------------------------------------------------------------ 初始化

    /**
     * 冷启动初始化：先读硬盘，再看「有没有新增」。
     *
     * <p>用户原话：「下次进游戏只需要检测是否有新增，如果有则增量构建。没有的话直接读去硬盘上的。」
     * 落到代码上就是——
     * <ol>
     *   <li>{@link VanillaRecipeStore#loadIndex()} 为 null（第一次跑 / 格式升级）→ 从硬盘读回
     *       已有的 JSON，作为内存基线；</li>
     *   <li>索引存在 → 同样从硬盘读回。**两种情况的区别只体现在日志与提示上**，
     *       因为「硬盘上的配方」本身就是唯一真相源：内存里不该有任何硬盘没有的东西
     *       （那是上次会话未固化的产物，已经在 {@code /rew ss} 时写过了）。</li>
     * </ol>
     * 也就是说：冷启动永远不重新扫描、不重新烘焙，开销只有读几十个 JSON。
     */
    public static synchronized void loadFromDisk() {
        if (loaded) return;
        loaded = true;
        VanillaRecipeStore.ensureDirs();
        var idx = VanillaRecipeStore.loadIndex();
        Map<String, VanillaRecipeSnapshot> fromDisk = VanillaRecipeStore.loadById();
        RECIPES.clear();
        RECIPES.putAll(fromDisk);
        // 禁用表也要读回来：禁用既有配方时不会写配方文件，所以它只存在于索引里。
        DISABLED.clear();
        if (idx != null && idx.disabled != null) {
            DISABLED.addAll(idx.disabled);
        }
        if (idx == null) {
            RewMod.LOGGER.info("[{}] 配方固化目录无有效索引，读到 {} 条配方（首次固化时写索引）",
                    RewMod.MOD_ID, RECIPES.size());
        } else {
            RewMod.LOGGER.info("[{}] 从硬盘读取 {} 条原版配方（索引 {} 条）",
                    RewMod.MOD_ID, RECIPES.size(), idx.recipes.size());
            // 硬盘有索引但 JSON 少了东西（被手删）：只提示，不擅自补。
            if (idx.recipes.size() != RECIPES.size()) {
                RewMod.LOGGER.warn("[{}] 配方索引与实际文件数量不一致（{} vs {}），下次 /rew ss 会重建索引",
                        RewMod.MOD_ID, idx.recipes.size(), RECIPES.size());
            }
        }
        lastAppliedSignature = signature();
    }

    /** 强制重新读盘（{@code /rew ss} 之后调用，让内存反映最新硬盘状态）。 */
    public static synchronized void reloadFromDisk() {
        loaded = false;
        loadFromDisk();
    }

    /** 把游戏里现有的、本模组能编辑的原版配方吸纳进内存（供「浏览并修改」）。 */
    public static synchronized int absorbExisting(MinecraftServer server) {
        int absorbed = 0;
        for (Recipe<?> r : server.getRecipeManager().getRecipes()) {
            VanillaRecipeSnapshot s = VanillaRecipeWriter.fromRecipe(r);
            if (s == null) continue;
            if (RECIPES.containsKey(s.id)) continue; // 硬盘上的优先，不被运行库覆盖
            s.userAdded = false;
            RECIPES.put(s.id, s);
            absorbed++;
        }
        return absorbed;
    }

    // ------------------------------------------------------------------ 应用

    /** 当前内存状态的内容指纹，用于「有变化才注入」。 */
    public static String signature() {
        StringBuilder sb = new StringBuilder(1024);
        for (String id : DISABLED) {
            sb.append('D').append(id).append('\n');
        }
        // 排序保证同一组配方无论插入顺序都得到同一指纹。
        // 只算「有作用的」——从运行库吸纳来用于浏览的既有配方不参与，
        // 否则光是打开一次界面就会让指纹变化，触发一次无意义的全量替换。
        List<String> ids = new ArrayList<>();
        for (VanillaRecipeSnapshot s : RECIPES.values()) {
            if (isEffective(s)) ids.add(s.id);
        }
        ids.sort(String::compareTo);
        for (String id : ids) {
            sb.append(RECIPES.get(id).fingerprint()).append('\n');
        }
        return Integer.toHexString(sb.toString().hashCode()) + ":" + ids.size() + ":" + DISABLED.size();
    }

    /**
     * 这条配方是否需要「真正写进运行库」。
     *
     * <p>{@code absorbExisting} 会把运行库里所有可编辑的原版配方装进内存供作者浏览，
     * 那些条目是**原样复制**的：把它们再写回去，一来毫无意义，二来有损——
     * 原版 {@code Ingredient} 支持多候选物品和 NBT 谓词，而快照只存一个代表物品，
     * 往返一次就会把「任意木板」变成「橡木木板」。所以只处理新建的与被改过的。
     */
    public static boolean isEffective(VanillaRecipeSnapshot s) {
        return s != null && (s.userAdded || s.modified);
    }

    public static boolean hasChanged() {
        return !signature().equals(lastAppliedSignature);
    }

    /**
     * 把内存里的配方应用进运行中的服务端。
     *
     * <p>做法是**在现有配方集合上覆盖**，而不是清空重灌：
     * <ol>
     *   <li>取 {@code server.getRecipeManager().getRecipes()} 作为基底 —— GT 的几千条配方、
     *       其它模组的配方都在里面，一条不能少；</li>
     *   <li>剔除被禁用的 id；</li>
     *   <li>剔除被本模组接管（同 id 有编辑版本）的 id；</li>
     *   <li>追加内存里所有可转换成功的配方；</li>
     *   <li>{@link RecipeManager#replaceRecipes(Iterable)} + 广播
     *       {@link ClientboundUpdateRecipesPacket}。</li>
     * </ol>
     *
     * @return 实际注入的条数，-1 表示失败
     */
    public static int applyToServer(MinecraftServer server) {
        if (server == null) return -1;

        RecipeManager manager = server.getRecipeManager();
        Collection<Recipe<?>> existing = manager.getRecipes();

        Set<ResourceLocation> overridden = new LinkedHashSet<>();
        for (VanillaRecipeSnapshot s : RECIPES.values()) {
            // 只有真正生效的条目才顶替原配方；纯浏览用的吸纳条目必须原样留在基底里。
            if (!isEffective(s)) continue;
            ResourceLocation rl = ResourceLocation.tryParse(s.id);
            if (rl != null) overridden.add(rl);
        }
        Set<ResourceLocation> disabledRl = new LinkedHashSet<>();
        for (String id : DISABLED) {
            ResourceLocation rl = ResourceLocation.tryParse(id);
            if (rl != null) disabledRl.add(rl);
        }

        List<Recipe<?>> next = new ArrayList<>(existing.size() + RECIPES.size());
        for (Recipe<?> r : existing) {
            ResourceLocation id = r.getId();
            if (disabledRl.contains(id)) continue;
            if (overridden.contains(id)) continue;
            next.add(r);
        }

        int injected = 0;
        for (VanillaRecipeSnapshot snap : RECIPES.values()) {
            if (DISABLED.contains(snap.id)) continue;
            if (!isEffective(snap)) continue; // 纯浏览用的吸纳条目，不写回
            try {
                Recipe<?> r = VanillaRecipeWriter.toRecipe(snap);
                if (r != null) {
                    next.add(r);
                    injected++;
                }
            } catch (Exception e) {
                // 单条失败不能拖整批下水：跳过并让作者知道是哪条。
                RewMod.LOGGER.warn("[{}] 配方 {} 注入失败，已跳过: {}",
                        RewMod.MOD_ID, snap.id, e.toString());
            }
        }

        manager.replaceRecipes(next);

        // 同步客户端：原版换配方后必须发包，否则合成书/JEI 还是旧的，单机也一样。
        try {
            ClientboundUpdateRecipesPacket packet =
                    new ClientboundUpdateRecipesPacket(manager.getRecipes());
            server.getPlayerList().broadcastAll(packet);
        } catch (Exception e) {
            RewMod.LOGGER.warn("[{}] 同步配方到客户端失败: {}", RewMod.MOD_ID, e.toString());
        }

        lastAppliedSignature = signature();
        RewMod.LOGGER.info("[{}] 原版配方热注入完成：基底 {} 条，注入 {} 条，禁用 {} 条 → 共 {} 条",
                RewMod.MOD_ID, existing.size(), injected, disabledRl.size(), manager.getRecipes().size());
        return injected;
    }

    /** 有变化才注入。{@code /rew rr} 与自动钩子都走这里。 */
    public static int applyIfChanged(MinecraftServer server) {
        if (!hasChanged()) return 0;
        return applyToServer(server);
    }

    /** 硬盘是否已经读过（决定 {@code /rew ss} 要不要先补一次读）。 */
    public static boolean isLoaded() {
        return loaded;
    }

    /** 打出一次基线，避免首次进入世界时被判定为「有变化」而白注入一遍。 */
    public static void markApplied() {
        lastAppliedSignature = signature();
    }

    /**
     * 供 {@code /rew info} 与调试用的一行摘要。
     */
    public static String describe() {
        var diff = VanillaRecipeStore.diff(RECIPES.values());
        return "内存 " + RECIPES.size() + " 条（禁用 " + DISABLED.size() + "），"
                + "硬盘差异：" + diff;
    }
}
