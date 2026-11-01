package com.rew.data.vanilla;

import com.rew.RewMod;

import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.BlastingRecipe;
import net.minecraft.world.item.crafting.CookingBookCategory;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;
import net.minecraft.world.item.crafting.SmokingRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

/**
 * {@link VanillaRecipeSnapshot} → 真正的原版 {@link Recipe} 对象。
 *
 * <p>只做「快照 → 对象」，**不**负责注入（那在 {@link VanillaRecipeInjector}）。
 * 这样同一份转换既能给 {@code /rew rr} 走内存增量，也能给日后可能的
 * 「写数据包 JSON」复用。
 *
 * <h2>为什么不走 JSON</h2>
 * 原版 {@code RecipeManager.fromJson} 需要完整的 {@code JsonObject}（含 type/serializer 段），
 * 而我们要做的是「把玩家编辑的产物塞进已经在跑的游戏里」——直接构造对象少一层
 * 序列化往返，也就少一类静默失败的来源。代价是必须对每个类型各写一段构造调用。
 */
public final class VanillaRecipeWriter {

    private VanillaRecipeWriter() {}

    /** 转换失败（物品不存在、类型不支持等）时抛这个，调用方统一兜住。 */
    public static final class BadRecipeException extends RuntimeException {

        public BadRecipeException(String message) {
            super(message);
        }
    }

    @Nullable
    public static Recipe<?> toRecipe(VanillaRecipeSnapshot snap) {
        if (snap == null) return null;
        snap.normalize();
        ResourceLocation id = ResourceLocation.tryParse(snap.id);
        if (id == null) {
            throw new BadRecipeException("配方 ID 非法: " + snap.id);
        }
        ItemStack result = buildResult(snap);

        switch (snap.type) {
            case VanillaRecipeSnapshot.T_SHAPED -> {
                return buildShaped(id, snap, result);
            }
            case VanillaRecipeSnapshot.T_SHAPELESS -> {
                return buildShapeless(id, snap, result);
            }
            case VanillaRecipeSnapshot.T_SMELTING -> {
                return new SmeltingRecipe(id, snap.group, cookingCategory(snap.category),
                        singleIngredient(snap), result, snap.experience, snap.cookingTime);
            }
            case VanillaRecipeSnapshot.T_BLASTING -> {
                return new BlastingRecipe(id, snap.group, cookingCategory(snap.category),
                        singleIngredient(snap), result, snap.experience, snap.cookingTime);
            }
            case VanillaRecipeSnapshot.T_SMOKING -> {
                return new SmokingRecipe(id, snap.group, cookingCategory(snap.category),
                        singleIngredient(snap), result, snap.experience, snap.cookingTime);
            }
            case VanillaRecipeSnapshot.T_STONECUTTING -> {
                return new StonecutterRecipe(id, snap.group, singleIngredient(snap), result);
            }
            case VanillaRecipeSnapshot.T_SMITHING -> {
                return new SmithingTransformRecipe(id,
                        slotIngredient(snap, 0), slotIngredient(snap, 1), slotIngredient(snap, 2),
                        result);
            }
            default -> throw new BadRecipeException("不支持的原版配方类型: " + snap.type);
        }
    }

    /**
     * {@link VanillaRecipeSnapshot} → 数据包 JSON。
     *
     * <p>与 {@link #toRecipe} 是两条平行出口：{@code toRecipe} 给 {@code /rew rr} 的内存热注入，
     * 本方法给 {@code /rew ss} 的落盘固化。两份必须语义一致——改了这里记得同步那边。
     */
    public static com.google.gson.JsonObject toJson(VanillaRecipeSnapshot snap) {
        if (snap == null) throw new BadRecipeException("配方快照为空");
        snap.normalize();
        com.google.gson.JsonObject out = new com.google.gson.JsonObject();
        out.addProperty("type", snap.type);
        if (!snap.group.isEmpty()) out.addProperty("group", snap.group);

        switch (snap.type) {
            case VanillaRecipeSnapshot.T_SHAPED -> {
                out.addProperty("category", craftingCategory(snap.category).getSerializedName());
                com.google.gson.JsonArray pattern = new com.google.gson.JsonArray();
                com.google.gson.JsonObject key = new com.google.gson.JsonObject();
                // 把每种不同的格子内容映射成一个符号，符号表用 Minecraft 习惯的 A B C ...
                java.util.Map<String, Character> symbols = new java.util.LinkedHashMap<>();
                char next = 'A';
                int w = Math.max(1, Math.min(3, snap.width));
                int h = Math.max(1, Math.min(3, snap.height));
                for (int row = 0; row < h; row++) {
                    StringBuilder line = new StringBuilder(w);
                    for (int col = 0; col < w; col++) {
                        String cell = snap.slot(row, col);
                        if (cell == null || cell.isEmpty()) {
                            line.append(' ');
                            continue;
                        }
                        Character sym = symbols.get(cell);
                        if (sym == null) {
                            if (next > 'Z') {
                                throw new BadRecipeException("有序合成的材料种类超过 26 种，Minecraft 无法表示");
                            }
                            sym = next++;
                            symbols.put(cell, sym);
                            key.add(String.valueOf(sym), parseIngredient(cell).toJson());
                        }
                        line.append(sym);
                    }
                    pattern.add(line.toString());
                }
                if (symbols.isEmpty()) {
                    throw new BadRecipeException("有序合成至少需要一个材料");
                }
                out.add("pattern", pattern);
                out.add("key", key);
                out.add("result", resultJson(snap));
                out.addProperty("show_notification", snap.showNotification);
            }
            case VanillaRecipeSnapshot.T_SHAPELESS -> {
                out.addProperty("category", craftingCategory(snap.category).getSerializedName());
                com.google.gson.JsonArray ings = new com.google.gson.JsonArray();
                for (String cell : snap.nonEmptySlots()) {
                    ings.add(parseIngredient(cell).toJson());
                }
                if (ings.isEmpty()) {
                    throw new BadRecipeException("无序合成至少需要一个材料");
                }
                out.add("ingredients", ings);
                out.add("result", resultJson(snap));
            }
            case VanillaRecipeSnapshot.T_SMELTING, VanillaRecipeSnapshot.T_BLASTING,
                 VanillaRecipeSnapshot.T_SMOKING -> {
                out.addProperty("category", cookingCategory(snap.category).getSerializedName());
                out.add("ingredient", singleIngredient(snap).toJson());
                out.add("result", resultJson(snap));
                out.addProperty("experience", snap.experience);
                out.addProperty("cookingtime", snap.cookingTime);
            }
            case VanillaRecipeSnapshot.T_STONECUTTING -> {
                out.add("ingredient", singleIngredient(snap).toJson());
                // 切石机的产物是「物品 id + count」，不是完整的 result 对象。
                out.addProperty("result", snap.resultId);
                out.addProperty("count", Math.max(1, snap.resultCount));
            }
            case VanillaRecipeSnapshot.T_SMITHING -> {
                out.add("template", slotIngredient(snap, 0).toJson());
                out.add("base", slotIngredient(snap, 1).toJson());
                out.add("addition", slotIngredient(snap, 2).toJson());
                out.add("result", resultJson(snap));
            }
            default -> throw new BadRecipeException("不支持的原版配方类型: " + snap.type);
        }
        return out;
    }

    /** 通用的 {@code result} 对象：{@code {item, count, nbt?}}。 */
    private static com.google.gson.JsonObject resultJson(VanillaRecipeSnapshot snap) {
        if (snap.resultId == null || snap.resultId.isEmpty()) {
            throw new BadRecipeException("还没有设置产物");
        }
        com.google.gson.JsonObject r = new com.google.gson.JsonObject();
        // 1.20.1 的 result 用 "item" 键（"id" 是 1.21 才改的），写错会静默丢产物。
        r.addProperty("item", snap.resultId);
        if (snap.resultCount > 1) r.addProperty("count", snap.resultCount);
        if (snap.resultNbt != null && !snap.resultNbt.isBlank()) {
            try {
                CompoundTag tag = TagParser.parseTag(snap.resultNbt);
                r.add("nbt", net.minecraft.nbt.NbtOps.INSTANCE.convertTo(
                        com.mojang.serialization.JsonOps.INSTANCE, tag));
            } catch (Exception e) {
                RewMod.LOGGER.warn("[{}] 产物 NBT 解析失败，已忽略: {}", RewMod.MOD_ID, e.toString());
            }
        }
        return r;
    }

    private static ShapedRecipe buildShaped(ResourceLocation id, VanillaRecipeSnapshot snap, ItemStack result) {
        int w = Math.max(1, Math.min(3, snap.width));
        int h = Math.max(1, Math.min(3, snap.height));
        NonNullList<Ingredient> items = NonNullList.withSize(w * h, Ingredient.EMPTY);
        for (int row = 0; row < h; row++) {
            for (int col = 0; col < w; col++) {
                String cell = snap.slot(row, col);
                items.set(row * w + col, cell == null ? Ingredient.EMPTY : parseIngredient(cell));
            }
        }
        return new ShapedRecipe(id, snap.group, craftingCategory(snap.category),
                w, h, items, result, snap.showNotification);
    }

    private static ShapelessRecipe buildShapeless(ResourceLocation id, VanillaRecipeSnapshot snap,
                                                  ItemStack result) {
        List<Ingredient> items = new ArrayList<>();
        for (String cell : snap.nonEmptySlots()) {
            items.add(parseIngredient(cell));
        }
        if (items.isEmpty()) {
            throw new BadRecipeException("无序合成至少需要一个材料");
        }
        NonNullList<Ingredient> list = NonNullList.create();
        list.addAll(items);
        return new ShapelessRecipe(id, snap.group, craftingCategory(snap.category), result, list);
    }

    /** 单输入类型只看 {@code grid[0]}。 */
    private static Ingredient singleIngredient(VanillaRecipeSnapshot snap) {
        String cell = snap.grid[0];
        if (cell == null || cell.isEmpty()) {
            throw new BadRecipeException("该配方类型需要一个输入材料（九宫格第一格）");
        }
        return parseIngredient(cell);
    }

    private static Ingredient slotIngredient(VanillaRecipeSnapshot snap, int slot) {
        String cell = slot < 9 ? snap.grid[slot] : null;
        if (cell == null || cell.isEmpty()) {
            throw new BadRecipeException("锻造配方需要模板/基底/添加物三格（缺少第 " + (slot + 1) + " 格）");
        }
        return parseIngredient(cell);
    }

    /**
     * 解析一格材料。
     *
     * <p>三种写法：{@code #tag} 标签、{@code id} 具体物品、{@code id[nbt]} 带 NBT 的物品
     * （后者用 {@link Ingredient#of(ItemStack...)}，与 GT 那边 {@code ContentRef.nbt} 一致）。
     */
    public static Ingredient parseIngredient(String cell) {
        String s = cell.trim();
        if (s.isEmpty()) return Ingredient.EMPTY;

        if (s.startsWith("#")) {
            ResourceLocation tagId = ResourceLocation.tryParse(s.substring(1));
            if (tagId == null) {
                throw new BadRecipeException("标签 ID 非法: " + s);
            }
            return Ingredient.of(TagKey.create(Registries.ITEM, tagId));
        }

        // id[nbt] 形式：取第一个 '[' 切分，但只在它以 ']' 结尾时才当 NBT 处理。
        int bracket = s.indexOf('[');
        if (bracket > 0 && s.endsWith("]")) {
            String idPart = s.substring(0, bracket);
            String nbtPart = s.substring(bracket + 1, s.length() - 1);
            ResourceLocation rl = ResourceLocation.tryParse(idPart);
            if (rl == null) {
                throw new BadRecipeException("物品 ID 非法: " + idPart);
            }
            ItemStack stack = stackOf(rl, 1, nbtPart);
            return Ingredient.of(stack);
        }

        ResourceLocation rl = ResourceLocation.tryParse(s);
        if (rl == null) {
            throw new BadRecipeException("物品 ID 非法: " + s);
        }
        Item item = BuiltInRegistries.ITEM.get(rl);
        if (item == null || BuiltInRegistries.ITEM.getKey(item).equals(BuiltInRegistries.ITEM.getDefaultKey())) {
            throw new BadRecipeException("物品不存在: " + s);
        }
        return Ingredient.of(item);
    }

    private static ItemStack buildResult(VanillaRecipeSnapshot snap) {        if (snap.resultId == null || snap.resultId.isEmpty()) {
            throw new BadRecipeException("还没有设置产物");
        }
        ResourceLocation rl = ResourceLocation.tryParse(snap.resultId);
        if (rl == null) {
            throw new BadRecipeException("产物 ID 非法: " + snap.resultId);
        }
        return stackOf(rl, Math.max(1, snap.resultCount), snap.resultNbt);
    }

    private static ItemStack stackOf(ResourceLocation rl, int count, String nbtSnbt) {
        Item item = BuiltInRegistries.ITEM.get(rl);
        if (item == null || BuiltInRegistries.ITEM.getKey(item).equals(BuiltInRegistries.ITEM.getDefaultKey())) {
            throw new BadRecipeException("物品不存在: " + rl);
        }
        ItemStack stack = new ItemStack(item, count);
        if (nbtSnbt != null && !nbtSnbt.isBlank()) {
            try {
                CompoundTag tag = TagParser.parseTag(nbtSnbt);
                stack.setTag(tag);
            } catch (Exception e) {
                // NBT 写错不该让整条配方失效：丢掉 NBT 继续，但要让作者知道。
                RewMod.LOGGER.warn("[{}] 配方 {} 的 NBT 解析失败，已忽略: {}",
                        RewMod.MOD_ID, rl, e.toString());
            }
        }
        return stack;
    }

    private static CraftingBookCategory craftingCategory(String name) {
        for (CraftingBookCategory c : CraftingBookCategory.values()) {
            if (c.getSerializedName().equalsIgnoreCase(name)) return c;
        }
        return CraftingBookCategory.MISC;
    }

    private static CookingBookCategory cookingCategory(String name) {
        for (CookingBookCategory c : CookingBookCategory.values()) {
            if (c.getSerializedName().equalsIgnoreCase(name)) return c;
        }
        return CookingBookCategory.MISC;
    }

    /**
     * 从既有配方反读成快照 —— 供「浏览并修改/禁用已有原版配方」使用。
     *
     * <p>只识别本模组支持编辑的 7 种类型，其它类型返回 null（界面里不列出）。
     */
    @Nullable
    public static VanillaRecipeSnapshot fromRecipe(Recipe<?> recipe) {
        if (recipe == null) return null;
        String type = serializerIdOf(recipe);
        if (type == null) return null;

        VanillaRecipeSnapshot s = new VanillaRecipeSnapshot();
        s.id = recipe.getId().toString();
        s.type = type;
        s.userAdded = false;

        ItemStack result = resultOf(recipe);
        if (result != null && !result.isEmpty()) {
            s.resultId = BuiltInRegistries.ITEM.getKey(result.getItem()).toString();
            s.resultCount = result.getCount();
            s.resultNbt = result.getTag() != null ? result.getTag().toString() : null;
        }

        if (recipe instanceof ShapedRecipe shaped) {
            s.group = shaped.getGroup();
            s.category = shaped.category().getSerializedName();
            s.showNotification = shaped.showNotification();
            s.width = shaped.getWidth();
            s.height = shaped.getHeight();
            NonNullList<Ingredient> ings = shaped.getIngredients();
            for (int row = 0; row < s.height; row++) {
                for (int col = 0; col < s.width; col++) {
                    int i = row * s.width + col;
                    if (i < ings.size()) {
                        s.setSlot(row, col, ingredientKey(ings.get(i)));
                    }
                }
            }
        } else if (recipe instanceof ShapelessRecipe shapeless) {
            s.group = shapeless.getGroup();
            s.category = shapeless.category().getSerializedName();
            NonNullList<Ingredient> ings = shapeless.getIngredients();
            for (int i = 0; i < ings.size() && i < 9; i++) {
                s.grid[i] = ingredientKey(ings.get(i));
            }
            s.width = 3;
            s.height = 3;
        } else if (recipe instanceof AbstractCookingRecipe cooking) {
            s.group = cooking.getGroup();
            s.category = cooking.category().getSerializedName();
            s.experience = cooking.getExperience();
            s.cookingTime = cooking.getCookingTime();
            NonNullList<Ingredient> ings = cooking.getIngredients();
            if (!ings.isEmpty()) s.grid[0] = ingredientKey(ings.get(0));
            s.width = 1;
            s.height = 1;
        } else if (recipe instanceof StonecutterRecipe cutter) {
            s.group = cutter.getGroup();
            NonNullList<Ingredient> ings = cutter.getIngredients();
            if (!ings.isEmpty()) s.grid[0] = ingredientKey(ings.get(0));
            s.width = 1;
            s.height = 1;
        } else if (recipe instanceof SmithingTransformRecipe smithing) {
            var ings = smithing.getIngredients();
            for (int i = 0; i < ings.size() && i < 3; i++) {
                s.grid[i] = ingredientKey(ings.get(i));
            }
            s.width = 1;
            s.height = 1;
        } else {
            return null;
        }
        return s.normalize();
    }

    /**
     * 配方的 serializer id。
     *
     * <p>刻意用 serializer 而不是 {@code getType()}：{@code crafting_shaped} 这类
     * 「数据包写法」对应的正是 serializer id，而 RecipeType 只有 {@code crafting} 一个大类。
     */
    @Nullable
    public static String serializerIdOf(Recipe<?> recipe) {
        ResourceLocation key = BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer());
        if (key == null) return null;
        String s = key.toString();
        return VanillaRecipeSnapshot.ALL_TYPES.contains(s) ? s : null;
    }

    private static ItemStack resultOf(Recipe<?> recipe) {
        try {
            return recipe.getResultItem(net.minecraft.core.RegistryAccess.EMPTY);
        } catch (Exception e) {
            return ItemStack.EMPTY;
        }
    }

    /**
     * 把一个 {@link Ingredient} 压回格子字符串。
     *
     * <p>优先保标签（{@code #tag}）：标签意图比单个物品更能反映作者本意，
     * 而且能正确往返。只有单个物品的 Ingredient 才退化成物品 id。
     */
    @Nullable
    public static String ingredientKey(Ingredient ing) {
        if (ing == null || ing == Ingredient.EMPTY) return null;
        try {
            var json = ing.toJson();
            if (json.isJsonObject()) {
                var obj = json.getAsJsonObject();
                if (obj.has("tag") && obj.get("tag").isJsonPrimitive()) {
                    return "#" + obj.get("tag").getAsString();
                }
            }
        } catch (Exception ignored) {
            // toJson 对某些 Forge 自定义 Ingredient 会抛；退化到下面的物品路径。
        }
        ItemStack[] items = ing.getItems();
        if (items.length == 1 && !items[0].isEmpty()) {
            String id = BuiltInRegistries.ITEM.getKey(items[0].getItem()).toString();
            if (items[0].getTag() != null) {
                return id + "[" + items[0].getTag().toString() + "]";
            }
            return id;
        }
        if (items.length > 1) {
            // 多物品 Ingredient（例如 forge:nbt 或联合）：取第一个可读项，
            // 并在日志里说明这是有损的，避免作者以为是精确往返。
            ItemStack[] nonEmpty = java.util.Arrays.stream(items).filter(s -> !s.isEmpty())
                    .toArray(ItemStack[]::new);
            if (nonEmpty.length > 0) {
                String id = BuiltInRegistries.ITEM.getKey(nonEmpty[0].getItem()).toString();
                if (nonEmpty.length > 1) {
                    RewMod.LOGGER.debug("[{}] Ingredient 含 {} 个候选物品，快照只保留第一个: {}",
                            RewMod.MOD_ID, nonEmpty.length, id);
                }
                return id;
            }
        }
        return null;
    }
}
