package com.rew.mixin.ae;

import appeng.api.crafting.IPatternDetails;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.crafting.pattern.AEProcessingPattern;

import com.rew.compat.AeToolNbtCompat;
import com.rew.compat.ae.AeCompatInput;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * AE2 处理样板兼容：让 GTCEu 的可损坏工具输入不必 NBT 完全一致。
 *
 * <p>只改 {@link AEProcessingPattern}（发给 GT 机器的那种处理样板），
 * 不影响合成台样板、石切、锻造台样板的原有匹配逻辑。
 */
@Mixin(value = AEProcessingPattern.class, remap = false)
public abstract class AEProcessingPatternMixin {

    @Shadow
    private appeng.api.stacks.GenericStack[] sparseInputs;

    /**
     * 把每个输入包一层兼容输入。
     *
     * <p>AE 的合成计算（CraftingCpuHelper）与 CPU 推送都会调 {@code details.getInputs()}
     * 拿到输入再调 {@code isValid}，所以只包这里就能同时覆盖两个阶段。
     */
    @Inject(method = "getInputs", at = @At("RETURN"), cancellable = true, remap = false)
    private void rew$wrapInputs(CallbackInfoReturnable<IPatternDetails.IInput[]> cir) {
        if (!AeToolNbtCompat.enabled()) return;
        IPatternDetails.IInput[] original = cir.getReturnValue();
        if (original == null) return;
        IPatternDetails.IInput[] wrapped = new IPatternDetails.IInput[original.length];
        for (int i = 0; i < original.length; i++) {
            wrapped[i] = original[i] == null ? null : new AeCompatInput(original[i]);
        }
        cir.setReturnValue(wrapped);
    }

    /**
     * 处理样板在「有重复输入被压缩」时会按模板键的精确值去输入池里取物品。
     * 用了替代工具（不同耐久/同标签）后，池里只有实际键、没有模板键，原实现会抛
     * 「Expected at least ... but only 0 available」。这里按实际提取到的键重新分发。
     *
     * <p>只有「稀疏槽位数 ≠ 压缩后的输入数」且存在替代键时才接管；其它情况交回原逻辑。
     */
    @Inject(method = "pushInputsToExternalInventory", at = @At("HEAD"), cancellable = true, remap = false)
    private void rew$pushSubstitutes(KeyCounter[] inputHolder,
                                     IPatternDetails.PatternInputSink inputSink,
                                     CallbackInfo ci) {
        if (!AeToolNbtCompat.enabled()) return;
        IPatternDetails self = (IPatternDetails) (Object) this;
        IPatternDetails.IInput[] condensed = self.getInputs();
        if (sparseInputs == null || condensed == null) return;
        // 只有压缩过的样板才走原实现的精确模板键路径；没压缩的由默认逻辑按实际键推送。
        if (sparseInputs.length == condensed.length) return;

        // 检查是否真的出现了替代键；没有就交回原实现，避免干扰正常样板。
        boolean substituted = false;
        for (int j = 0; j < condensed.length; j++) {
            var possible = condensed[j].getPossibleInputs();
            if (possible == null || possible.length == 0 || inputHolder == null || j >= inputHolder.length) continue;
            AEKey templateKey = possible[0].what();
            for (var entry : inputHolder[j]) {
                if (!entry.getKey().equals(templateKey)) {
                    substituted = true;
                    break;
                }
            }
            if (substituted) break;
        }
        if (!substituted) return;

        // 先把每个压缩输入对应的实际键/数量记下来，验证够用后再真正推送。
        List<LinkedHashMap<AEKey, Long>> remaining = new ArrayList<>(condensed.length);
        for (int j = 0; j < condensed.length; j++) {
            LinkedHashMap<AEKey, Long> map = new LinkedHashMap<>();
            if (inputHolder != null && j < inputHolder.length) {
                for (var entry : inputHolder[j]) {
                    long v = entry.getLongValue();
                    if (v > 0) map.merge(entry.getKey(), v, Long::sum);
                }
            }
            remaining.add(map);
        }

        record Push(AEKey key, long amount) {}
        List<Push> plan = new ArrayList<>();
        for (var sparse : sparseInputs) {
            if (sparse == null) continue;
            AEKey templateKey = sparse.what();
            long needed = sparse.amount();
            int idx = -1;
            for (int j = 0; j < condensed.length; j++) {
                var possible = condensed[j].getPossibleInputs();
                if (possible != null && possible.length > 0 && possible[0].what().equals(templateKey)) {
                    idx = j;
                    break;
                }
            }
            if (idx < 0) return; // 找不到对应输入，交回原实现
            var pool = remaining.get(idx);
            for (var it = pool.entrySet().iterator(); it.hasNext() && needed > 0; ) {
                var entry = it.next();
                long take = Math.min(needed, entry.getValue());
                plan.add(new Push(entry.getKey(), take));
                entry.setValue(entry.getValue() - take);
                needed -= take;
                if (entry.getValue() <= 0) it.remove();
            }
            if (needed > 0) return; // 数量不够，交回原实现（它会给出正确的错误信息）
        }

        for (Push p : plan) {
            inputSink.pushInput(p.key(), p.amount());
        }
        ci.cancel();
    }
}
