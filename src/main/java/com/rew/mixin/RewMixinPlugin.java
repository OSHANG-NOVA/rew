package com.rew.mixin;

import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLLoader;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Mixin 配置插件：AE2 兼容补丁只在装有 AE2 时生效。
 *
 * <p>本模组对 AE2 是**软兼容**：不把它写进 mods.toml 的必选依赖，整合包不装 AE2 时
 * 这些 Mixin 全部跳过，Rew 的其余功能照常工作。
 */
public class RewMixinPlugin implements IMixinConfigPlugin {

    private static final String AE_PACKAGE = "com.rew.mixin.ae.";
    private boolean aePresent;

    @Override
    public void onLoad(String mixinPackage) {
        aePresent = detectAe2();
    }

    private static boolean detectAe2() {
        try {
            var loading = FMLLoader.getLoadingModList();
            if (loading != null && loading.getModFileById("ae2") != null) {
                return true;
            }
        } catch (Throwable ignored) {
            // 早期加载阶段拿不到列表时退回 ModList。
        }
        try {
            return ModList.get() != null && ModList.get().isLoaded("ae2");
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName != null && mixinClassName.startsWith(AE_PACKAGE)) {
            return aePresent;
        }
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
