package com.rew.ui.widget;

import com.lowdragmc.lowdraglib.gui.util.DrawerHelper;
import com.lowdragmc.lowdraglib.gui.widget.ButtonWidget;
import com.lowdragmc.lowdraglib.gui.widget.DraggableScrollableWidgetGroup;
import com.lowdragmc.lowdraglib.gui.widget.LabelWidget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import com.rew.data.ContentRef;
import com.rew.i18n.RewIcons;
import com.rew.ui.RewTextures;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 内容表控件 —— 「左输入表 / 右输出表」共用的那张表。
 *
 * <p>结构（按用户确认的形态）：
 * <pre>
 * ┌──────────────────────────┐
 * │ 输入                     │   ← 固定表头（不随内容滚动）
 * │ ┌──────────────────────┐ │
 * │ │ 物品 (2)             │ │   ← 以下整块可滚动 + 自动裁剪
 * │ │  ▸ 1x 铁锭  [×]      │ │
 * │ │ [+ 添加物品]         │ │
 * │ │ 流体 (1)             │ │
 * │ │  ▸ 1000 mB 水   [×]  │ │
 * │ │ [+ 添加流体]         │ │
 * │ └──────────────────────┘ │
 * └──────────────────────────┘
 * </pre>
 *
 * <p>每张表内部把物品与流体分开两段，而不是混排成一张带「类型列」的表 ——
 * 因为 GT 配方的 item 与 fluid 是两类独立 capability，混排会让导出与校验都产生歧义。
 *
 * <p><b>为什么要滚动视口</b>：大型多方块配方的输入输出动辄十几个条目，早先行是直接按 y
 * 加在本表上的，内容会画到表格框外、盖住下面的条件表，超出的部分既看不到也点不到。
 * 现在全部行塞进 {@link DraggableScrollableWidgetGroup}：它自带 scissor 裁剪、
 * 鼠标滚轮与可拖滚动条（宽度必须显式设置，LDLib 默认为 0 就不绘制）。
 */
public class ContentTableWidget extends WidgetGroup {

    /** 行高要容纳 16px 的物品/流体贴图。 */
    private static final int ROW_H = 18;
    private static final int HEADER_H = 12;
    private static final int ADD_BTN_H = 14;
    /** 滚动条宽度；内容超出一屏时出现，不超出时 LDLib 不画滑块。 */
    private static final int BAR_W = 4;

    private final String title;
    private final boolean inputSide;
    private final List<ContentRef> itemContents = new ArrayList<>();
    private final List<ContentRef> fluidContents = new ArrayList<>();

    /** 承载「物品段 + 流体段」的滚动视口；表头留在视口之外，滚动时始终可见。 */
    private final DraggableScrollableWidgetGroup viewport;

    /** 点击某行内容 → 请求外部打开选择器替换它。 */
    private Consumer<ContentRef> onEditContent = null;
    /** 点击「+」 → 请求外部打开选择器新增。参数 true=物品，false=流体。 */
    private Consumer<Boolean> onAddContent = null;
    /** 行内数量被改动 → 通知外部（编辑器据此标脏 / 重算摘要）。 */
    private Consumer<ContentRef> onAmountChanged = ref -> {};

    /** 行首图标宽 16，数量框从 20 起宽 40，名字从 62 起。 */
    private static final int NAME_X = 62;

    public ContentTableWidget(int x, int y, int width, int height,
                              String title, boolean inputSide,
                              List<ContentRef> initialItems, List<ContentRef> initialFluids) {
        super(x, y, width, height);
        this.title = title;
        this.inputSide = inputSide;
        if (initialItems != null) itemContents.addAll(initialItems);
        if (initialFluids != null) fluidContents.addAll(initialFluids);

        addWidget(new LabelWidget(2, 1, "§f" + title));

        // 视口占满表头以下的全部空间。高度可能为负（窗口极小时），兜到 0 防止 Size 抛异常。
        int viewH = Math.max(0, height - HEADER_H);
        this.viewport = new ClippedScrollGroup(0, HEADER_H, width, viewH);
        this.viewport.setYScrollBarWidth(BAR_W);
        this.viewport.setYBarStyle(RewTextures.scrollTrack(), RewTextures.scrollBar());
        addWidget(this.viewport);
    }

    public ContentTableWidget setOnEditContent(Consumer<ContentRef> handler) {
        this.onEditContent = handler;
        return this;
    }

    public ContentTableWidget setOnAddContent(Consumer<Boolean> handler) {
        this.onAddContent = handler;
        return this;
    }

    public ContentTableWidget setOnAmountChanged(Consumer<ContentRef> handler) {
        this.onAmountChanged = handler == null ? ref -> {} : handler;
        return this;
    }

    public List<ContentRef> items() {
        return itemContents;
    }

    public List<ContentRef> fluids() {
        return fluidContents;
    }

    public boolean isInputSide() {
        return inputSide;
    }

    public String tableTitle() {
        return title;
    }

    public void addItem(ContentRef ref) {
        itemContents.add(ref);
        rebuild();
    }

    public void addFluid(ContentRef ref) {
        fluidContents.add(ref);
        rebuild();
    }

    public void removeContent(ContentRef ref) {
        if (!itemContents.remove(ref)) {
            fluidContents.remove(ref);
        }
        rebuild();
    }

    /**
     * 设置本表的编程电路配置号；传 null 表示这张表不需要电路。
     *
     * <p>为什么电路不走「物品表的一行」：GT 的 33 种电路变体共用同一个物品 ID，
     * 只有 NBT 里的配置号不同。放进物品表里，33 种会长得一模一样、也无法一眼看出是几号。
     * 因此把它抽成编辑器顶部的一个数字输入项，这里只负责在底层列表里增删那一条。
     */
    public void setCircuit(Integer config) {
        itemContents.removeIf(r -> r.circuit);
        if (config != null) {
            itemContents.add(ContentRef.ofCircuit(config));
        }
        rebuild();
    }

    /** 本表当前的电路配置号；没有电路时返回 null。 */
    public Integer circuit() {
        for (ContentRef r : itemContents) {
            if (r.circuit) return r.circuitConfig;
        }
        return null;
    }

    public void replaceContent(ContentRef oldRef, ContentRef newRef) {
        int idx = itemContents.indexOf(oldRef);
        if (idx >= 0) {
            itemContents.set(idx, newRef);
        } else {
            idx = fluidContents.indexOf(oldRef);
            if (idx >= 0) {
                fluidContents.set(idx, newRef);
            }
        }
        rebuild();
    }

    /** 可供行使用的净宽：让出右侧滚动条与一点内边距，避免按钮被压在滚动条下面。 */
    private int contentWidth() {
        return Math.max(40, getSize().width - BAR_W - 2);
    }

    /**
     * 全量重建视口内的内容。
     *
     * <p>只清空视口而不是整张表 —— 表头与视口本身是常驻控件，清掉就没了。
     * 重建前记住滚动位置，否则每加一条内容都会跳回顶部（输入输出多的时候很难受）。
     */
    public void rebuild() {
        int keepScroll = viewport.getScrollYOffset();
        viewport.clearAllWidgets();

        int y = 0;
        y = buildSection(y, "物品", itemContents, true);

        // 物品段与流体段之间的横线。
        viewport.addWidget(SeparatorWidget.horizontal(2, y, contentWidth() - 4));
        y += 3;

        y = buildSection(y, "流体", fluidContents, false);

        // 内容变短时把滚动位置夹回合法范围；否则停在原处。
        int bottom = viewport.getWidgetBottomHeight();
        int maxScroll = Math.max(0, bottom - viewport.getSize().height);
        viewport.setScrollYOffset(Math.max(0, Math.min(keepScroll, maxScroll)));
    }

    private int buildSection(int startY, String sectionName, List<ContentRef> contents, boolean isItem) {
        int y = startY;

        // 编程电路不在表里占一行：它由编辑器顶部的「电路」配置项统一管理。
        // 33 种变体共用一个物品 ID，混进物品表里只能显示成同一个样子，没有可读性；
        // 数据仍留在底层列表里，保存时照常写回，只是不在这里渲染。
        List<ContentRef> visible = new ArrayList<>(contents.size());
        int circuits = 0;
        for (ContentRef ref : contents) {
            if (ref.circuit) {
                circuits++;
                continue;
            }
            visible.add(ref);
        }
        String countText = circuits > 0
                ? visible.size() + " + 电路×" + circuits
                : String.valueOf(visible.size());
        viewport.addWidget(new LabelWidget(2, y, "§7" + sectionName + " §8(" + countText + ")"));
        y += HEADER_H;

        for (ContentRef ref : visible) {
            viewport.addWidget(buildRow(y, ref, isItem));
            y += ROW_H;
        }

        // 「+ 添加」按钮：把该分段的能力类型告诉外部，由外部决定开物品还是流体选择器。
        ButtonWidget addBtn = new ButtonWidget(2, y, contentWidth() - 4, ADD_BTN_H,
                cd -> {
                    if (onAddContent != null) onAddContent.accept(isItem);
                });
        addBtn.setButtonTexture(RewTextures.button());
        addBtn.setHoverTooltips("添加" + sectionName + "（点击后选择" + sectionName + "）");
        viewport.addWidget(addBtn);
        viewport.addWidget(new LabelWidget(6, y + 3, "§a+ 添加" + sectionName));
        y += ADD_BTN_H + 4;
        return y;
    }

    private WidgetGroup buildRow(int y, ContentRef ref, boolean isItem) {
        int rowW = contentWidth();
        WidgetGroup row = new WidgetGroup(0, y, rowW, ROW_H);

        // 行首贴图：物品画物品，流体画流体自己的贴图。
        row.addWidget(new ContentIcon(1, (ROW_H - 16) / 2, ref, isItem));

        // 行主体：显示内容摘要（中文名 + 概率），文字让出图标、数量框与删除按钮的位置。
        String summary = summaryOf(ref);
        row.addWidget(new LabelWidget(NAME_X, 5, "§f" + summary));

        // 编辑按钮：点名字区域 → 打开选择器替换内容 / 改概率。
        // 注意它只盖住名字这一段：早先它盖了整行，把数量框的点击全吞掉了。
        ButtonWidget editBtn = new ButtonWidget(NAME_X - 2, 1, Math.max(20, rowW - NAME_X - 26), ROW_H - 2,
                cd -> {
                    if (onEditContent != null) onEditContent.accept(ref);
                });
        editBtn.setButtonTexture(RewTextures.transparent());
        editBtn.setHoverTooltips("点击替换内容 / 改概率；数量在左边的框里直接改");
        row.addWidget(editBtn);

        // 数量框：直接在这一行里改，不必再进一次选择器。
        //
        // 为什么必须放在这一行里、而且用 NumberBox：早先数量只能在新加物品的那个界面上填，
        // 加进配方之后就再也改不了了；而那个界面用的 TextFieldWidget 每帧都会把输入框
        // 拉回取值器的值，填什么都会被瞬间重置成 1。
        if (!ref.circuit) {
            NumberBox amountBox = new NumberBox(20, 1, 40, ROW_H - 2, String.valueOf(ref.amount), false);
            amountBox.field().setHoverTooltips("这一行的数量：物品 = 个数，流体 = mB");
            // 每次改动都写回数据本身（NumberBox 的文字就是真源，所以不会打架）。
            amountBox.setOnChanged(() -> {
                long v = amountBox.longValue(ref.amount, 1L, Integer.MAX_VALUE);
                if (v != ref.amount) {
                    ref.amount = v;
                    onAmountChanged.accept(ref);
                }
            });
            row.addWidget(amountBox);
        } else {
            // 电路不占数量，留个说明位，避免和普通行错位看起来像漏了内容。
            row.addWidget(new LabelWidget(20, 5, "§8[电路]"));
        }

        // 删除按钮
        ButtonWidget delBtn = new ButtonWidget(rowW - 18, 1, 16, ROW_H - 2,
                cd -> removeContent(ref));
        delBtn.setButtonTexture(RewTextures.button());
        delBtn.setHoverTooltips("§c删除这一行");
        row.addWidget(delBtn);
        row.addWidget(new LabelWidget(rowW - 15, 4, "§c×"));

        return row;
    }

    /**
     * 行的文字部分：名字 + 概率，**不带数量**。
     *
     * <p>数量现在由左边的独立输入框显示，文字里再写一遍「64x」会和输入框打架 ——
     * 作者改了框里的数字，这行字不跟着变，看着像没生效。
     */
    private static String summaryOf(ContentRef ref) {
        String name = ref.localizedName();
        if (ref.tag) name = "§b[标签] §r" + name;
        else {
            // NBT 标记：同一个物品 ID 配不同 NBT 是完全不同的东西（附魔书 / 药水 / 成书），
            // 不标出来作者会以为这只是一本普通书。
            String snbt = ref.nbtSnbt();
            if (snbt != null && !snbt.isEmpty()) name = "§d[NBT] §r" + name;
        }
        if (!ref.isCertain()) name = name + " §7[" + ref.chanceText() + "]";
        return name;
    }

    /**
     * 内容行的图标。
     *
     * <p>物品取物品贴图；流体走 LDLib 的流体绘制（和 GT 流体槽同一条路径），不画成桶。
     */
    private static final class ContentIcon extends WidgetGroup {

        private final ContentRef ref;
        private final boolean item;

        ContentIcon(int x, int y, ContentRef ref, boolean item) {
            super(x, y, 16, 16);
            this.ref = ref;
            this.item = item;
        }

        @Override
        public void drawInBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
            int x = getPosition().x;
            int y = getPosition().y;
            if (item) {
                ItemStack stack = ref.iconItem();
                if (!stack.isEmpty()) {
                    DrawerHelper.drawItemStack(graphics, stack, x, y, -1, null);
                }
            } else {
                FluidStack stack = RewIcons.fluidOf(ref.id);
                if (!stack.isEmpty()) {
                    graphics.pose().pushPose();
                    graphics.pose().translate(0, 0, 100);
                    DrawerHelper.drawFluidForGui(graphics,
                            com.lowdragmc.lowdraglib.side.fluid.FluidStack.create(
                                    stack.getFluid(), stack.getAmount()),
                            x, y, 16, 16);
                    graphics.pose().popPose();
                }
            }
        }
    }
}
