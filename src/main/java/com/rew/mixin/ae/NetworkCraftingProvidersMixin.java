package com.rew.mixin.ae;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AEKeyFilter;
import appeng.me.service.helpers.NetworkCraftingProviders;

import com.rew.compat.ae.AeTemplateSearch;

import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 可合成物品索引：当精确输入找不到可合成的替代品时，再看同标签的 GTCEu 可损坏工具。
 */
@Mixin(value = NetworkCraftingProviders.class, remap = false)
public abstract class NetworkCraftingProvidersMixin {

    @Shadow
    private KeyCounter craftableItemsList;

    @Inject(method = "getFuzzyCraftable", at = @At("RETURN"), cancellable = true, remap = false)
    private void rew$findTagCraftable(AEKey whatToCraft, AEKeyFilter filter,
                                      CallbackInfoReturnable<AEKey> cir) {
        if (cir.getReturnValue() != null) return;
        AEKey sibling = AeTemplateSearch.findTagSibling(craftableItemsList, whatToCraft, filter::matches);
        if (sibling != null) {
            cir.setReturnValue(sibling);
        }
    }
}
