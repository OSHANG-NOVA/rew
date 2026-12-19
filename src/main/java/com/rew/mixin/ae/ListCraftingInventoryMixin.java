package com.rew.mixin.ae;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.inv.ListCraftingInventory;

import com.rew.compat.ae.AeTemplateSearch;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * CPU 内部库存：候选键同样需要补上同标签的 GTCEu 可损坏工具。
 */
@Mixin(value = ListCraftingInventory.class, remap = false)
public abstract class ListCraftingInventoryMixin {

    @Shadow
    public KeyCounter list;

    @Inject(method = "findFuzzyTemplates", at = @At("RETURN"), cancellable = true, remap = false)
    private void rew$expandTemplates(AEKey input, CallbackInfoReturnable<Iterable<AEKey>> cir) {
        Iterable<AEKey> expanded = AeTemplateSearch.expand(list, cir.getReturnValue(), input);
        cir.setReturnValue(expanded);
    }
}
