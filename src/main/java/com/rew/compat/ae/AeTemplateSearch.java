package com.rew.compat.ae;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;

import com.rew.compat.AeToolNbtCompat;

import net.minecraft.world.item.ItemStack;

import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * AE2 合成模拟/执行时用的候选模板查找。
 *
 * <p>AE2 原生只按「同一个物品」的耐久条做模糊查找；不同物品之间即使同属一个标签
 * （比如同一种锻造锤的不同材质版本）也不会互相看见。这里在原结果之后补上那些
 * 「同标签的 GTCEu 可损坏工具」键，原结果（同物品不同耐久）仍然排在前面。
 */
public final class AeTemplateSearch {

    private AeTemplateSearch() {}

    /**
     * 在原生候选之后追加快捷版本。
     *
     * @param source  实际可用的键集合（网络缓存 / CPU 库存）
     * @param original 原生查找结果（同物品的耐久变体）
     * @param input   样板要求的模板键
     */
    public static Iterable<AEKey> expand(KeyCounter source, Iterable<AEKey> original, AEKey input) {
        if (original == null) original = java.util.Collections.emptyList();
        if (!AeToolNbtCompat.enabled() || source == null || input == null) return original;
        if (!(input instanceof AEItemKey inputKey)) return original;

        ItemStack wanted = inputKey.toStack();
        if (!AeToolNbtCompat.isCompatItem(wanted)) return original;

        // 先收集「不在原结果里」的新增键；一个都没有时原样返回，避免干扰无关物品的原有行为。
        Set<AEKey> extra = null;
        for (var entry : source) {
            AEKey key = entry.getKey();
            boolean already = false;
            for (AEKey o : original) {
                if (o.equals(key)) {
                    already = true;
                    break;
                }
            }
            if (already) continue;
            if (!(key instanceof AEItemKey keyItem)) continue;
            ItemStack stack = keyItem.toStack();
            if (!AeToolNbtCompat.isCompatItem(stack)) continue;
            if (AeToolNbtCompat.matchesTool(wanted, stack)) {
                if (extra == null) extra = new LinkedHashSet<>();
                extra.add(key);
            }
        }
        if (extra == null) return original;
        Set<AEKey> out = new LinkedHashSet<>();
        original.forEach(out::add);
        out.addAll(extra);
        return out;
    }

    /** 在可合成的键里找同标签的 GTCEu 可损坏工具（原生只找同物品）。 */
    @Nullable
    public static AEKey findTagSibling(KeyCounter source, AEKey input, Predicate<AEKey> filter) {
        if (!AeToolNbtCompat.enabled() || source == null || input == null) return null;
        if (!(input instanceof AEItemKey inputKey)) return null;
        ItemStack wanted = inputKey.toStack();
        if (!AeToolNbtCompat.isCompatItem(wanted)) return null;

        for (var entry : source) {
            AEKey key = entry.getKey();
            if (key.equals(input)) continue;
            if (!(key instanceof AEItemKey keyItem)) continue;
            ItemStack stack = keyItem.toStack();
            if (!AeToolNbtCompat.isCompatItem(stack)) continue;
            if (!AeToolNbtCompat.matchesTool(wanted, stack)) continue;
            if (filter == null || filter.test(key)) return key;
        }
        return null;
    }
}
