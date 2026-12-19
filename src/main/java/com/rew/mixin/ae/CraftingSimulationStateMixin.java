package com.rew.mixin.ae;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.inv.CraftingSimulationState;

import com.rew.compat.ae.AeTemplateSearch;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * AE2 合成模拟缓存：候选项原本只按同物品的耐久变体查找，
 * 这里补上同标签的 GTCEu 可损坏工具，供计算阶段选择替代品。
 */
@Mixin(value = CraftingSimulationState.class, remap = false)
public abstract class CraftingSimulationStateMixin {

    @Shadow
    private KeyCounter modifiableCache;

    @Shadow
    private KeyCounter unmodifiedCache;

    @Inject(method = "findFuzzyTemplates", at = @At("RETURN"), cancellable = true, remap = false)
    private void rew$expandTemplates(AEKey input, CallbackInfoReturnable<Iterable<AEKey>> cir) {
        Iterable<AEKey> expanded = AeTemplateSearch.expand(modifiableCache, cir.getReturnValue(), input);
        cir.setReturnValue(expanded);
    }

    /**
     * 原生 {@code cacheFuzzy} 用一个「同物品模糊查找是否为空」的检查判断本输入有没有缓存过；
     * 当替代品是「不同物品、同标签」时，这个检查会一直为空，导致每次查找都重复向缓存
     * 追加同一批候选（数量被越加越大）。这里在 cacheFuzzy 结束时补一个 0 数量的标记，
     * 让下一次检查能看见「已经缓存过」，与 AE 自身的零值占位写法一致。
     */
    @Inject(method = "cacheFuzzy", at = @At("RETURN"), remap = false)
    private void rew$markCached(AEKey what, CallbackInfo ci) {
        if (what == null) return;
        if (unmodifiedCache.findFuzzy(what, FuzzyMode.IGNORE_ALL).isEmpty()) {
            unmodifiedCache.add(what, 0);
        }
    }
}
