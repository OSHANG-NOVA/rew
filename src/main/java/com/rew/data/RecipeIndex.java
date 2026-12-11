package com.rew.data;

import com.rew.RewConfig;
import com.rew.RewMod;

import net.minecraft.resources.ResourceLocation;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 编辑器运行时的唯一数据源（内存态）。
 *
 * <p>职责：
 * <ul>
 * <li>持有全量快照（类型 + 配方），按类型分桶以便列表快速取用；</li>
 * <li>维护内存中的草稿、禁用集合，并把它们叠加到快照视图上（禁用/修改/新建三种标记）；</li>
 * <li>统一落盘入口（{@link #persistAll}）。</li>
 * </ul>
 *
 * <p>性能取向：分桶 + 预建小写搜索串只在加载时做一次；之后列表翻页、搜索都是纯内存遍历，
 * 不重复拼字符串。
 */
public final class RecipeIndex {

    private static RecipeIndex INSTANCE;

    private SnapshotStore.SnapshotFile snapshot;
    private final Map<String, TypeInfo> typesById = new LinkedHashMap<>();
    private final Map<String, List<RecipeSnapshot>> byType = new LinkedHashMap<>();
    private final Map<String, RecipeSnapshot> byId = new LinkedHashMap<>();

    /** 内存草稿（配方 ID → 快照）。 */
    private final Map<String, RecipeSnapshot> drafts = new LinkedHashMap<>();
    /** 内存禁用集合。 */
    private final Set<String> disabled = new HashSet<>();

    /**
     * 上一次扫描时，GT 真实配方库里存在的 ID 集合。
     *
     * <p>为什么不靠快照对象上的标记：那种标记只能是内存态，重开游戏读盘后就丢了 ——
     * 于是一条早就进过游戏的配方，重启之后又会被当成「未固化」允许改名。
     * 这份集合在每次 {@link #reindex()} 时从扫描结果重建，不受持久化影响，
     * 是「这条配方是不是已经进了游戏」的唯一可靠依据。
     */
    private final Set<String> scannedIds = new HashSet<>();

    /** 搜索加速：配方 ID → 预拼小写串。 */
    private final Map<String, String> searchBlobs = new HashMap<>();

    private long lastScanMillis = 0L;

    private RecipeIndex() {}

    public static synchronized RecipeIndex get() {
        if (INSTANCE == null) INSTANCE = new RecipeIndex();
        return INSTANCE;
    }

    // ------------------------------------------------------------------ 装载

    /**
     * 载入：优先读磁盘缓存，缓存与当前 GT 版本不符或作者强制重扫时走全量扫描。
     *
     * @param forceRescan 忽略缓存
     */
    public synchronized void load(boolean forceRescan) {
        SnapshotStore.ensureDirs();
        this.disabled.clear();
        this.disabled.addAll(DisabledStore.loadIds());
        this.drafts.clear();
        this.drafts.putAll(DraftStore.loadAll());

        SnapshotStore.SnapshotFile cached = RewConfig.get().useSnapshotCache ? SnapshotStore.load() : null;
        // 版本必须一并比对：SnapshotStore#load 在版本不符时仍会返回旧文件（为了回填禁用配方），
        // 所以「能直接复用」这件事只能在这里判断，否则扫描器语义升级后旧缓存会被继续用下去。
        boolean cacheUsable = cached != null
                && !forceRescan
                && !RewConfig.get().alwaysRescan
                && cached.version == SnapshotStore.FORMAT_VERSION
                && RewMod.gtVersion().equals(cached.gtVersion);

        // previous 始终保留旧文件，即使版本不符也要留着 —— 被禁用的配方只能从这里回填。
        SnapshotStore.SnapshotFile previous = cached;

        if (cacheUsable) {
            this.snapshot = cached;
            RewMod.LOGGER.info("[{}] 复用配方快照缓存：{} 个类型 / {} 条配方",
                    RewMod.MOD_ID, cached.types.size(), cached.recipes.size());
        } else {
            long t0 = System.currentTimeMillis();
            this.snapshot = RecipeScanner.scan();
            this.lastScanMillis = System.currentTimeMillis() - t0;
            // 被禁用的配方此刻已不在 GT 的配方库里，从旧缓存回填，否则作者再也看不到它们。
            RecipeScanner.mergeDisabled(this.snapshot, previous, this.disabled);
            SnapshotStore.save(this.snapshot);
        }

        reindex();
        applyOverlays();
    }

    /** 重建分桶与搜索串。 */
    private void reindex() {
        typesById.clear();
        byType.clear();
        byId.clear();
        searchBlobs.clear();
        scannedIds.clear();

        if (snapshot == null) return;

        for (TypeInfo t : snapshot.types) {
            typesById.put(t.id, t);
            byType.put(t.id, new ArrayList<>());
        }
        for (RecipeSnapshot r : snapshot.recipes) {
            byId.put(r.id, r);
            scannedIds.add(r.id);
            byType.computeIfAbsent(r.typeId, k -> new ArrayList<>()).add(r);
            searchBlobs.put(r.id, r.searchBlob());
        }
        // 配方 ID 排序，保证列表顺序稳定可预期。
        for (List<RecipeSnapshot> list : byType.values()) {
            list.sort((a, b) -> a.id.compareTo(b.id));
        }
    }

    /** 把草稿与禁用标记叠加到快照视图（不改动磁盘缓存）。 */
    private void applyOverlays() {
        for (RecipeSnapshot r : byId.values()) {
            r.disabled = disabled.contains(r.id);
            r.modified = false;
            r.userAdded = false;
        }
        for (RecipeSnapshot draft : drafts.values()) {
            RecipeSnapshot existing = byId.get(draft.id);
            if (existing == null) {
                // 新建：补进快照视图
                RecipeSnapshot copy = draft.copy();
                copy.userAdded = true;
                copy.disabled = disabled.contains(copy.id);
                byId.put(copy.id, copy);
                byType.computeIfAbsent(copy.typeId, k -> new ArrayList<>()).add(copy);
                searchBlobs.put(copy.id, copy.searchBlob());
            } else {
                // 修改：用草稿内容覆盖列表显示，但保留「已修改」标记。
                // 必须真的把对象换掉 —— 只设 existing.modified = true 的话，列表读到的
                // 仍是快照里的旧内容（配方列表摘要、/rew gtm 的行、搜索串都是旧的），
                // 作者改完保存后看不到自己的改动，会以为保存失败了。
                // 用 copy() 而不是直接塞 draft：快照缓存要保持原样，否则 /rew save
                // 会把未确认的编辑写进 snapshot.json。
                RecipeSnapshot copy = draft.copy();
                // 标记以草稿里持久化的 userAdded 为准，而不是一律当成「已修改」：
                // 新建的配方在 /rew save + 重载后会被 GT 当成普通配方扫进快照，
                // 于是走到这条「已存在」分支；若在这里写死 modified=true，
                // 作者新建的配方在列表里就会显示成 §e*（已修改）而不是 §a+（新建）。
                copy.userAdded = draft.userAdded;
                copy.modified = !draft.userAdded;
                copy.disabled = disabled.contains(copy.id);
                // 能走到这里说明扫描结果里已经有同 ID 的配方了 —— 也就是「已经进游戏了」。
                // 改名只允许还没进游戏的草稿，所以这里要把它标成已进库。
                byId.put(copy.id, copy);
                // byType 里那条也得指向同一个新对象，否则列表仍拿着旧快照对象。
                List<RecipeSnapshot> list = byType.get(copy.typeId);
                if (list != null) {
                    for (int i = 0; i < list.size(); i++) {
                        if (list.get(i).id.equals(copy.id)) {
                            list.set(i, copy);
                            break;
                        }
                    }
                }
                searchBlobs.put(copy.id, copy.searchBlob());
            }
        }
        for (List<RecipeSnapshot> list : byType.values()) {
            list.sort((a, b) -> a.id.compareTo(b.id));
        }
    }

    // ------------------------------------------------------------------ 访问

    public List<TypeInfo> types() {
        return new ArrayList<>(typesById.values());
    }

    public TypeInfo type(String id) {
        return typesById.get(id);
    }

    public List<RecipeSnapshot> recipesOf(String typeId) {
        List<RecipeSnapshot> list = byType.get(typeId);
        return list == null ? Collections.emptyList() : list;
    }

    public RecipeSnapshot recipe(String id) {
        RecipeSnapshot draft = drafts.get(id);
        if (draft != null) return draft;
        return byId.get(id);
    }

    public int totalTypes() {
        return typesById.size();
    }

    public int totalRecipes() {
        return byId.size();
    }

    public long lastScanMillis() {
        return lastScanMillis;
    }

    public boolean hasSnapshot() {
        return snapshot != null;
    }

    // ------------------------------------------------------------------ 编辑

    public boolean isDisabled(String id) {
        return disabled.contains(id);
    }

    public void setDisabled(String id, boolean value) {
        if (value) disabled.add(id);
        else disabled.remove(id);
        RecipeSnapshot r = byId.get(id);
        if (r != null) r.disabled = value;
    }

    public void setDisabledBulk(Iterable<String> ids, boolean value) {
        for (String id : ids) setDisabled(id, value);
    }

    public void putDraft(RecipeSnapshot snap) {
        drafts.put(snap.id, snap);
        applyOverlays();
    }

    /**
     * 为一个配方类型分配一个还没被占用的新配方 ID，形如 {@code rew:macerator_1}。
     *
     * <p>放在 {@code rew} 命名空间下：新建的配方是本工具的产物，与 GT 自带配方
     * （{@code gtceu:...}）分开，日后要整体清理或迁移时一目了然。
     */
    public String nextDraftId(String typeId) {
        String path = typeId == null ? "recipe" : typeId;
        if (path.contains(":")) path = path.substring(path.indexOf(':') + 1);
        path = path.replace('/', '_').replace('\\', '_');
        int n = 1;
        String candidate;
        do {
            candidate = "rew:" + path + "_" + n;
            n++;
        } while (byId.containsKey(candidate) || drafts.containsKey(candidate));
        return candidate;
    }

    public void removeDraft(String id) {
        drafts.remove(id);
        byId.remove(id);
        for (List<RecipeSnapshot> list : byType.values()) {
            list.removeIf(r -> r.id.equals(id));
        }
        searchBlobs.remove(id);
    }

    /**
     * 丢弃一条草稿：内存里摘掉、硬盘上删掉，并让列表回到快照原本的样子。
     *
     * <p>为什么不能只调 {@link #removeDraft}：那样会把「被改过的既有配方」整条从列表里抹掉 ——
     * 它原本在扫描结果里是存在的，删掉草稿应当**退回原配方**，而不是连原配方都看不见。
     * 所以这里先摘草稿，再从扫描快照重建一遍视图，最后把禁用标记叠回去。
     *
     * @return 删掉的草稿文件是否存在（false 表示这条本来就没有草稿，是既有配方）
     */
    public synchronized boolean dropDraft(String id) {
        boolean hadDraft = drafts.containsKey(id);
        drafts.remove(id);
        if (hadDraft) DraftStore.delete(id);
        // reindex 从扫描快照重建视图（新对象，userAdded/modified 都回到默认值），
        // applyOverlays 再把剩下那些草稿叠上去 ——
        // 于是被删的那条要么退回扫描里的原配方，要么彻底消失（它本来就是新建的）。
        reindex();
        applyOverlays();
        return hadDraft;
    }

    /** 这个 ID 是否已经出现在 GT 的真实配方库里（也就是「已进游戏」）。 */
    public boolean isInGame(String id) {
        return scannedIds.contains(id);
    }

    /**
     * 给一条「新建且尚未进入游戏」的配方换 ID。
     *
     * <p>换 ID 不只是改个字段：草稿文件是按 ID 命名的（{@code drafts/<id>.json}），
     * 所以旧文件要删、新文件要写，内存里的两个映射也要跟着搬。任何一步漏掉，
     * 作者重启游戏后都会看到「改了名的配方变回原名」或者「多出一条孤儿配方」。
     *
     * <p>注意这里改的是**传进来的那个草稿对象本身**（它在 {@code drafts} 里），
     * 所以调用方手里的引用会自动变成新 ID —— 编辑器界面上那个 draft 也是同一个对象。
     *
     * @param oldId 现在的 ID
     * @param newId 新 ID，必须是合法的 {@code 命名空间:路径}
     * @return 失败原因；成功返回 null
     */
    @Nullable
    public synchronized String rename(String oldId, String newId) {
        if (oldId == null || oldId.equals(newId)) return "ID 未变化";
        ResourceLocation parsed = ResourceLocation.tryParse(newId);
        if (parsed == null) return "ID 不合法，应形如 rew:macerator_1";
        if (!newId.equals(parsed.toString())) {
            return "ID 不合法，应全小写、只含 a-z 0-9 _ - . 与一个冒号";
        }
        if (byId.containsKey(newId) || drafts.containsKey(newId)) return "ID 已被占用：" + newId;

        RecipeSnapshot draft = drafts.get(oldId);
        if (draft == null) return "这条配方没有草稿，不能改名（只有尚未进入游戏的新配方可改）";
        if (scannedIds.contains(oldId)) return "这条配方已进入游戏配方库，不能再改名";

        drafts.remove(oldId);
        DraftStore.delete(oldId);
        draft.id = newId;
        drafts.put(newId, draft);
        DraftStore.save(draft);
        reindex();
        applyOverlays();
        return null;
    }

    public Map<String, RecipeSnapshot> drafts() {
        return drafts;
    }

    public Set<String> disabledIds() {
        return disabled;
    }

    /** 把内存态全部落盘（{@code /rew save}）。 */
    public synchronized void persistAll() {
        DisabledStore.save(disabled);
        for (RecipeSnapshot draft : drafts.values()) {
            DraftStore.save(draft);
        }
        if (snapshot != null) SnapshotStore.save(snapshot);
        RewMod.LOGGER.info("[{}] 已保存：{} 条禁用 / {} 条草稿",
                RewMod.MOD_ID, disabled.size(), drafts.size());
    }

    // ------------------------------------------------------------------ 搜索

    /** 预拼的搜索串；没有则回退到即时拼接。 */
    public String blobOf(RecipeSnapshot r) {
        String blob = searchBlobs.get(r.id);
        return blob != null ? blob : r.searchBlob();
    }
}
