package com.rew.ui;

import com.lowdragmc.lowdraglib.gui.widget.ButtonWidget;
import com.lowdragmc.lowdraglib.gui.widget.LabelWidget;
import com.lowdragmc.lowdraglib.gui.widget.TextFieldWidget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import com.rew.data.vanilla.VanillaRecipeInjector;
import com.rew.data.vanilla.VanillaRecipeSnapshot;
import com.rew.data.vanilla.VanillaRecipeStore;
import com.rew.ui.widget.ScrollListWidget;
import com.rew.ui.widget.SeparatorWidget;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 原版配方总览 —— {@code /rew rec} 的第一屏。
 *
 * <p>左边是配方列表（可搜索），右边是当前选中项的摘要 + 操作按钮。
 * 与 GT 那侧 {@code RewEditorScreen} 的形态刻意保持一致（左列表 / 右详情），
 * 玩家在两个编辑器之间来回切换时不必重新适应布局。
 *
 * <p>列表内容来自 {@link VanillaRecipeInjector#recipes()}：既包含本模组新建的，
 * 也包含从运行库吸纳进来的既有原版配方（{@link VanillaRecipeInjector#absorbExisting}）。
 * 既有配方点开会进入同一个九宫格界面，保存后就是「覆盖」。
 */
public class VanillaRecipeListScreen extends WidgetGroup {

    private static final int MARGIN = 6;
    private static final int HEADER_H = 16;
    private static final int SEARCH_H = 14;
    private static final int LEFT_W = 220;

    private final ScrollListWidget<VanillaRecipeSnapshot> list;
    private final TextFieldWidget search;
    private final TextFieldWidget typeFilter;
    private final LabelWidget detailLabel;
    private final LabelWidget statusLabel;

    private String query = "";
    private String typeQuery = "";
    private VanillaRecipeSnapshot selected;
    private int keptScroll = 0;

    public VanillaRecipeListScreen() {
        super(0, 0, 0, 0);
        setBackground(RewTextures.panel());
        int w = UiOpenHelper.screenWidth();
        int h = UiOpenHelper.screenHeight();
        setSize(w, h);

        addWidget(new LabelWidget(MARGIN, MARGIN, "§b原版配方  §8/rew rec"));
        addWidget(makeButton(w - MARGIN - 58, MARGIN, 58, 14, "§e返回", this::goBack));
        addWidget(makeButton(w - MARGIN - 58 - 62, MARGIN, 58, 14, "§d固化硬盘", this::saveToDisk));
        addWidget(makeButton(w - MARGIN - 58 - 62 - 62, MARGIN, 58, 14, "§a热注入", this::applyNow));

        statusLabel = new LabelWidget(MARGIN, h - 18, "§7就绪");
        addWidget(statusLabel);

        // ---- 左：搜索 + 类型过滤 + 列表 ----
        int top = MARGIN + HEADER_H + 4;
        search = new TextFieldWidget(MARGIN, top, LEFT_W, SEARCH_H,
                () -> query, value -> {
                    query = value == null ? "" : value.toLowerCase(Locale.ROOT).trim();
                    refresh();
                });
        search.setClientSideWidget();
        search.setHoverTooltips("按配方 ID / 产物 ID 搜索");
        addWidget(search);

        typeFilter = new TextFieldWidget(MARGIN, top + SEARCH_H + 2, LEFT_W, SEARCH_H,
                () -> typeQuery, value -> {
                    typeQuery = value == null ? "" : value.toLowerCase(Locale.ROOT).trim();
                    refresh();
                });
        typeFilter.setClientSideWidget();
        typeFilter.setHoverTooltips("按类型过滤，例如 shaped / smelting / smithing；留空=全部");
        addWidget(typeFilter);

        int listTop = top + (SEARCH_H + 2) * 2 + 2;
        list = new ScrollListWidget<>(MARGIN, listTop, LEFT_W, h - listTop - 22);
        list.setOnClick(this::onSelect);
        list.setOnRightClick(snap -> {
            // 右键切换禁用态：既有配方走「不加载但保留」的语义，不删文件。
            boolean now = !VanillaRecipeInjector.isDisabled(snap.id);
            VanillaRecipeInjector.setDisabled(snap.id, now);
            refresh();
            setStatus(now ? "§c已禁用 " + snap.id : "§a已恢复 " + snap.id);
        });
        addWidget(list);

        // ---- 右：详情 + 操作 ----
        int rx = MARGIN + LEFT_W + MARGIN;
        int rw = w - rx - MARGIN;
        addWidget(SeparatorWidget.vertical(MARGIN + LEFT_W + MARGIN / 2, top, h - top - 22));

        detailLabel = new LabelWidget(rx, top, "");
        addWidget(detailLabel);

        addWidget(makeButton(rx, top + 26, 96, 14, "§a新建有序", () -> createNew(VanillaRecipeSnapshot.T_SHAPED)));
        addWidget(makeButton(rx + 100, top + 26, 96, 14, "§a新建无序", () -> createNew(VanillaRecipeSnapshot.T_SHAPELESS)));
        addWidget(makeButton(rx + 200, top + 26, 96, 14, "§a新建熔炉", () -> createNew(VanillaRecipeSnapshot.T_SMELTING)));

        addWidget(makeButton(rx, top + 44, 96, 14, "§e编辑选中", () -> {
            if (selected != null) open(selected);
        }));
        addWidget(makeButton(rx + 100, top + 44, 96, 14, "§c删除选中", this::deleteSelected));
        addWidget(makeButton(rx + 200, top + 44, 96, 14, "§7刷新列表", this::reloadAll));

        refresh();
    }

    // ------------------------------------------------------------------ 数据

    /** 重建列表行。左列宽 220，行文字必须自己压短，否则会被裁在中间。 */
    private void refresh() {
        keptScroll = list.getScrollYOffset();
        List<ScrollListWidget.RowSpec<VanillaRecipeSnapshot>> rows = new ArrayList<>();
        for (VanillaRecipeSnapshot snap : VanillaRecipeInjector.recipes().values()) {
            if (!typeQuery.isEmpty() && !snap.type.toLowerCase(Locale.ROOT).contains(typeQuery)) continue;
            if (!query.isEmpty()) {
                String hay = snap.id.toLowerCase(Locale.ROOT) + " "
                        + (snap.resultId == null ? "" : snap.resultId.toLowerCase(Locale.ROOT));
                if (!hay.contains(query)) continue;
            }
            String prefix = snap.userAdded ? "§a+ " : "§7  ";
            String disabled = VanillaRecipeInjector.isDisabled(snap.id) ? "§c[禁用] " : "";
            var spec = new ScrollListWidget.RowSpec<>(snap,
                    prefix + disabled + shortId(snap.id), 0xFFFFFFFF);
            spec.tooltip(snap.id + "\n" + CraftingGridScreen.typeName(snap.type)
                    + "\n产物 " + (snap.resultId == null || snap.resultId.isEmpty() ? "未设置" : snap.resultId)
                    + (snap.userAdded ? "\n本模组新建" : "\n既有配方（保存后覆盖）"));
            spec.selected(selected != null && selected.id.equals(snap.id));
            spec.disabledLook(VanillaRecipeInjector.isDisabled(snap.id));
            spec.icon(resultIcon(snap));
            rows.add(spec);
        }
        list.setRows(rows);
        list.setScrollYOffset(keptScroll);
        updateDetail();
    }

    private void updateDetail() {
        if (selected == null) {
            detailLabel.setText("§7从左侧选一条配方，或点上面的「新建」\n§8"
                    + "内存共 " + VanillaRecipeInjector.recipes().size() + " 条，"
                    + "禁用 " + VanillaRecipeInjector.disabledIds().size() + " 条\n§8"
                    + VanillaRecipeStore.describePaths());
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("§b").append(selected.id).append('\n');
        sb.append("§7类型 ").append(CraftingGridScreen.typeName(selected.type)).append('\n');
        if (VanillaRecipeSnapshot.isShapedLike(selected.type)) {
            sb.append("§7尺寸 ").append(selected.width).append('×').append(selected.height).append('\n');
        }
        sb.append("§7材料 ").append(selected.nonEmptySlots().size()).append(" 个\n");
        sb.append("§7产物 ").append(selected.resultId).append(" ×").append(selected.resultCount).append('\n');
        sb.append("§7状态 ").append(selected.userAdded ? "§a新建"
                        : (selected.modified ? "§e已改（覆盖原配方）" : "§7既有·未改"))
                .append(VanillaRecipeInjector.isDisabled(selected.id) ? " §c禁用" : " §a启用");
        detailLabel.setText(sb.toString());
    }

    // ------------------------------------------------------------------ 动作

    private void onSelect(VanillaRecipeSnapshot snap) {
        selected = snap;
        // 单击只选中，双击（=再点一次同一行）才进编辑，避免误点进编辑器。
        if (lastClickedId != null && lastClickedId.equals(snap.id)) {
            lastClickedId = null;
            open(snap);
            return;
        }
        lastClickedId = snap.id;
        list.refreshSelection(s -> selected != null && selected.id.equals(s.id));
        updateDetail();
    }

    /**
     * 双击判定用的「上一次点击的 id」。
     *
     * <p>刻意不用计时窗口：LDLib 的列表点击没有「双击」事件，而引入 System.currentTimeMillis
     * 会让操作手感变得不确定（快点两下算双击、慢点两下算两次选中）。这里用
     * 「点同一行两次即进入编辑」，行为可预测，也不需要玩家知道有双击这回事。
     */
    private String lastClickedId = null;

    private void open(VanillaRecipeSnapshot snap) {
        UiOpenHelper.openFullScreen(new CraftingGridScreen(snap.copy()), "原版配方 " + snap.id);
    }

    private void createNew(String type) {
        String id = nextId(type);
        VanillaRecipeSnapshot snap = VanillaRecipeSnapshot.ofType(id, type);
        VanillaRecipeInjector.put(snap.copy());
        UiOpenHelper.openFullScreen(new CraftingGridScreen(snap), "新建原版配方");
    }

    /** 生成一个不冲突的 id：{@code rew:<类型简称>_1、_2 …}。 */
    private String nextId(String type) {
        String base = type.substring(type.indexOf(':') + 1);
        for (int i = 1; i < 10000; i++) {
            String candidate = "rew:" + base + "_" + i;
            if (!VanillaRecipeInjector.recipes().containsKey(candidate)) return candidate;
        }
        return "rew:" + base + "_" + System.currentTimeMillis();
    }

    private void deleteSelected() {
        if (selected == null) {
            setStatus("§7先在左侧选一条配方");
            return;
        }
        // 既有配方（游戏自带）不能靠「从内存删掉」来消失：下次吸纳又会回来。
        // 对它们来说「删掉」的正确含义就是「禁用」，所以走禁用表。
        if (!VanillaRecipeInjector.isEffective(selected)) {
            VanillaRecipeInjector.setDisabled(selected.id, true);
            setStatus("§c已禁用既有配方 " + selected.id + "（游戏自带，无法删除）");
        } else {
            VanillaRecipeInjector.remove(selected.id);
            // 硬盘上如果也有一份，一并删掉，否则下次进游戏它又回来了。
            VanillaRecipeStore.delete(selected.id);
            setStatus("§c已删除 " + selected.id);
        }
        selected = null;
        refresh();
    }

    private void reloadAll() {
        var mc = net.minecraft.client.Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        if (server == null) {
            setStatus("§c当前不是单人世界");
            return;
        }
        int n = VanillaRecipeInjector.absorbExisting(server);
        setStatus("§a已吸纳 " + n + " 条运行库配方（共 " + VanillaRecipeInjector.recipes().size() + " 条）");
        refresh();
    }

    private void applyNow() {
        var mc = net.minecraft.client.Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        if (server == null) {
            setStatus("§c当前不是单人世界，无法热注入");
            return;
        }
        setStatus("§7正在热注入…");
        server.execute(() -> {
            int injected = VanillaRecipeInjector.applyToServer(server);
            mc.execute(() -> setStatus(injected < 0
                    ? "§c热注入失败，详见日志"
                    : "§a热注入完成：" + injected + " 条"));
        });
    }

    private void saveToDisk() {
        setStatus("§7正在写盘…");
        int n = VanillaRecipeStore.saveAll(VanillaRecipeInjector.all(),
                VanillaRecipeInjector.disabledIds());
        setStatus("§a已固化 " + n + " 条新建配方 + " + VanillaRecipeInjector.disabledIds().size()
                + " 条禁用 → " + VanillaRecipeStore.dir().toAbsolutePath());
        updateDetail();
    }

    private void goBack() {
        UiOpenHelper.openFullScreen(new RewEditorScreen(), "配方编辑器");
    }

    private void setStatus(String text) {
        statusLabel.setText(text);
    }

    // ------------------------------------------------------------------ 小工具

    private WidgetGroup makeButton(int x, int y, int w, int h, String label, Runnable onClick) {
        WidgetGroup g = new WidgetGroup(x, y, w, h);
        ButtonWidget btn = new ButtonWidget(0, 0, w, h, cd -> onClick.run());
        btn.setButtonTexture(RewTextures.button());
        g.addWidget(btn);
        g.addWidget(new LabelWidget(4, Math.max(1, (h - 8) / 2), label));
        return g;
    }

    private static ItemStack resultIcon(VanillaRecipeSnapshot snap) {
        if (snap.resultId == null || snap.resultId.isEmpty()) return ItemStack.EMPTY;
        ResourceLocation rl = ResourceLocation.tryParse(snap.resultId);
        if (rl == null) return ItemStack.EMPTY;
        var item = BuiltInRegistries.ITEM.get(rl);
        if (item == BuiltInRegistries.ITEM.get(BuiltInRegistries.ITEM.getDefaultKey())) return ItemStack.EMPTY;
        return new ItemStack(item);
    }

    /** 只保留路径段，namespace 为 minecraft 时完全省掉，让左列放得下。 */
    private static String shortId(String id) {
        if (id == null) return "";
        return id.startsWith("minecraft:") ? id.substring(10) : id;
    }
}
