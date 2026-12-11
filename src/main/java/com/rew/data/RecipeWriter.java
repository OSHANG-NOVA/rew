package com.rew.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gregtechceu.gtceu.api.capability.recipe.EURecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.FluidRecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.ItemRecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.RecipeCapability;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.GTRecipeSerializer;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.RecipeCondition;
import com.gregtechceu.gtceu.api.recipe.content.Content;
import com.gregtechceu.gtceu.api.recipe.ingredient.EnergyStack;
import com.gregtechceu.gtceu.api.recipe.ingredient.FluidIngredient;
import com.gregtechceu.gtceu.api.recipe.ingredient.IntCircuitIngredient;
import com.gregtechceu.gtceu.api.recipe.ingredient.IntProviderIngredient;
import com.gregtechceu.gtceu.api.recipe.ingredient.SizedIngredient;
import com.gregtechceu.gtceu.api.registry.GTRegistries;
import com.rew.RewMod;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.recipes.FinishedRecipe;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeSerializer;

import com.mojang.serialization.JsonOps;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把 {@link RecipeSnapshot} 还原成 GT 能吃的 {@code FinishedRecipe}。
 *
 * <p>核心思路：**不做任何有损转换**。快照里每条内容都存了 GT 自己
 * {@code IContentSerializer#toJsonContent} 的原样输出（{@link ContentRef#raw}），
 * 这里用 {@code fromJsonContent} 原路解析回去，标签、NBT、多选材料、概率全部无损。
 * 只有在 {@code raw} 缺失（手写快照 / 旧缓存）时才退化成按 id+数量重建。
 *
 * <p>产出前用 {@code GTRecipeSerializer.CODEC} 编码一次，保证 JSON 结构一定符合
 * GT 当前的解析器预期 —— 这比手拼 JSON 稳得多，GT 改字段时我们自动跟随。
 */
public final class RecipeWriter {

    private RecipeWriter() {}

    /** @return 可直接交给 {@code GTDynamicDataPack} 的配方；类型不存在时返回 null。 */
    @Nullable
    public static FinishedRecipe toFinished(RecipeSnapshot snap) {
        ResourceLocation typeId = ResourceLocation.tryParse(snap.typeId);
        if (typeId == null) return null;
        GTRecipeType type = GTRegistries.RECIPE_TYPES.get(typeId);
        if (type == null) {
            RewMod.LOGGER.warn("[{}] 未知配方类型 {}，跳过 {}", RewMod.MOD_ID, snap.typeId, snap.id);
            return null;
        }
        ResourceLocation id = ResourceLocation.tryParse(snap.id);
        if (id == null) return null;

        GTRecipe recipe = build(type, id, snap);
        if (recipe == null) return null;

        JsonObject json;
        try {
            var ops = RegistryOps.create(JsonOps.INSTANCE, GTRegistries.builtinRegistry());
            JsonElement encoded = GTRecipeSerializer.CODEC.encodeStart(ops, recipe)
                    .getOrThrow(false, msg -> RewMod.LOGGER.error("[{}] 配方编码失败: {}", RewMod.MOD_ID, msg));
            json = encoded.getAsJsonObject();
        } catch (Throwable t) {
            RewMod.LOGGER.error("[{}] 配方 {} 编码失败", RewMod.MOD_ID, snap.id, t);
            return null;
        }

        // 用该配方类型自己注册的那个 serializer 实例 —— Forge 的 FinishedRecipe#serializeRecipe
        // 会用 ForgeRegistries.RECIPE_SERIALIZERS 反查 "type" 字段，静态的 SERIALIZER 注册名是
        // gtceu:machine，只有按类型取到的实例才能反查出正确的 gtceu:<type>。
        RecipeSerializer<?> serializer = BuiltInRegistries.RECIPE_SERIALIZER.get(typeId);

        return new FinishedRecipe() {

            @Override
            public void serializeRecipeData(JsonObject pJson) {
                for (Map.Entry<String, JsonElement> e : json.entrySet()) {
                    pJson.add(e.getKey(), e.getValue());
                }
            }

            @Override
            public ResourceLocation getId() {
                return id;
            }

            @Override
            public RecipeSerializer<?> getType() {
                return serializer == null ? GTRecipeSerializer.SERIALIZER : serializer;
            }

            @Nullable
            @Override
            public JsonObject serializeAdvancement() {
                return null;
            }

            @Nullable
            @Override
            public ResourceLocation getAdvancementId() {
                return null;
            }
        };
    }

    /** 由快照构造 GTRecipe。 */
    @Nullable
    public static GTRecipe build(GTRecipeType type, ResourceLocation id, RecipeSnapshot snap) {
        try {
            Map<RecipeCapability<?>, List<Content>> inputs = new IdentityHashMap<>();
            Map<RecipeCapability<?>, List<Content>> outputs = new IdentityHashMap<>();
            Map<RecipeCapability<?>, List<Content>> tickInputs = new IdentityHashMap<>();
            Map<RecipeCapability<?>, List<Content>> tickOutputs = new IdentityHashMap<>();

            put(inputs, ItemRecipeCapability.CAP, contentsOf(ItemRecipeCapability.CAP, snap.itemInputs));
            put(inputs, FluidRecipeCapability.CAP, contentsOf(FluidRecipeCapability.CAP, snap.fluidInputs));
            put(outputs, ItemRecipeCapability.CAP, contentsOf(ItemRecipeCapability.CAP, snap.itemOutputs));
            put(outputs, FluidRecipeCapability.CAP, contentsOf(FluidRecipeCapability.CAP, snap.fluidOutputs));

            // GT 的 EU 走 tickInputs/tickOutputs（见 GTRecipe#calculateEUt 的实现）。
            if (snap.inputEUt > 0L) {
                long amp = Math.max(1L, snap.inputAmperage);
                tickInputs.put(EURecipeCapability.CAP, List.of(
                        new Content(new EnergyStack(snap.inputEUt, amp), 10000, 10000, 0)));
            }
            if (snap.outputEUt > 0L) {
                long amp = Math.max(1L, snap.outputAmperage);
                tickOutputs.put(EURecipeCapability.CAP, List.of(
                        new Content(new EnergyStack(snap.outputEUt, amp), 10000, 10000, 0)));
            }

            List<RecipeCondition<?>> conditions = new ArrayList<>();
            for (ConditionRef ref : snap.conditions) {
                RecipeCondition<?> condition = conditionOf(ref);
                if (condition != null) conditions.add(condition);
            }

            return new GTRecipe(type, id,
                    inputs, outputs, tickInputs, tickOutputs,
                    new IdentityHashMap<>(), new IdentityHashMap<>(),
                    new IdentityHashMap<>(), new IdentityHashMap<>(),
                    conditions, List.of(), new CompoundTag(), snap.duration,
                    type.getCategory(), -1);
        } catch (Throwable t) {
            RewMod.LOGGER.error("[{}] 配方 {} 构造失败", RewMod.MOD_ID, snap.id, t);
            return null;
        }
    }

    private static void put(Map<RecipeCapability<?>, List<Content>> map,
                            RecipeCapability<?> cap, List<Content> contents) {
        if (contents != null && !contents.isEmpty()) map.put(cap, contents);
    }

    private static List<Content> contentsOf(RecipeCapability<?> cap, List<ContentRef> refs) {
        List<Content> out = new ArrayList<>(refs.size());
        for (ContentRef ref : refs) {
            Content c = contentOf(cap, ref);
            if (c != null) out.add(c);
        }
        return out;
    }

    @Nullable
    private static Content contentOf(RecipeCapability<?> cap, ContentRef ref) {
        int maxChance = ref.maxChance <= 0 ? 10000 : ref.maxChance;

        // chance 必须原样保留，不能把 0 改写成 10000。
        // GT 用 `chance == 0` 表示「不消耗」（催化剂）：见 ItemRecipeCapability 里
        //   if (content.chance == 0) { nonConsumables.addTo(ing, count); continue; }
        // 以及 FluidRecipeCapability / EURecipeCapability 的同名分支。
        // 早先这里写的是 `ref.chance <= 0 ? 10000 : ref.chance`，会把所有催化剂
        // （包括编程电路、模具这类 notConsumable 输入）重建得「会被消耗」。
        int chance = Math.max(0, Math.min(ref.chance, maxChance));

        // 编程电路优先于 raw 回放：作者在编辑器里改过配置号后，raw 里还是旧号，
        // 必须以 circuitConfig 为准重新构造，否则改了等于没改。
        if (ref.circuit && cap == ItemRecipeCapability.CAP) {
            try {
                int cfg = Math.max(0, Math.min(32, ref.circuitConfig));
                // 与 GT 的 circuitMeta(n) 逐字对齐：它内部是
                // notConsumable(IntCircuitIngredient.of(n))，而 notConsumable 会把
                // chance 置 0 后再写入。所以这里写死 0，而不是沿用 ref.chance ——
                // 旧草稿里电路条目的 chance 曾被错误地存成 10000，写死 0 可以兜住它。
                return new Content(IntCircuitIngredient.of(cfg), 0, maxChance, 0);
            } catch (Throwable t) {
                RewMod.LOGGER.warn("[{}] 编程电路 #{} 重建失败: {}",
                        RewMod.MOD_ID, ref.circuitConfig, t.toString());
                return null;
            }
        }

        // 其次：原样 JSON 回放，无损。
        if (ref.raw != null && !ref.raw.isBlank()) {
            try {
                JsonElement el = JsonParser.parseString(ref.raw);
                Content replayed = cap.serializer.fromJsonContent(el);
                if (replayed != null) {
                    // 回放之后必须按 ref.amount 覆写一遍数量，并且把原料「升级」成
                    // SizedIngredient —— 两件事缺一不可，原因见 normalizeAmount 的注释。
                    Object inner = normalizeAmount(cap, replayed.content, ref.amount);
                    // 概率取编辑器里的值（作者可能刚改过），tierChanceBoost 沿用原始内容 ——
                    // 那是「机器等级提升带来的概率加成」，编辑器里没有对应输入项，丢了就是有损。
                    return new Content(inner, chance, maxChance, replayed.tierChanceBoost);
                }
            } catch (Throwable t) {
                RewMod.LOGGER.warn("[{}] 内容 {} 原始 JSON 解析失败，退化为按 ID 重建: {}",
                        RewMod.MOD_ID, ref.id, t.toString());
            }
        }
        // 兜底：只有 id + 数量（+ 可选 NBT）可用（手写草稿 / 极旧缓存 / raw 解析失败）。
        try {
            if (cap == ItemRecipeCapability.CAP) {
                ResourceLocation rl = ResourceLocation.tryParse(ref.id);
                if (rl == null) return null;
                Item item = BuiltInRegistries.ITEM.get(rl);
                if (item == null) return null;
                int count = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, ref.amount));
                ItemStack stack = new ItemStack(item, count);
                if (ref.nbt != null && !ref.nbt.isBlank()) {
                    try {
                        stack.setTag(net.minecraft.nbt.TagParser.parseTag(ref.nbt));
                    } catch (Throwable t) {
                        // NBT 坏掉不该连物品一起丢掉：按无 NBT 重建，作者至少还能看到这一条。
                        RewMod.LOGGER.warn("[{}] 内容 {} 的 NBT 解析失败，退化为无 NBT 重建: {}",
                                RewMod.MOD_ID, ref.id, t.toString());
                    }
                }
                // 数量必须交给 SizedIngredient —— 这是本模组「数量恒为 1」的根因所在。
                //
                // GT 取数量时只认这种类型（见 ItemRecipeCapability 里
                //   if (ing instanceof SizedIngredient sized) count = sized.getAmount();
                //   else count = 1;
                // ），任何别的 Ingredient 一律按 1 计算，哪怕栈本身带着 count=64。
                // 早先这里写的是 Ingredient.of(stack)，它对数量不敏感 ——
                // 于是新建的配方一进游戏就只剩 1 个，作者怎么改都没用。
                return new Content(SizedIngredient.create(stack), chance, maxChance, 0);
            }
            if (cap == FluidRecipeCapability.CAP) {
                ResourceLocation rl = ResourceLocation.tryParse(ref.id);
                if (rl == null) return null;
                var fluid = BuiltInRegistries.FLUID.get(rl);
                if (fluid == null) return null;
                int amount = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, ref.amount));
                return new Content(FluidIngredient.of(fluid, amount), chance, maxChance, 0);
            }
        } catch (Throwable t) {
            RewMod.LOGGER.warn("[{}] 内容 {} 重建失败: {}", RewMod.MOD_ID, ref.id, t.toString());
        }
        return null;
    }

    /**
     * 让「回放出来的原料」真正带着 {@code ref.amount}。
     *
     * <p>这里要解决的是同一个 bug 的另一半：<b>GT 只从
     * {@code SizedIngredient} 读数量</b>。见 {@code ItemRecipeCapability}：
     * <pre>
     * if (ing instanceof SizedIngredient sized) count = sized.getAmount();
     * else if (ing instanceof IntProviderIngredient provider) count = ...;
     * else count = 1;
     * </pre>
     * 也就是说，一个 <b>普通</b> {@code Ingredient}（原版配方与不少模组配方的常见写法）
     * 无论它包着的栈写着 64 还是 1，机器都只按 1 算。
     *
     * <p>所以这里做两件事：
     * <ol>
     * <li>本来就是 {@code SizedIngredient} 的，改它的 amount；</li>
     * <li>普通 {@code Ingredient} 的，<b>包成</b> {@code SizedIngredient}
     * （用 {@code SizedIngredient.create(inner, amount)} 保留它原本的匹配规则 ——
     * 标签、多选材料、NBT 断言都不动），这样数量才会被 GT 认可。</li>
     * </ol>
     * 编程电路（{@code IntCircuitIngredient}）与靠随机数取量的
     * {@code IntProviderIngredient} 不能包：前者数量恒为 1 且靠 NBT 编号区分，
     * 后者本身就在表达数量范围，包起来会把它压成一个定值。
     */
    private static Object normalizeAmount(RecipeCapability<?> cap, Object inner, long amount) {
        if (inner == null) return null;
        int target = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, amount));

        if (cap != ItemRecipeCapability.CAP) {
            // 流体：数量就是 FluidIngredient 自己的字段。
            return withAmount(inner, target);
        }

        if (inner instanceof Ingredient ing) {
            // 这两种自带数量语义，不能包。
            if (ing instanceof IntCircuitIngredient || ing instanceof IntProviderIngredient) {
                return inner;
            }
            if (ing instanceof SizedIngredient sized) {
                if (sized.getAmount() != target) sized.setAmount(target);
                return sized;
            }
            // 普通 Ingredient：包一层，数量才会被 GT 取到。
            try {
                return SizedIngredient.create(ing, target);
            } catch (Throwable t) {
                RewMod.LOGGER.warn("[{}] 原料包装为 SizedIngredient 失败，数量可能被按 1 处理: {}",
                        RewMod.MOD_ID, t.toString());
                return inner;
            }
        }
        return withAmount(inner, target);
    }

    /**
     * 把数量写进已知容器（物品 {@code SizedIngredient} / 流体 {@code FluidIngredient}）。
     *
     * <p>物品走 {@code setAmount}（内部会把 {@code changed} 置位，缓存的 itemStacks 才会重建）；
     * 流体那个字段是 protected，只能反射。改不动时记一条警告，不静默吞掉。
     */
    private static Object withAmount(Object inner, long amount) {
        if (inner == null) return null;
        int target = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, amount));

        if (inner instanceof SizedIngredient sized) {
            if (sized.getAmount() != target) sized.setAmount(target);
            return inner;
        }
        if (inner instanceof FluidIngredient) {
            try {
                java.lang.reflect.Field f = FluidIngredient.class.getDeclaredField("amount");
                f.setAccessible(true);
                if (f.getInt(inner) != target) f.setInt(inner, target);
            } catch (Throwable t) {
                RewMod.LOGGER.warn("[{}] 流体数量改不动（{}），将沿用原始数量 {}",
                        RewMod.MOD_ID, t.toString(), target);
            }
            return inner;
        }
        // EU / 其他能力：数量由各自的结构表达，不在这里改。
        return inner;
    }

    @Nullable
    private static RecipeCondition<?> conditionOf(ConditionRef ref) {
        if (ref.json == null || ref.json.isBlank()) return null;
        try {
            return RecipeCondition.deserialize(JsonParser.parseString(ref.json).getAsJsonObject());
        } catch (Throwable t) {
            RewMod.LOGGER.warn("[{}] 条件 {} 还原失败，已丢弃: {}",
                    RewMod.MOD_ID, ref.type, t.toString());
            return null;
        }
    }
}
