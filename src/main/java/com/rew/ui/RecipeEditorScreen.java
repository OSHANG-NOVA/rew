package com.rew.ui;

import com.lowdragmc.lowdraglib.gui.widget.ButtonWidget;
import com.lowdragmc.lowdraglib.gui.widget.LabelWidget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;

import com.rew.data.ConditionRef;
import com.rew.data.ContentRef;
import com.rew.data.DraftStore;
import com.rew.data.RecipeIndex;
import com.rew.data.RecipeSnapshot;
import com.rew.data.TypeInfo;
import com.rew.i18n.RewLang;
import com.rew.ui.widget.ConditionTableWidget;
import com.rew.ui.widget.ContentTableWidget;
import com.rew.ui.widget.NumberBox;
import com.rew.ui.widget.SeparatorWidget;

/**
 * 统一配方编辑器 —— 所有配方类型（单方块 / 多方块 / 蒸汽 / 发电机）共用同一套布局。
 *
 * <p>布局（按用户确认的形态，单方块不另做 GUI 复刻）：
 * <pre>
 * ┌──────────────────────────────────────────────────────────────┐
 * │ gtceu:macerator/iron_ingot  [改名框]     [保存][删除][禁用][返回]│
 * │ 耗时 [200] t   输入 [30] EU/t × [1] A   电路 [ ]               │
 * │ ┌───────────┐ ┌───────────┐                                   │
 * │ │ 输入表     │ │ 输出表     │   ← 左输入 / 右输出                │
 * │ │ 物品/流体  │ │ 物品/流体  │                                   │
 * │ └───────────┘ └───────────┘                                   │
 * │ ┌──────────────────────────────────────────────────────────┐ │
 * │ │ 条件表（下方）                                            │ │
 * │ └──────────────────────────────────────────────────────────┘ │
 * └──────────────────────────────────────────────────────────────┘
 * </pre>
 */
public class RecipeEditorScreen extends WidgetGroup {

    private static final int MARGIN = 6;
    private static final int HEADER_H = 18;
    private static final int TOPFIELD_H = 16;
    private static final int BTN_H = 14;
    private static final int BTN_W = 54;

    private final RecipeSnapshot draft;
    private final TypeInfo type;
    private final RecipeIndex index = RecipeIndex.get();

    private final ContentTableWidget inputTable;
    private final ContentTableWidget outputTable;
    private final ConditionTableWidget conditionTable;

    private NumberBox durationField;
    private NumberBox euField;
    private NumberBox ampField;
    /** 编程电路配置号；留空表示这条配方不用电路。 */
    private NumberBox circuitField;

    private LabelWidget statusLabel;
    private LabelWidget enableLabel;
    private LabelWidget deleteLabel;

    /** 删除按钮的两段式确认：第一次点变成「确认删除」，再点才真删。 */
    private boolean deleteArmed = false;

    public RecipeEditorScreen(RecipeSnapshot draft, TypeInfo type) {
        super(0, 0, 0, 0);
        this.draft = draft;
        this.type = type;
        setBackground(RewTextures.panel());

        // 自适应：全屏界面的根控件最终会被撑到屏幕大小（见 UiOpenHelper#openFullScreen），
        // 因此这里直接按当前 GUI 缩放下的真实尺寸布局。写死 480×270 的话，
        // 大窗口下只占左上角一角、表格被压得很短，小窗口下又会溢出屏幕。
        int w = UiOpenHelper.screenWidth();
        int h = UiOpenHelper.screenHeight();
        setSize(w, h);

        // ---- 顶栏 ----
        // ID 与类型写在左上；能不能改名由快照自己判断（只有「新建且还没进游戏」的能改）。
        addWidget(new LabelWidget(MARGIN, MARGIN, "§b" + draft.id));
        boolean canRenameHere = draft.userAdded && !index.isInGame(draft.id);
        addWidget(new LabelWidget(MARGIN, MARGIN + 10, "§8类型 " + RewLang.typeName(draft.typeId)
                + (type != null && type.multiblock ? " §5[多方块]" : " §7[单方块]")
                + (canRenameHere ? "" : " §8| 已进游戏，ID 固定")));

        // 右侧按钮从右往左排：返回、保存、删除、启用/禁用。
        int bx = w - MARGIN - BTN_W;
        addWidget(makeButton(bx, MARGIN, BTN_W, BTN_H, "§e返回", this::goBack,
                "回到配方列表（未保存的改动会丢）"));
        bx -= BTN_W + 4;
        addWidget(makeButton(bx, MARGIN, BTN_W, BTN_H, "§a保存", this::save,
                "写进 config/rew/drafts/；之后执行 /rew save 与 /reload 才进游戏"));
        bx -= BTN_W + 4;
        WidgetGroup delBtn = makeButton(bx, MARGIN, BTN_W + 8, BTN_H, "§c删除", this::deleteRecipe,
                "新建的配方：真的删掉；既有配方：改成「禁用」—— 游戏自带的配方删不掉");
        deleteLabel = delBtn.widgets.get(1) instanceof LabelWidget l ? l : null;
        addWidget(delBtn);
        bx -= BTN_W + 12;
        WidgetGroup toggleBtn = makeButton(bx, MARGIN, BTN_W + 8, BTN_H,
                draft.disabled ? "§a启用" : "§c禁用", this::toggleDisabled,
                "禁用 = 从游戏里移出加载，内容仍然留着，随时可以再启用");
        enableLabel = toggleBtn.widgets.get(1) instanceof LabelWidget l ? l : null;
        addWidget(toggleBtn);

        statusLabel = new LabelWidget(MARGIN, h - 18, "§7就绪");
        addWidget(statusLabel);

        // ---- 数值行 ----
        int y = MARGIN + HEADER_H + 6;
        addWidget(new LabelWidget(MARGIN, y + 3, "§7耗时"));
        durationField = newNumberBox(MARGIN + 34, y, 46, String.valueOf(draft.duration));
        durationField.setOnChanged(() -> draft.duration = (int) durationField.longValue(
                draft.duration, 0L, Integer.MAX_VALUE));
        durationField.field().setHoverTooltips("配方耗时（刻）；20 刻 = 1 秒");
        addWidget(durationField);
        addWidget(new LabelWidget(MARGIN + 82, y + 3, "§7刻"));

        addWidget(new LabelWidget(MARGIN + 110, y + 3, "§7输入"));
        euField = newNumberBox(MARGIN + 140, y, 60, String.valueOf(draft.inputEUt));
        euField.setOnChanged(() -> draft.inputEUt = euField.longValue(
                draft.inputEUt, 0L, Integer.MAX_VALUE));
        euField.field().setHoverTooltips("输入功率 EU/t；填 0 表示这条配方不耗电");
        addWidget(euField);
        addWidget(new LabelWidget(MARGIN + 202, y + 3, "§7EU/t ×"));

        ampField = newNumberBox(MARGIN + 240, y, 30, String.valueOf(draft.inputAmperage));
        ampField.setOnChanged(() -> draft.inputAmperage = ampField.longValue(
                draft.inputAmperage, 1L, Integer.MAX_VALUE));
        ampField.field().setHoverTooltips("电流（A）；最低 1");
        addWidget(ampField);
        addWidget(new LabelWidget(MARGIN + 272, y + 3, "§7A"));

        // 数值行与表格之间的横线。
        addWidget(SeparatorWidget.horizontal(MARGIN, y + TOPFIELD_H + 3, w - MARGIN * 2));

        // ---- 三张表 ----
        int tablesTop = y + TOPFIELD_H + 6;
        int halfW = (w - MARGIN * 3) / 2;
        // 输入/输出表占剩余高度的 2/3，条件表吃掉剩下的。两者都留下限：
        // 窗口极小时算出的 0 或负数会让 Size 抛异常，且表格至少要能看见一行。
        int tablesH = Math.max(60, (h - tablesTop - 40) * 2 / 3);

        inputTable = new ContentTableWidget(MARGIN, tablesTop, halfW, tablesH,
                "输入", true, draft.itemInputs, draft.fluidInputs);
        // 注意第二个参数是 fluid，与 isItem 相反 —— 传反了会让「+ 添加物品」也打开流体选择器。
        inputTable.setOnAddContent(isItem -> openPicker(true, !isItem, null));
        inputTable.setOnEditContent(ref -> openPicker(true, ref.capability.equals("fluid"), ref));
        inputTable.setOnAmountChanged(this::onAmountChanged);
        inputTable.rebuild();
        addWidget(inputTable);

        // ---- 编程电路 ----
        // GT 的 33 种电路变体共用同一个物品 ID，只有 NBT 里的配置号不同，放进物品表里
        // 会长得一模一样、也看不出是几号；所以单列一个 0~32 的数字项，留空表示不用电路。
        // 它写进的是输入表底层那条电路数据，与普通物品行并存互不干扰。
        addWidget(new LabelWidget(MARGIN + 300, y + 3, "§7电路"));
        Integer currentCircuit = inputTable.circuit();
        circuitField = newNumberBox(MARGIN + 330, y, 36,
                currentCircuit == null ? "" : String.valueOf(currentCircuit));
        circuitField.setOnChanged(() -> {
            String t = circuitField.text().trim();
            if (t.isEmpty()) {
                inputTable.setCircuit(null);
                return;
            }
            inputTable.setCircuit((int) Math.max(0L, Math.min(32L,
                    circuitField.longValue(0L, 0L, 32L))));
        });
        circuitField.field().setHoverTooltips("编程电路配置号 0~32；留空表示这条配方不使用电路");
        addWidget(circuitField);
        addWidget(new LabelWidget(MARGIN + 370, y + 3, "§8(0-32，留空=无)"));

        outputTable = new ContentTableWidget(MARGIN * 2 + halfW, tablesTop, halfW, tablesH,
                "输出", false, draft.itemOutputs, draft.fluidOutputs);
        outputTable.setOnAddContent(isItem -> openPicker(false, !isItem, null));
        outputTable.setOnEditContent(ref -> openPicker(false, ref.capability.equals("fluid"), ref));
        outputTable.setOnAmountChanged(this::onAmountChanged);
        outputTable.rebuild();
        addWidget(outputTable);

        // 输入表与输出表之间的竖线。
        addWidget(SeparatorWidget.vertical(MARGIN + halfW + MARGIN / 2, tablesTop, tablesH));

        int condTop = tablesTop + tablesH + 6;

        // 表格与条件表之间的横线。
        addWidget(SeparatorWidget.horizontal(MARGIN, condTop - 3, w - MARGIN * 2));
        int condH = h - condTop - 24;
        conditionTable = new ConditionTableWidget(MARGIN, condTop, w - MARGIN * 2, condH,
                draft.conditions);
        conditionTable.setOnAddCondition(this::openConditionPicker);
        conditionTable.setOnEditCondition(this::openConditionEditor);
        conditionTable.rebuild();
        addWidget(conditionTable);

        // ---- 改名 ----
        // 只有「新建且还没进游戏」的配方才给这个按钮。能改的时候它才存在，
        // 不能改的时候界面不会出现一个点不动的按钮，作者不会白试一次。
        if (canRenameHere) {
            addWidget(makeButton(MARGIN + 150, MARGIN + 8, 60, BTN_H, "§e改 ID",
                    this::openRename,
                    "给这条新建配方换个 ID（现在叫 " + shortId(draft.id) + "）"));
        }
    }

    // ------------------------------------------------------------------ 动作

    private void save() {
        // 把三张表的当前内容写回草稿
        draft.itemInputs.clear();
        draft.itemInputs.addAll(inputTable.items());
        draft.fluidInputs.clear();
        draft.fluidInputs.addAll(inputTable.fluids());
        draft.itemOutputs.clear();
        draft.itemOutputs.addAll(outputTable.items());
        draft.fluidOutputs.clear();
        draft.fluidOutputs.addAll(outputTable.fluids());
        draft.conditions.clear();
        draft.conditions.addAll(conditionTable.conditions());

        // 数值通过 NumberBox 的 onChanged 直接写进了 draft，这里不必再抄一遍；
        // 但作者可能改完数字没离开输入框 —— 那两个回调是逐键触发的，已经写回去了。
        DraftStore.save(draft);
        index.putDraft(draft.copy());
        setStatus("§a已保存到 config/rew/drafts/ —— 执行 /rew save 后 /reload 生效");
    }

    /**
     * 「启用 / 禁用」按钮。
     *
     * <p>语义：禁用 = 从游戏里移出加载，内容仍留着（{@code disabled.json}），随时可以再启用。
     * 这和早先的写法有一个关键区别：早先按钮文字读的是 {@code draft.disabled}，
     * 而 {@code RecipeSnapshot#copy()} 没把这一项拷过来，所以按钮永远显示「禁用」，
     * 作者在编辑界面里根本找不到「恢复启用」的入口。现在 copy 已补上，文字随状态变。
     */
    private void toggleDisabled() {
        boolean now = !index.isDisabled(draft.id);
        index.setDisabled(draft.id, now);
        draft.disabled = now;
        if (enableLabel != null) {
            enableLabel.setText(now ? "§a启用" : "§c禁用");
        }
        setStatus(now
                ? "§c已禁用（移出加载，未删除）—— /rew save 后 /reload 生效"
                : "§a已恢复加载 —— /rew save 后 /reload 生效");
    }

    /**
     * 「删除」按钮 —— 按配方的来历分两种处理。
     *
     * <p><b>新建且还没进游戏</b>（本工具造出来、GT 还没收进去）：真的删掉，草稿文件一起删。
     * <p><b>既有配方</b>：游戏自带的配方没法真的从 jar 里删掉，所以「删除」等于禁用 ——
     * 它不再加载，但内容留在配置里可以恢复。
     *
     * <p>两段式确认：第一次点只把按钮改成「确认删除」，再点才执行。不弹对话框，
     * 是因为这套界面没有现成的确认框，而误删一条配方要重填半天，代价太高。
     */
    private void deleteRecipe() {
        boolean draftOnly = draft.userAdded && !index.isInGame(draft.id);
        if (!deleteArmed) {
            deleteArmed = true;
            if (deleteLabel != null) {
                deleteLabel.setText(draftOnly ? "§c确认删除" : "§c确认禁用");
            }
            setStatus(draftOnly
                    ? "§e再点一次就真的删掉这条配方（连同草稿文件）"
                    : "§e再点一次就禁用它（既有配方删不掉，只能移出加载）");
            return;
        }

        if (draftOnly) {
            boolean had = index.dropDraft(draft.id);
            setStatus(had ? "§a已删除这条配方" : "§7这条配方没有草稿文件");
        } else {
            // 既有 / 已改配方：先丢弃草稿（已改的会退回原样），再禁用它。
            if (index.drafts().containsKey(draft.id)) {
                index.dropDraft(draft.id);
            }
            index.setDisabled(draft.id, true);
            setStatus("§c已禁用这条既有配方 —— /rew save 后 /reload 生效");
        }
        // 删完留下来没有意义：这条配方已经不在列表里了，退回主界面。
        goBack();
    }

    /** 打开改名界面；改成功后整屏重开一次，标题才会跟着换。 */
    private void openRename() {
        UiOpenHelper.openFullScreen(
                new RenameScreen(draft, newId -> {
                    // rename 是原地改 draft.id，所以这个 draft 对象此刻已经是新 ID 了。
                    setStatus("§a配方 ID 已改为 " + newId + " —— 执行 /rew save 后 /reload 生效");
                    UiOpenHelper.openFullScreen(
                            new RecipeEditorScreen(draft, index.type(draft.typeId)),
                            "编辑 " + draft.id);
                }, () -> UiOpenHelper.openFullScreen(this, "编辑 " + draft.id)),
                "改配方 ID");
    }

    private void goBack() {
        UiOpenHelper.openFullScreen(new RewEditorScreen(), "配方编辑器");
    }

    /** 行内数量改了：把最新内容同步进草稿，免得作者改完数量忘了点保存就丢了。 */
    private void onAmountChanged(ContentRef ref) {
        // 表里的 ContentRef 就是草稿里那几个列表的元素本身（构造时传的是同一个 List），
        // 所以改 ref 就等于改了 draft，这里只需要给作者一个反馈。
        setStatus("§7已改数量：" + ref.display());
    }

    private void openPicker(boolean inputSide, boolean fluid, ContentRef existing) {
        ContentTableWidget table = inputSide ? inputTable : outputTable;
        UiOpenHelper.openFullScreen(
                new IngredientPickerScreen(fluid, existing, picked -> {
                    if (existing != null) table.replaceContent(existing, picked);
                    else if (fluid) table.addFluid(picked);
                    else table.addItem(picked);
                    table.rebuild();
                    UiOpenHelper.openFullScreen(this, "编辑 " + draft.id);
                }, () -> UiOpenHelper.openFullScreen(this, "编辑 " + draft.id)),
                "选择" + (fluid ? "流体" : "物品"));
    }

    private void openConditionPicker() {
        UiOpenHelper.openFullScreen(
                new ConditionPickerScreen(picked -> {
                    conditionTable.addCondition(picked);
                    UiOpenHelper.openFullScreen(this, "编辑 " + draft.id);
                }, () -> UiOpenHelper.openFullScreen(this, "编辑 " + draft.id)),
                "选择条件类型");
    }

    private void openConditionEditor(ConditionRef ref) {
        UiOpenHelper.openFullScreen(
                new ConditionEditorScreen(ref, edited -> {
                    conditionTable.replaceCondition(ref, edited);
                    backToEditor();
                }, this::backToEditor),
                "编辑条件");
    }

    private void backToEditor() {
        UiOpenHelper.openFullScreen(this, "编辑 " + draft.id);
    }

    private void setStatus(String text) {
        if (statusLabel != null) statusLabel.setText(text);
    }

    // ------------------------------------------------------------------ 小工具

    private NumberBox newNumberBox(int x, int y, int w, String initial) {
        return new NumberBox(x, y, w, TOPFIELD_H, initial, false);
    }

    /** ID 的末段，只用于按钮提示里那行小字，长了会撑破提示框。 */
    private static String shortId(String id) {
        if (id == null) return "";
        int slash = id.lastIndexOf('/');
        return slash >= 0 ? id.substring(slash + 1) : id;
    }

    private WidgetGroup makeButton(int x, int y, int w, int h, String label,
                                   Runnable onClick, String tooltip) {
        WidgetGroup g = new WidgetGroup(x, y, w, h);
        ButtonWidget btn = new ButtonWidget(0, 0, w, h, cd -> onClick.run());
        btn.setButtonTexture(RewTextures.button());
        if (tooltip != null) btn.setHoverTooltips(tooltip);
        g.addWidget(btn);
        g.addWidget(new LabelWidget(4, 3, label));
        return g;
    }
}
