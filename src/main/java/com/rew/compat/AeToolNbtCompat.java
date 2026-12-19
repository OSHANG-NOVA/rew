package com.rew.compat;

import com.rew.RewConfig;
import com.rew.RewMod;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.Collection;

/**
 * AE2 兼容补丁的判定核心。
 *
 * <p>为什么需要它：AE2 的合成/处理样板按「物品 + NBT」精确匹配 ME 网络里的物品。
 * 而 GTCEu 的工具（手锯、锤子、螺丝刀、扳手……）每次合成都会掉耐久，
 * 其 NBT 里的 Damage 一直在变，于是样板里只要写了某个具体的耐久值，
 * 仓库里那把工具就因为 Damage 对不上而被判定为「没有」，下单直接失败。
 *
 * <p>这里给出统一的「放宽匹配」规则，Mixin 只负责把它挂到 AE2 的判定点上：
 * <ol>
 * <li>仅当 {@link RewConfig#aeToolNbtCompat} 开启（默认开）时生效；</li>
 * <li>只放宽 gtceu 命名空间、且本身可损坏（会掉耐久）的工具物品 —— 电路、模具、普通材料一律照旧精确匹配；</li>
 * <li>替代品优先级：先同一种物品的其他耐久，再同一标签下的其他 GTCEu 可损坏工具。</li>
 * </ol>
 *
 * <p>工具类无状态、无 AE 依赖，方便单测与排查。
 */
public final class AeToolNbtCompat {

    /** 配置文件读不到时的兜底值：与 {@link RewConfig#aeToolNbtCompat} 的默认值保持一致。 */
    private static final boolean DEFAULT_ENABLED = true;

    private AeToolNbtCompat() {}

    /** 开关是否开启。配置类尚未初始化时按默认值（开）处理。 */
    public static boolean enabled() {
        try {
            return RewConfig.get().aeToolNbtCompat;
        } catch (Throwable t) {
            return DEFAULT_ENABLED;
        }
    }

    /**
     * 一次「模板 → 候选」的匹配是否应当被放宽。
     *
     * @param wanted   样板/配方要求的键对应的物品栈（可能带旧 NBT）
     * @param candidate 仓库里实际有的物品键对应的物品栈
     * @return true 表示二者可视为同一种材料，不必 NBT 完全一致
     */
    public static boolean matchesTool(ItemStack wanted, ItemStack candidate) {
        if (!enabled()) return false;
        if (wanted == null || candidate == null || wanted.isEmpty() || candidate.isEmpty()) return false;
        if (!isCompatItem(wanted) || !isCompatItem(candidate)) return false;

        // 同一种物品：耐久不同也接受 —— 工具每用一次就换一个 Damage 值，
        // 要求它们一致等于永远匹配不上。
        if (wanted.is(candidate.getItem())) return true;

        // 不同物品：要求至少共享一个标签（例如同一把「锻造锤」的铜/铁/钢版本）。
        return shareAnyTag(wanted, candidate);
    }

    /** 是不是「应当被放宽」的物品：gtceu 命名空间、且可损坏。 */
    public static boolean isCompatItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        Item item = stack.getItem();
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
        if (key == null || !"gtceu".equals(key.getNamespace())) return false;
        // 可损坏：工具/武器/护甲这类有耐久的东西。电路、模具、普通材料都不可损坏。
        return stack.isDamageableItem() || item.canBeDepleted();
    }

    /** 两个物品是否共享任意一个物品标签。 */
    public static boolean shareAnyTag(ItemStack a, ItemStack b) {
        // 先取较短的标签流做判断，减少遍历量；两边标签集都很小，直接遍历即可。
        final java.util.Set<TagKey<Item>> tagsA = new java.util.HashSet<>();
        a.getTags().forEach(tagsA::add);
        if (tagsA.isEmpty()) return false;
        return b.getTags().anyMatch(tagsA::contains);
    }

    /**
     * 给「标签匹配」准备的物品栈：清掉 NBT，只留物品与数量。
     *
     * <p>为什么要清：某些 AE2 的调用方会把候选键还原成 ItemStack 再交给 {@code Ingredient#test}
     * 之类的判定，而带旧 Damage 的 NBT 会让很多配方判定失败。我们只关心「是同一物品/同标签」。
     */
    public static ItemStack withoutTag(ItemStack source) {
        if (source == null || source.isEmpty()) return ItemStack.EMPTY;
        ItemStack copy = source.copy();
        copy.setTag((CompoundTag) null);
        return copy;
    }

    /** 当前候选集合是否包含任意一个 GTCEu 可损坏工具（供调试/判定短路用）。 */
    public static boolean anyTool(Collection<ItemStack> stacks) {
        if (stacks == null) return false;
        for (ItemStack s : stacks) {
            if (isCompatItem(s)) return true;
        }
        return false;
    }
}
