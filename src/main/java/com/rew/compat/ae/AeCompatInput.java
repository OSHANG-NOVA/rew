package com.rew.compat.ae;

import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;

import com.rew.compat.AeToolNbtCompat;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import org.jetbrains.annotations.Nullable;

/**
 * 包在 AE2 样板输入外层的兼容输入。
 *
 * <p>只改一件事：{@link #isValid} 先按原逻辑判断；失败时，如果这是 GTCEu 的可损坏工具，
 * 就接受「同物品不同耐久」与「同标签的其他 GTCEu 可损坏工具」。其余方法原样转发，
 * 不改变数量、剩余物等任何语义。
 */
public final class AeCompatInput implements IPatternDetails.IInput {

    private final IPatternDetails.IInput delegate;

    public AeCompatInput(IPatternDetails.IInput delegate) {
        this.delegate = delegate;
    }

    @Override
    public GenericStack[] getPossibleInputs() {
        return delegate.getPossibleInputs();
    }

    @Override
    public long getMultiplier() {
        return delegate.getMultiplier();
    }

    @Override
    public boolean isValid(AEKey input, Level level) {
        if (delegate.isValid(input, level)) return true;
        if (!AeToolNbtCompat.enabled()) return false;
        if (!(input instanceof AEItemKey candidateKey)) return false;

        GenericStack[] possible = delegate.getPossibleInputs();
        if (possible == null || possible.length == 0) return false;

        // 用副本而不是 getReadOnlyStack()：GT 的 getMaxDamage() 可能往 NBT 缓存里写东西，
        // 而 AEItemKey 的只读栈与内部 tag 共享引用，直接碰它有污染键的风险。
        ItemStack candidate = candidateKey.toStack();
        if (!AeToolNbtCompat.isCompatItem(candidate)) return false;

        for (GenericStack template : possible) {
            if (template == null || !(template.what() instanceof AEItemKey templateKey)) continue;
            ItemStack wanted = templateKey.toStack();
            if (AeToolNbtCompat.matchesTool(wanted, candidate)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    @Override
    public AEKey getRemainingKey(AEKey template) {
        return delegate.getRemainingKey(template);
    }
}
