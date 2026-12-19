package com.rew.mixin.ae;

import appeng.api.crafting.IPatternDetails;
import appeng.crafting.pattern.AECraftingPattern;

import com.rew.compat.AeToolNbtCompat;
import com.rew.compat.ae.AeCompatInput;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 合成台样板（分子装配室）的输入兼容包装。
 *
 * <p>AE2 的 CPU 在真正执行合成时，会用 {@code CraftingCpuHelper.getValidItemTemplates}
 * 遍历输入并调用 {@code IInput.isValid} 过滤。合成台样板默认只认样板里写死的那个
 * 物品 + NBT；GTCEu 工具用几次就换一个耐久值，于是计划里列的是仓库里实际有的那把，
 * CPU 库存里也是它，但样板 {@code possibleInputs[0]} 是编码时的旧 NBT，过滤不通过，
 * 合成任务就永远卡在“计划数量”不动。这里把合成台样板的输入也包一层兼容判定，
 * 让同物品不同耐久、以及同标签的其他 GTCEu 可损坏工具都能通过校验。
 *
 * <p>只放宽 GTCEu 可损坏工具；电路、模具、普通材料照旧精确匹配。
 */
@Mixin(value = AECraftingPattern.class, remap = false)
public abstract class AECraftingPatternMixin {

    @Inject(method = "getInputs", at = @At("RETURN"), cancellable = true, remap = false)
    private void rew$wrapCraftingInputs(CallbackInfoReturnable<IPatternDetails.IInput[]> cir) {
        if (!AeToolNbtCompat.enabled()) return;
        IPatternDetails.IInput[] original = cir.getReturnValue();
        if (original == null) return;
        IPatternDetails.IInput[] wrapped = new IPatternDetails.IInput[original.length];
        for (int i = 0; i < original.length; i++) {
            wrapped[i] = original[i] == null ? null : new AeCompatInput(original[i]);
        }
        cir.setReturnValue(wrapped);
    }
}
