package com.rew.mixin.ae;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.inv.NetworkCraftingSimulationState;

import com.rew.compat.ae.AeTemplateSearch;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 网络库存快照：把同标签的 GTCEu 可损坏工具也纳入模糊查找的候选来源，
 * 这样上层模拟缓存才能把它们放进候选集。
 */
@Mixin(value = NetworkCraftingSimulationState.class, remap = false)
public abstract class NetworkCraftingSimulationStateMixin {

    @Shadow
    private KeyCounter list;

    @Inject(method = "findFuzzyParent", at = @At("RETURN"), cancellable = true, remap = false)
    private void rew$expandFuzzyParent(AEKey input, CallbackInfoReturnable<Iterable<AEKey>> cir) {
        Iterable<AEKey> expanded = AeTemplateSearch.expand(list, cir.getReturnValue(), input);
        cir.setReturnValue(expanded);
    }
}
