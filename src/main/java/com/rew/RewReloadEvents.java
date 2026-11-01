package com.rew;

import com.rew.data.GtRecipeInjector;
import com.rew.data.vanilla.VanillaRecipeInjector;

import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 把「重建 GT 动态配方包」接进原版 {@code /reload}。
 *
 * <p>时机说明（这是整个修复的关键）：Forge 在
 * {@code ReloadableServerResources#loadResources} 里先组装原版监听器列表
 * （{@code tagManager, lootData, recipes, functionLibrary, advancements}），
 * 再调 {@code ForgeEventFactory.onResourceReload(...)} —— 本事件就在这里**同步**触发，
 * 最后才 {@code SimpleReloadInstance.create(...)} 让各监听器开始读资源。
 *
 * <p>因此在这个事件里改 {@code GTDynamicDataPack.CONTENTS}，
 * {@code RecipeManager} 随后读到的就是新内容；不需要把本模组做成一个 ReloadListener
 * （Forge 监听器是**追加在原版之后**的，做成监听器就来不及了）。
 *
 * <p>本类刻意放在 common 包、只依赖服务端可见的类：专用服务器同样受益。
 */
@Mod.EventBusSubscriber(modid = RewMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RewReloadEvents {

    private RewReloadEvents() {}

    @SubscribeEvent
    public static void onAddReloadListener(AddReloadListenerEvent event) {
        try {
            if (GtRecipeInjector.regenerateIfChanged()) {
                RewMod.LOGGER.info("[{}] 检测到禁用表/草稿变化，已在资源重载前重建 GT 配方包", RewMod.MOD_ID);
            }
        } catch (Throwable t) {
            // 绝不让本模组的失败拖垮整轮资源重载 —— 那样连原版 /reload 都用不了了。
            RewMod.LOGGER.error("[{}] 重建 GT 动态配方包失败，本轮沿用旧配方", RewMod.MOD_ID, t);
        }
    }

    /**
     * 世界加载完成后，把硬盘上固化过的原版配方装回运行库。
     *
     * <p>这是 {@code /rew ss} 的兑现点：作者固化一次之后，以后每次进游戏都自动生效，
     * 不需要再手动敲 {@code /rew rr}。<strong>冷启动只读硬盘、不重新构造</strong>
     * （{@link VanillaRecipeInjector#loadFromDisk()} 本身不扫描、不烘焙），
     * 若指纹与上次一致则连 {@code replaceRecipes} 都不做。
     *
     * <p>放在 {@code ServerStartedEvent} 而不是 {@code ServerAboutToStartEvent}：
     * 前者触发时 {@code RecipeManager} 已经装好全部配方（含 GT 烤好的几千条），
     * 我们的覆盖才有一个完整基底可依。
     */
    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        try {
            VanillaRecipeInjector.loadFromDisk();
            if (VanillaRecipeInjector.all().isEmpty()) return;
            // 这里是**无条件**应用，不能用 applyIfChanged：
            // loadFromDisk() 结束时会把指纹基线设成「刚读到的硬盘状态」，
            // 于是 hasChanged() 恒为 false，固化过的配方永远装不回去。
            // replaceRecipes 本身是毫秒级且幂等，每次开档跑一遍没有代价。
            int applied = VanillaRecipeInjector.applyToServer(event.getServer());
            if (applied > 0) {
                RewMod.LOGGER.info("[{}] 冷启动应用硬盘上的原版配方 {} 条", RewMod.MOD_ID, applied);
            }
        } catch (Throwable t) {
            // 同样不能让原版配方的问题影响世界加载。
            RewMod.LOGGER.error("[{}] 冷启动应用原版配方失败，本轮跳过", RewMod.MOD_ID, t);
        }
    }
}
