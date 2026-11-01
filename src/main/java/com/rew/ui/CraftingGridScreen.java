package com.rew.ui;

import com.lowdragmc.lowdraglib.gui.widget.ButtonWidget;
import com.lowdragmc.lowdraglib.gui.widget.LabelWidget;
import com.lowdragmc.lowdraglib.gui.widget.PhantomSlotWidget;
import com.lowdragmc.lowdraglib.gui.widget.TextFieldWidget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;
import com.lowdragmc.lowdraglib.side.item.IItemTransfer;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import com.rew.data.vanilla.VanillaRecipeInjector;
import com.rew.data.vanilla.VanillaRecipeSnapshot;
import com.rew.data.vanilla.VanillaRecipeStore;
import com.rew.data.vanilla.VanillaRecipeWriter;
import com.rew.ui.widget.SeparatorWidget;

import java.util.ArrayList;
import java.util.List;

/**
 * 原版配方编辑界面 —— {@code /rew rec} 打开的那个九宫格。
 *
 * <h2>为什么是九宫格而不是列表</h2>
 * 原版合成的语义就是「位置有意义」：同一批材料摆成不同形状就是不同配方。用列表
 * 编辑等于逼作者在脑子里维护坐标系，错一格就静默产出一个错误配方。九宫格把这件事
 * 变回「看得见就改得对」。
 *
 * <h2>一套格子服务全部类型</h2>
 * 见 {@link VanillaRecipeSnapshot} 的类注释：shaped 取左上 w×h、shapeless 收集全部非空、
 * 单输入类型只用第 1 格、锻造用前 3 格。切换类型时格子内容**不丢**，只是「用不到」，
 * 所以误点了类型按钮不会毁掉已经摆好的材料。
 *
 * <h2>格子里的东西怎么存</h2>
 * 每格是一个字符串（{@code #tag} / {@code id} / {@code id[nbt]}）。这里用
 * {@link PhantomSlotWidget} 让玩家能从背包或 JEI 直接拖进来，但**只在内容真的变了**
 * 的时候才用 {@link ItemStack} 反写字符串 —— 否则「{@code #minecraft:planks} 这种标签格
 * 一碰就被固化成 {@code oak_planks}」，标签的意图就丢了。
 */
public class CraftingGridScreen extends WidgetGroup {

    private static final int MARGIN = 6;
    private static final int HEADER_H = 16;
    private static final int SLOT = 18;
    private static final int FIELD_H = 14;

    /** 九宫格 + 产物格 = 10 个槽位，产物是索引 9。 */
    private static final int RESULT_INDEX = 9;

    private final VanillaRecipeSnapshot snap;
    private final boolean readOnlyExisting;

    /** 进入界面时的 id，用于「改了 id 就把旧条目摘掉」。 */
    private String originalId;

    private final PhantomSlotWidget[] slots = new PhantomSlotWidget[10];
    /** 每格「上一次渲染时的原始字符串」，用来判断内容有没有被玩家改动过。 */
    private final String[] renderedKey = new String[10];
    private final ItemStack[] renderedStack = new ItemStack[10];

    private final GridTransfer transfer = new GridTransfer();

    /** 九宫格背景板；类型变化时按「实际用到的格子数」重新定尺寸。 */
    private WidgetGroup plate;
    private LabelWidget slotHintLabel;
    /** 网格左上角原点，槽位重排时以它为基准。 */
    private int gridOriginX;
    private int gridOriginY;
    /** 「边长」模式：一个框同时控制宽高。打开非正方形既有配方时自动退回宽/高两框。 */
    private boolean squareMode = true;
    /** 上次在合成类型下用过的边长；切到熔炉/锻造台再切回来时恢复它。 */
    private int lastSquareSize = 3;

    private LabelWidget statusLabel;
    private LabelWidget typeLabel;
    private TextFieldWidget idField;
    private TextFieldWidget groupField;
    private TextFieldWidget widthField;
    private TextFieldWidget heightField;
    private TextFieldWidget experienceField;
    private TextFieldWidget cookingTimeField;
    private LabelWidget widthCaption;
    private LabelWidget heightCaption;

    public CraftingGridScreen(VanillaRecipeSnapshot snap) {
        super(0, 0, 0, 0);
        this.snap = snap == null ? VanillaRecipeSnapshot.ofType("rew:new_recipe",
                VanillaRecipeSnapshot.T_SHAPED) : snap;
        this.snap.normalize();
        this.readOnlyExisting = !this.snap.userAdded;
        this.originalId = this.snap.id;

        setBackground(RewTextures.panel());
        int w = UiOpenHelper.screenWidth();
        int h = UiOpenHelper.screenHeight();
        setSize(w, h);

        addWidget(new LabelWidget(MARGIN, MARGIN, "§b原版配方编辑"));
        typeLabel = new LabelWidget(MARGIN, MARGIN + 10, "");
        addWidget(typeLabel);

        addWidget(makeButton(w - MARGIN - 58, MARGIN, 58, 14, "§a保存", this::save));
        addWidget(makeButton(w - MARGIN - 58 - 62, MARGIN, 58, 14, "§e返回", this::goBack));
        addWidget(makeButton(w - MARGIN - 58 - 62 - 62, MARGIN, 58, 14,
                "§d立即热注入", this::applyNow));

        statusLabel = new LabelWidget(MARGIN, h - 18, "§7就绪");
        addWidget(statusLabel);

        // ---- 类型选择（左侧竖排）----
        int typeX = MARGIN;
        int typeY = MARGIN + HEADER_H + 6;
        addWidget(new LabelWidget(typeX, typeY, "§7类型"));
        typeY += 11;
        for (String type : VanillaRecipeSnapshot.ALL_TYPES) {
            final String t = type;
            // 每个类型一个按钮；当前类型用前缀高亮（Supplier 让文字随选择自变，不必重建控件）。
            addWidget(makeButton(typeX, typeY, 150, 13,
                    () -> (t.equals(snap.type) ? "§a▶ §f" : "§7  ") + typeName(t),
                    () -> switchType(t)));
            typeY += 14;
        }

        // ---- ID / 组 / 分类 ----
        int fx = typeX + 158;
        int fy = MARGIN + HEADER_H + 6;
        addWidget(new LabelWidget(fx, fy + 3, "§7ID"));
        idField = new TextFieldWidget(fx + 26, fy, w - fx - 26 - MARGIN - 60, FIELD_H,
                () -> snap.id,
                value -> {
                    // 只接受 namespace:path 形态；非法输入不写回，避免存出一条打不开的配方。
                    if (value != null && ResourceLocation.tryParse(value.trim()) != null) {
                        snap.id = value.trim();
                    }
                });
        idField.setClientSideWidget();
        addWidget(idField);
        fy += 16;

        addWidget(new LabelWidget(fx, fy + 3, "§7组"));
        groupField = new TextFieldWidget(fx + 26, fy, 120, FIELD_H,
                () -> snap.group, value -> snap.group = value == null ? "" : value.trim());
        groupField.setClientSideWidget();
        groupField.setHoverTooltips("配方书分组（可留空）；同名组的配方在配方书里排在一起");
        addWidget(groupField);

        // ---- 九宫格 ----
        int gridX = fx + 40;
        int gridY = fy + 34;
        // 背景板：让用到的槽位看得出是一个整体。尺寸由 refreshTypeUi() 按类型重算。
        plate = new WidgetGroup(gridX - 4, gridY - 4, 3 * SLOT + 8, 3 * SLOT + 8);
        plate.setBackground(RewTextures.subPanel());
        addWidget(plate);

        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                int index = row * 3 + col;
                PhantomSlotWidget slot = new PhantomSlotWidget(transfer, index,
                        gridX + col * SLOT, gridY + row * SLOT);
                slot.setMaxStackSize(64);
                slot.setClearSlotOnRightClick(true);
                slot.setCanTakeItems(true);
                slot.setCanPutItems(true);
                slot.setChangeListener(this::onSlotChanged);
                // 右键清空 = 挖掉这一格；提示里写清楚，不然玩家以为是复制。
                slot.setHoverTooltips("左键放入 / 拖入材料，右键清空这一格");
                slots[index] = slot;
                addWidget(slot);
            }
        }
        // 网格左上角坐标留给 refreshTypeUi() 重排用。
        this.gridOriginX = gridX;
        this.gridOriginY = gridY;

        // 槽位语义提示（高炉只有一个输入、锻造台三格各是什么……）
        slotHintLabel = new LabelWidget(gridX, gridY + 3 * SLOT + 3, "§8");
        addWidget(slotHintLabel);

        // 产物格在九宫格右侧，用一个箭头标明方向。
        int resultX = gridX + 3 * SLOT + 28;
        addWidget(new LabelWidget(gridX + 3 * SLOT + 8, gridY + 22, "§7→"));
        addWidget(new LabelWidget(resultX, gridY - 12, "§7产物"));
        PhantomSlotWidget resultSlot = new PhantomSlotWidget(transfer, RESULT_INDEX, resultX, gridY);
        resultSlot.setMaxStackSize(64);
        resultSlot.setClearSlotOnRightClick(true);
        resultSlot.setCanTakeItems(true);
        resultSlot.setCanPutItems(true);
        resultSlot.setChangeListener(this::onSlotChanged);
        resultSlot.setHoverTooltips("左键放入 / 拖入产物，右键清空；数量由格子里的堆叠数决定");
        slots[RESULT_INDEX] = resultSlot;
        addWidget(resultSlot);

        // ---- 数值区（按类型显示/隐藏内容，但控件常驻以免布局跳动）----
        int paramY = gridY + 3 * SLOT + 18;
        addWidget(SeparatorWidget.horizontal(fx, paramY - 6, w - fx - MARGIN));

        // 边长：新建有序配方时只出 N×N，一个框搞定；宽/高只在「打开非正方形的既有配方」时露出来。
        widthCaption = new LabelWidget(fx, paramY + 3, "§7边长");
        addWidget(widthCaption);
        widthField = new TextFieldWidget(fx + 30, paramY, 28, FIELD_H,
                () -> String.valueOf(snap.width),
                value -> {
                    Integer v = parseInt(value);
                    if (v == null) return;
                    int n = Math.max(1, Math.min(3, v));
                    if (squareMode) {
                        // 边长模式：改一个数就是 N×N。
                        snap.width = n;
                        snap.height = n;
                    } else {
                        // 非正方形：这个框就是「宽」，只动宽。
                        snap.width = n;
                    }
                    refreshTypeUi();
                });
        widthField.setClientSideWidget();
        widthField.setNumbersOnly(1, 3);
        widthField.setHoverTooltips("有序合成的边长（1~3）；打开非正方形配方时这里变成「宽」");
        addWidget(widthField);

        // 非正方形才需要第二个框：把高单独调。
        heightCaption = new LabelWidget(fx + 62, paramY + 3, "§7高");
        addWidget(heightCaption);
        heightField = new TextFieldWidget(fx + 76, paramY, 28, FIELD_H,
                () -> String.valueOf(snap.height),
                value -> {
                    Integer v = parseInt(value);
                    if (v != null) {
                        snap.height = Math.max(1, Math.min(3, v));
                        refreshTypeUi();
                    }
                });
        heightField.setClientSideWidget();
        heightField.setNumbersOnly(1, 3);
        heightField.setHoverTooltips("非正方形配方的高（1~3）");
        addWidget(heightField);

        heightCaption.setVisible(false);
        heightField.setVisible(false);

        addWidget(new LabelWidget(fx + 136, paramY + 3, "§7经验"));
        experienceField = new TextFieldWidget(fx + 168, paramY, 44, FIELD_H,
                () -> String.valueOf(snap.experience),
                value -> {
                    try {
                        if (value != null && !value.isBlank()) {
                            snap.experience = Math.max(0f, Float.parseFloat(value.trim()));
                        }
                    } catch (NumberFormatException ignored) {
                        // 输入中间态（如 "0."）不写回，等玩家敲完。
                    }
                });
        experienceField.setClientSideWidget();
        experienceField.setHoverTooltips("熔炉/高炉/烟熏：每次产出的经验值");
        addWidget(experienceField);

        addWidget(new LabelWidget(fx + 218, paramY + 3, "§7耗时"));
        cookingTimeField = new TextFieldWidget(fx + 250, paramY, 48, FIELD_H,
                () -> String.valueOf(snap.cookingTime),
                value -> {
                    Integer v = parseInt(value);
                    if (v != null) snap.cookingTime = Math.max(1, v);
                });
        cookingTimeField.setClientSideWidget();
        cookingTimeField.setNumbersOnly(1, Integer.MAX_VALUE);
        cookingTimeField.setHoverTooltips("熔炉/高炉/烟熏：烹饪耗时（tick）");
        addWidget(cookingTimeField);
        addWidget(new LabelWidget(fx + 302, paramY + 3, "§8刻"));

        refreshTypeUi();
        loadFromSnapshot();
    }

    // ------------------------------------------------------------------ 数据同步

    /** 快照 → 槽位。标签格也尽量显示成一个代表物品，但原始字符串被记住。 */
    private void loadFromSnapshot() {
        for (int i = 0; i < 9; i++) {
            setSlotFromCell(i, snap.grid[i]);
        }
        ItemStack result = ItemStack.EMPTY;
        if (snap.resultId != null && !snap.resultId.isEmpty()) {
            ResourceLocation rl = ResourceLocation.tryParse(snap.resultId);
            if (rl != null) {
                var item = BuiltInRegistries.ITEM.get(rl);
                result = new ItemStack(item, Math.max(1, snap.resultCount));
                if (snap.resultNbt != null && !snap.resultNbt.isBlank()) {
                    try {
                        result.setTag(net.minecraft.nbt.TagParser.parseTag(snap.resultNbt));
                    } catch (Exception ignored) {
                        // NBT 坏了不该让界面打不开：保留无 NBT 的展示，保存时会重写。
                    }
                }
            }
        }
        transfer.setStackInSlotInternal(RESULT_INDEX, result);
        renderedKey[RESULT_INDEX] = snap.resultId == null || snap.resultId.isEmpty()
                ? null : snap.resultId;
        renderedStack[RESULT_INDEX] = result.copy();
    }

    private void setSlotFromCell(int index, String cell) {
        ItemStack stack = ItemStack.EMPTY;
        if (cell != null && !cell.isEmpty()) {
            try {
                // 复用 Writer 的解析器：标签格的「代表物品」与 GT 那侧保持一致。
                ItemStack[] items = VanillaRecipeWriter.parseIngredient(cell).getItems();
                if (items.length > 0) stack = items[0].copy();
            } catch (Exception ignored) {
                // 标签没有成员物品（例如整合包删了模组）时留空，不阻断编辑。
            }
        }
        transfer.setStackInSlotInternal(index, stack);
        renderedKey[index] = cell;
        renderedStack[index] = stack.copy();
    }

    private void onSlotChanged() {
        // 槽位内容变化时只刷新状态栏，真正的写回在各处 save() 里统一做。
        setStatus("§7已修改，点「保存」写入内存");
    }

    /**
     * 槽位 → 快照。
     *
     * <p>核心细节：只有当槽位里的 {@link ItemStack} 与「渲染时的那一份」不同时才重写字符串。
     * 否则一个 {@code #minecraft:planks} 的格子会在每次保存时被固化成具体的
     * {@code oak_planks} —— 玩家只是点了一下保存，配方就从「任意木板」变成了「橡木木板」。
     */
    private void applyToSnapshot() {
        for (int i = 0; i < 9; i++) {
            ItemStack now = transfer.getStackInSlotInternal(i);
            if (sameStack(now, renderedStack[i])) {
                snap.grid[i] = renderedKey[i]; // 没动过 → 原样保留（含 #tag 写法）
            } else {
                snap.grid[i] = cellOf(now);
            }
        }
        ItemStack result = transfer.getStackInSlotInternal(RESULT_INDEX);
        if (sameStack(result, renderedStack[RESULT_INDEX])) {
            // 产物没动过，但数量可能被其它字段改过，保持原值即可。
        } else if (result.isEmpty()) {
            snap.resultId = "";
            snap.resultCount = 1;
            snap.resultNbt = null;
        } else {
            snap.resultId = BuiltInRegistries.ITEM.getKey(result.getItem()).toString();
            snap.resultCount = Math.max(1, result.getCount());
            snap.resultNbt = result.getTag() != null ? result.getTag().toString() : null;
        }
        snap.normalize();
    }

    private static boolean sameStack(ItemStack a, ItemStack b) {
        if (a == null) a = ItemStack.EMPTY;
        if (b == null) b = ItemStack.EMPTY;
        if (a.isEmpty() && b.isEmpty()) return true;
        if (a.isEmpty() != b.isEmpty()) return false;
        return ItemStack.isSameItemSameTags(a, b) && a.getCount() == b.getCount();
    }

    private static String cellOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        if (stack.getTag() != null) return id + "[" + stack.getTag().toString() + "]";
        return id;
    }

    // ------------------------------------------------------------------ 动作

    private void switchType(String type) {
        applyToSnapshot();
        boolean wasShaped = VanillaRecipeSnapshot.isShapedLike(snap.type);
        boolean willShaped = VanillaRecipeSnapshot.isShapedLike(type);
        snap.type = type;
        // 切换类型不清理格子：材料留着，切回来还在。只重算宽高默认值。
        if (willShaped) {
            if (wasShaped) {
                snap.width = Math.max(1, Math.min(3, snap.width));
                snap.height = Math.max(1, Math.min(3, snap.height));
            } else {
                // 从熔炉/锻造台这类单输入类型切回来：把边长恢复到上次用过的值，
                // 否则会得到一个 1×1 的合成格（既有行为里 width/height 被压成了 1）。
                snap.width = lastSquareSize;
                snap.height = lastSquareSize;
            }
        } else {
            if (wasShaped) {
                // 离开合成时把边长记下来，切回来时接着用。
                lastSquareSize = Math.max(1, Math.min(3, snap.width));
            }
            snap.width = 1;
            snap.height = 1;
        }
        refreshTypeUi();
        loadFromSnapshot();
        setStatus("§7类型已切到 " + typeName(type));
    }

    /**
     * 按当前类型重排网格与参数区。
     *
     * <p>这是 0.3.6 修的 bug 的核心：0.3.5 里切换类型只改了两个输入框的可见性，
     * 网格永远是 3×3 全亮，于是「高炉」看着有九个输入格 —— 玩家只能靠猜哪个是真的。
     * 现在每种类型用它真正的格子数重排：熔炉/切石机 1 格、锻造台 3 格（模板/基底/添加物）、
     * 合成按 N×N 或全部 9 格，背景板与高亮同步收缩。
     */
    private void refreshTypeUi() {
        typeLabel.setText("§8类型 " + typeName(snap.type)
                + (readOnlyExisting ? " §7（既有配方，保存后覆盖）" : " §a（新建）"));
        boolean shaped = VanillaRecipeSnapshot.isShapedLike(snap.type);
        boolean cooking = VanillaRecipeSnapshot.isCooking(snap.type);
        boolean smithing = VanillaRecipeSnapshot.isSmithing(snap.type);
        boolean single = VanillaRecipeSnapshot.isSingleInput(snap.type);

        // 非正方形既有配方：退回到「宽 × 高」两框，否则会静默把它改成正方形。
        boolean nonSquare = shaped && snap.width != snap.height;
        squareMode = !nonSquare;

        // ---- 槽位可见性与位置 ----
        // 单输入=1 格、锻造=3 格、合成=左上 w×h 子矩阵、无序=全部 9 格。
        // 注意不能按「前 N 个」裁剪：宽 1 高 3 的那种配方，用到的格子是 (0,0)(1,0)(2,0)，
        // 下标 0/3/6 —— 按个数截会把第 0/1/2 格点亮，画出一个横着的 3×1。
        if (single || smithing) {
            for (int i = 0; i < 9; i++) {
                slots[i].setVisible(i < (single ? 1 : 3));
            }
        } else if (shaped) {
            int w = Math.max(1, Math.min(3, snap.width));
            int h = Math.max(1, Math.min(3, snap.height));
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 3; c++) {
                    slots[r * 3 + c].setVisible(r < h && c < w);
                }
            }
        } else {
            for (int i = 0; i < 9; i++) {
                slots[i].setVisible(true);
            }
        }

        // 单输入 / 锻造：一字排开，别让玩家在一个 3×3 里找那一格。
        if (single) {
            slots[0].setSelfPosition(gridOriginX, gridOriginY);
        } else if (smithing) {
            // 模板 / 基底 / 添加物按锻造台的语义从左到右排。
            for (int i = 0; i < 3; i++) {
                slots[i].setSelfPosition(gridOriginX + i * SLOT, gridOriginY);
            }
        } else {
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 3; c++) {
                    slots[r * 3 + c].setSelfPosition(gridOriginX + c * SLOT, gridOriginY + r * SLOT);
                }
            }
        }

        // ---- 背景板 ----
        int plateW;
        int plateH;
        if (single) {
            plateW = SLOT;
            plateH = SLOT;
        } else if (smithing) {
            plateW = 3 * SLOT;
            plateH = SLOT;
        } else if (shaped) {
            plateW = Math.max(1, Math.min(3, snap.width)) * SLOT;
            plateH = Math.max(1, Math.min(3, snap.height)) * SLOT;
        } else {
            plateW = 3 * SLOT;
            plateH = 3 * SLOT;
        }
        plate.setSize(plateW + 8, plateH + 8);

        // ---- 槽位语义提示 ----
        slotHintLabel.setText(slotHint(smithing, single, shaped));

        // ---- 参数区可见性 ----
        widthCaption.setText(squareMode ? "§7边长" : "§7宽");
        widthCaption.setVisible(shaped);
        widthField.setVisible(shaped);
        heightCaption.setVisible(shaped && !squareMode);
        heightField.setVisible(shaped && !squareMode);
        experienceField.setVisible(cooking);
        cookingTimeField.setVisible(cooking);
    }

    /** 网格下方那行灰字，说明当前类型每格代表什么。 */
    private String slotHint(boolean smithing, boolean single, boolean shaped) {
        if (single) {
            return "§8材料（只有一格）";
        }
        if (smithing) {
            return "§8模板 ← 基底 ← 添加物";
        }
        if (shaped) {
            int w = Math.max(1, Math.min(3, snap.width));
            int h = Math.max(1, Math.min(3, snap.height));
            return "§8只取左上 " + w + "×" + h + " 格";
        }
        return "§8全部非空格都是材料，位置无关";
    }

    private void save() {
        applyToSnapshot();
        if (snap.resultId == null || snap.resultId.isEmpty()) {
            setStatus("§c还没有设置产物");
            return;
        }
        if (!snap.isComplete()) {
            setStatus("§c还没有放材料");
            return;
        }
        // 真正转换一次：能构造出 Recipe 才算合法，比只检查字段可靠。
        try {
            VanillaRecipeWriter.toRecipe(snap);
        } catch (VanillaRecipeWriter.BadRecipeException e) {
            setStatus("§c" + e.getMessage());
            return;
        }
        // 既有配方被改过 → 标记成「覆盖」，固化时才写文件（否则只是浏览就被写一遍）。
        if (!snap.userAdded) {
            snap.modified = true;
        }
        // ID 被改过时要把旧 id 摘掉，否则内存里会同时留着新旧两条。
        if (originalId != null && !originalId.equals(snap.id)) {
            VanillaRecipeInjector.remove(originalId);
            originalId = snap.id;
        }
        VanillaRecipeInjector.put(snap.copy());
        setStatus("§a已存入内存（" + VanillaRecipeInjector.recipes().size()
                + " 条）—— /rew rr 热注入，/rew ss 固化到硬盘");
    }

    private void applyNow() {
        save();
        var mc = net.minecraft.client.Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        if (server == null) {
            setStatus("§c当前不是单人世界，无法热注入");
            return;
        }
        final int before = VanillaRecipeInjector.recipes().size();
        server.execute(() -> {
            int injected = VanillaRecipeInjector.applyToServer(server);
            int after = VanillaRecipeInjector.recipes().size();
            mc.execute(() -> setStatus(injected < 0
                    ? "§c热注入失败，详见日志"
                    : "§a热注入完成：内存 " + before + "→" + after + " 条，实际写入 " + injected + " 条"));
        });
        setStatus("§7正在热注入…");
    }

    private void goBack() {
        UiOpenHelper.openFullScreen(new VanillaRecipeListScreen(), "原版配方");
    }

    private void setStatus(String text) {
        statusLabel.setText(text);
    }

    // ------------------------------------------------------------------ 小工具

    private WidgetGroup makeButton(int x, int y, int w, int h, Runnable onClick) {
        return makeButton(x, y, w, h, "", onClick);
    }

    /**
     * @param label 静态文字；要随状态变化的按钮请用
     *              {@link #makeButton(int, int, int, int, java.util.function.Supplier, Runnable)}
     */
    private WidgetGroup makeButton(int x, int y, int w, int h, String label, Runnable onClick) {
        return makeButton(x, y, w, h, () -> label, onClick);
    }

    /** 带文字 Supplier 的按钮：文字每帧从 Supplier 取，切换类型后自动高亮。 */
    private WidgetGroup makeButton(int x, int y, int w, int h,
                                   java.util.function.Supplier<String> label, Runnable onClick) {
        WidgetGroup g = new WidgetGroup(x, y, w, h);
        ButtonWidget btn = new ButtonWidget(0, 0, w, h, cd -> onClick.run());
        btn.setButtonTexture(RewTextures.button());
        g.addWidget(btn);
        g.addWidget(new LabelWidget(4, Math.max(1, (h - 8) / 2), label));
        return g;
    }

    /** 类型显示名：走语言文件，缺失时退回硬编码中文（避免 lang 未加载时露出 key）。 */
    static String typeName(String type) {
        String key = "rew.type." + type.substring(type.indexOf(':') + 1);
        if (net.minecraft.client.resources.language.I18n.exists(key)) {
            return net.minecraft.client.resources.language.I18n.get(key);
        }
        return switch (type) {
            case VanillaRecipeSnapshot.T_SHAPED -> "有序合成 2×2/3×3";
            case VanillaRecipeSnapshot.T_SHAPELESS -> "无序合成";
            case VanillaRecipeSnapshot.T_SMELTING -> "熔炉";
            case VanillaRecipeSnapshot.T_BLASTING -> "高炉";
            case VanillaRecipeSnapshot.T_SMOKING -> "烟熏炉";
            case VanillaRecipeSnapshot.T_STONECUTTING -> "切石机";
            case VanillaRecipeSnapshot.T_SMITHING -> "锻造台（模板/基底/添加）";
            default -> type;
        };
    }

    private static Integer parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 槽位容器

    /**
     * 10 格的内存容器。
     *
     * <p>刻意不实现成 {@code Container}：{@link PhantomSlotWidget} 只要求 {@link IItemTransfer}，
     * 而 {@code Container} 会带来「菜单同步 / 槽位 id 冲突」一堆与虚拟槽无关的负担。
     * 这里的槽位不出现在玩家的容器菜单里，纯粹是界面上的拖放目标。
     */
    private static final class GridTransfer implements IItemTransfer {

        private final ItemStack[] stacks = new ItemStack[10];

        GridTransfer() {
            for (int i = 0; i < stacks.length; i++) stacks[i] = ItemStack.EMPTY;
        }

        void setStackInSlotInternal(int slot, ItemStack stack) {
            stacks[slot] = stack == null ? ItemStack.EMPTY : stack;
        }

        ItemStack getStackInSlotInternal(int slot) {
            return stacks[slot] == null ? ItemStack.EMPTY : stacks[slot];
        }

        @Override
        public int getSlots() {
            return stacks.length;
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            return getStackInSlotInternal(slot);
        }

        @Override
        public void setStackInSlot(int slot, ItemStack stack) {
            setStackInSlotInternal(slot, stack);
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate, boolean notify) {
            if (slot < 0 || slot >= stacks.length || stack.isEmpty()) return stack;
            ItemStack current = getStackInSlotInternal(slot);
            if (!current.isEmpty() && !ItemStack.isSameItemSameTags(current, stack)) {
                return stack; // 虚拟槽一次只放一种东西，不做多槽堆叠
            }
            int limit = getSlotLimit(slot);
            int room = limit - current.getCount();
            if (room <= 0) return stack;
            int moved = Math.min(room, stack.getCount());
            if (!simulate) {
                ItemStack next = stack.copy();
                next.setCount(current.isEmpty() ? moved : current.getCount() + moved);
                setStackInSlotInternal(slot, next);
                onContentsChanged();
            }
            ItemStack rest = stack.copy();
            rest.setCount(stack.getCount() - moved);
            return rest;
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate, boolean notify) {
            if (notify && !simulate) onContentsChanged();
            return ItemStack.EMPTY; // 虚拟槽不从界面「取出」东西，减少误操作
        }

        @Override
        public int getSlotLimit(int slot) {
            return 64;
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return !stack.isEmpty();
        }

        @Override
        public Object createSnapshot() {
            List<ItemStack> copy = new ArrayList<>(stacks.length);
            for (ItemStack s : stacks) copy.add(s.copy());
            return copy;
        }

        @SuppressWarnings("unchecked")
        @Override
        public void restoreFromSnapshot(Object snapshot) {
            if (snapshot instanceof List<?> list) {
                for (int i = 0; i < stacks.length && i < list.size(); i++) {
                    Object o = list.get(i);
                    stacks[i] = o instanceof ItemStack s ? s : ItemStack.EMPTY;
                }
            }
        }
    }
}
