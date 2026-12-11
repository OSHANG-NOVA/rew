package com.rew.ui;

import com.lowdragmc.lowdraglib.gui.widget.ButtonWidget;
import com.lowdragmc.lowdraglib.gui.widget.LabelWidget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;

import com.rew.data.RecipeIndex;
import com.rew.data.RecipeSnapshot;
import com.rew.ui.widget.SeparatorWidget;
import com.rew.ui.widget.TextBox;

import java.util.function.Consumer;

/**
 * 改配方 ID 的小界面。
 *
 * <p>为什么单独一屏而不是在主编辑界面里塞一个输入框：主界面顶栏已经被
 * 「ID / 类型 / 四个按钮 / 数值行 / 电路」占满，窄窗口下再加一个框就会互相压住。
 * 改名是个低频动作，单独一屏既腾出了空间，也能把格式要求写清楚。
 *
 * <p>它的作用对象只有「新建、且还没进游戏」的配方 —— 这个前提由调用方用
 * {@link RecipeIndex#isInGame(String)} 判断过，这里不再重复挡。
 */
public class RenameScreen extends WidgetGroup {

    private static final int MARGIN = 6;
    private static final int ROW_H = 16;

    private final RecipeSnapshot draft;
    private final Consumer<String> onRenamed;
    private final Runnable onCancel;

    private final TextBox field;
    private final LabelWidget status;

    public RenameScreen(RecipeSnapshot draft, Consumer<String> onRenamed, Runnable onCancel) {
        super(0, 0, 0, 0);
        this.draft = draft;
        this.onRenamed = onRenamed;
        this.onCancel = onCancel;
        setBackground(RewTextures.panel());

        int w = UiOpenHelper.screenWidth();
        int h = UiOpenHelper.screenHeight();
        setSize(w, h);

        addWidget(new LabelWidget(MARGIN, MARGIN, "§b改配方 ID"));
        addWidget(new LabelWidget(MARGIN, MARGIN + 12,
                "§8当前：§7" + draft.id));

        int formW = Math.min(420, Math.max(240, w - MARGIN * 2));
        int y = MARGIN + 34;

        addWidget(new LabelWidget(MARGIN, y + 4, "§7新 ID"));
        field = new TextBox(MARGIN + 48, y, formW - 48, ROW_H, draft.id);
        field.field().setHoverTooltips("形如 rew:macerator_1\n§8小写字母、数字、_ - . 与一个冒号");
        addWidget(field);

        y += ROW_H + 8;
        addWidget(SeparatorWidget.horizontal(MARGIN, y, formW));

        y += 6;
        addWidget(new LabelWidget(MARGIN, y,
                "§8只有「新建且尚未进入游戏」的配方可以改名。"));
        addWidget(new LabelWidget(MARGIN, y + 11,
                "§8一旦执行 /rew save 并 /reload，它就成了游戏里的正式配方，ID 从此固定。"));

        y += 30;
        addWidget(makeButton(MARGIN, y, 60, ROW_H, "§a确认", this::apply, null));
        addWidget(makeButton(MARGIN + 64, y, 60, ROW_H, "§7取消", onCancel::run, null));

        status = new LabelWidget(MARGIN, y + ROW_H + 8, "");
        addWidget(status);
    }

    private void apply() {
        String wanted = field.text().trim();
        String problem = RecipeIndex.get().rename(draft.id, wanted);
        if (problem != null) {
            if (status != null) status.setText("§c" + problem);
            return;
        }
        onRenamed.accept(wanted);
    }

    /**
     * Enter = 确认。
     *
     * <p>与选择器同一个理由：LDLib 的输入框只要拿到焦点就吞掉所有按键，
     * 先交给父类的话，作者输完 ID 按回车不会有任何反应。所以 Enter 要先判。
     */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // GLFW_KEY_ENTER = 257，GLFW_KEY_KP_ENTER = 335
        if (keyCode == 257 || keyCode == 335) {
            apply();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private WidgetGroup makeButton(int x, int y, int w, int h, String label,
                                   Runnable onClick, String tooltip) {
        WidgetGroup g = new WidgetGroup(x, y, w, h);
        ButtonWidget btn = new ButtonWidget(0, 0, w, h, cd -> onClick.run());
        btn.setButtonTexture(RewTextures.button());
        if (tooltip != null) btn.setHoverTooltips(tooltip);
        g.addWidget(btn);
        g.addWidget(new LabelWidget(4, 4, label));
        return g;
    }
}
