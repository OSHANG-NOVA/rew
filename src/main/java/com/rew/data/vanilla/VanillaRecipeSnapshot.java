package com.rew.data.vanilla;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/**
 * 一条**原版**配方的可编辑快照。
 *
 * <p>与 {@link com.rew.data.RecipeSnapshot}（GT 配方）刻意分开：原版配方的语义是
 * 「3x3 网格 + 一个产物」，没有 EU/t、没有概率、没有配方条件，硬塞进 GT 那套
 * {@code ContentRef}（capability / amount / chance / maxChance）只会让双方都变难用。
 *
 * <h2>网格的统一表示</h2>
 * 所有类型共用同一个 {@link #grid}（长度恒为 9，行优先）：
 * <ul>
 * <li>{@code crafting_shaped}：取左上角 {@link #width}x{@link #height} 子矩阵作为 pattern；</li>
 * <li>{@code crafting_shapeless}：收集全部非空格，顺序即 ingredients 顺序；</li>
 * <li>单输入类型（熔炉 / 高炉 / 烟熏 / 切石机）：只用 {@link #grid}[0]；</li>
 * <li>{@code smithing_transform}：{@link #grid}[0]=template、[1]=base、[2]=addition。</li>
 * </ul>
 * 这样 UI 只需要一套九宫格控件，序列化层按 {@link #type} 自行解释。
 *
 * <h2>格子内容的写法</h2>
 * 每格是一个字符串，三种形态：
 * <ul>
 * <li>{@code null} 或空串 = 空格；</li>
 * <li>{@code "#minecraft:planks"} = 物品标签；</li>
 * <li>{@code "minecraft:oak_planks"} = 具体物品。</li>
 * </ul>
 * 用字符串而不是 {@code Ingredient} 对象，是为了让快照能直接 GSON 落盘、
 * 且与本模组已有的 {@code ContentRef} 风格保持一致（那边也用 id 字符串）。
 */
public final class VanillaRecipeSnapshot {

    /** 本模组支持编辑的原版配方类型（{@code type} 字段的取值，带 {@code minecraft:} 前缀）。 */
    public static final String T_SHAPED = "minecraft:crafting_shaped";
    public static final String T_SHAPELESS = "minecraft:crafting_shapeless";
    public static final String T_SMELTING = "minecraft:smelting";
    public static final String T_BLASTING = "minecraft:blasting";
    public static final String T_SMOKING = "minecraft:smoking";
    public static final String T_STONECUTTING = "minecraft:stonecutting";
    public static final String T_SMITHING = "minecraft:smithing_transform";

    /** 九个可编辑类型，顺序即 UI 里类型选择列表的顺序。 */
    public static final List<String> ALL_TYPES = List.of(
            T_SHAPED, T_SHAPELESS, T_SMELTING, T_BLASTING,
            T_SMOKING, T_STONECUTTING, T_SMITHING);

    public String id = "";
    public String type = T_SHAPED;
    public String group = "";

    /**
     * 配方书分类。
     *
     * <p>合成与烹饪用的是**两个不同的枚举**（{@code CraftingBookCategory} /
     * {@code CookingBookCategory}），这里统一存小写名字，写入时按 {@link #type} 各自解析。
     * 合成默认 {@code misc}，烹饪默认 {@code misc}，两者都有这个名字。
     */
    public String category = "misc";

    /** 九宫格，行优先，长度恒为 9（不足时由 {@link #normalize()} 补齐）。 */
    public String[] grid = new String[9];

    /** shaped 的有效宽度（1..3）。 */
    public int width = 1;
    /** shaped 的有效高度（1..3）。 */
    public int height = 1;

    public String resultId = "";
    public int resultCount = 1;
    /** 产物 NBT 的 SNBT 文本（可空）。 */
    public String resultNbt;

    /** 熔炉系：经验值。 */
    public float experience = 0.35f;
    /** 熔炉系：耗时（tick）。 */
    public int cookingTime = 200;

    /** 是否在配方书里显示「新配方」提示。 */
    @SerializedName("show_notification")
    public boolean showNotification = true;

    /**
     * 是否是本模组新建的配方。
     *
     * <p>与 {@code RecipeSnapshot.userAdded} 同义：新建的配方在被编辑后仍标记为「新增」，
     * 而浏览到的既有配方被改动后标记为「修改」——两者在 {@code /rew ss} 的增量判定里
     * 走不同分支（新增要写入，修改如果没有基准文件就只能整条写入）。
     */
    public boolean userAdded;

    /**
     * 是否被本模组改过（针对既有配方）。
     *
     * <p>{@code userAdded=false && modified=true} 就是「覆盖」：这条配方游戏里本来就有，
     * 作者改了它，所以要按同 id 写一份出来顶替原版那一条。没有这个标记就无法区分
     * 「只是浏览了一眼」和「真的改过」，固化时会把整库都写一遍。
     */
    public boolean modified;

    public VanillaRecipeSnapshot() {}

    public static VanillaRecipeSnapshot ofType(String id, String type) {
        VanillaRecipeSnapshot s = new VanillaRecipeSnapshot();
        s.id = id;
        s.type = type;
        s.userAdded = true;
        if (isShapedLike(type)) {
            s.width = 1;
            s.height = 1;
        }
        return s;
    }

    public static boolean isShapedLike(String type) {
        return T_SHAPED.equals(type);
    }

    public static boolean isCooking(String type) {
        return T_SMELTING.equals(type) || T_BLASTING.equals(type) || T_SMOKING.equals(type);
    }

    public static boolean isSmithing(String type) {
        return T_SMITHING.equals(type);
    }

    /** 单输入类型（只用 grid[0]）：切石机 + 三种烹饪。 */
    public static boolean isSingleInput(String type) {
        return T_STONECUTTING.equals(type) || isCooking(type);
    }

    /** 该类型在九宫格里真正用得上的格子数。UI 用它决定禁用哪些格子。 */
    public static int usedSlots(String type) {
        if (isShapedLike(type)) return 9;
        if (isSmithing(type)) return 3;
        if (isSingleInput(type)) return 1;
        return 9; // shapeless
    }

    /** 补齐/裁剪 {@link #grid} 到长度 9，并把 shaped 的宽高夹到 1..3。 */
    public VanillaRecipeSnapshot normalize() {
        if (grid == null || grid.length != 9) {
            String[] fixed = new String[9];
            if (grid != null) {
                System.arraycopy(grid, 0, fixed, 0, Math.min(grid.length, 9));
            }
            grid = fixed;
        }
        width = Math.max(1, Math.min(3, width));
        height = Math.max(1, Math.min(3, height));
        if (resultCount < 1) resultCount = 1;
        if (id == null) id = "";
        if (type == null || type.isEmpty()) type = T_SHAPED;
        if (group == null) group = "";
        if (category == null || category.isEmpty()) category = "misc";
        if (resultId == null) resultId = "";
        return this;
    }

    public String slot(int row, int col) {
        int i = row * 3 + col;
        return i >= 0 && i < 9 ? grid[i] : null;
    }

    public void setSlot(int row, int col, String value) {
        int i = row * 3 + col;
        if (i >= 0 && i < 9) grid[i] = (value == null || value.isEmpty()) ? null : value;
    }

    /** 收集全部非空格（行优先）。 */
    public List<String> nonEmptySlots() {
        List<String> out = new ArrayList<>();
        for (String s : grid) {
            if (s != null && !s.isEmpty()) out.add(s);
        }
        return out;
    }

    /** 是否设置了产物与至少一个输入 —— {@code /rew rr} 用它挡掉半成品。 */
    public boolean isComplete() {
        if (resultId == null || resultId.isEmpty()) return false;
        return !nonEmptySlots().isEmpty();
    }

    public VanillaRecipeSnapshot copy() {
        VanillaRecipeSnapshot c = new VanillaRecipeSnapshot();
        c.id = id;
        c.type = type;
        c.group = group;
        c.category = category;
        c.grid = new String[9];
        for (int i = 0; i < 9; i++) c.grid[i] = grid[i];
        c.width = width;
        c.height = height;
        c.resultId = resultId;
        c.resultCount = resultCount;
        c.resultNbt = resultNbt;
        c.experience = experience;
        c.cookingTime = cookingTime;
        c.showNotification = showNotification;
        c.userAdded = userAdded;
        c.modified = modified;
        return c;
    }

    /**
     * 内容指纹 —— {@code /rew ss} 判断「有没有新增/改动」只用它。
     *
     * <p>不含 id 之外的任何运行时字段，也不含 {@code userAdded}（它只是来源标记，
     * 改它不该让缓存失效）。
     */
    public String fingerprint() {
        StringBuilder sb = new StringBuilder(256);
        sb.append(id).append('|').append(type).append('|').append(group)
                .append('|').append(category).append('|');
        for (String s : grid) sb.append(s == null ? "" : s).append(',');
        sb.append('|').append(width).append('x').append(height)
                .append('|').append(resultId).append('*').append(resultCount)
                .append('|').append(resultNbt == null ? "" : resultNbt)
                .append('|').append(experience).append('|').append(cookingTime)
                .append('|').append(showNotification);
        return sb.toString();
    }
}
