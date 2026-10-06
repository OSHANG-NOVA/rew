package com.rew.ui.widget;

import com.lowdragmc.lowdraglib.gui.widget.DraggableScrollableWidgetGroup;
import com.lowdragmc.lowdraglib.utils.Position;
import com.lowdragmc.lowdraglib.utils.Size;

/**
 * 裁剪到视口矩形的滚动容器。
 *
 * <p>LDLib 的 {@link DraggableScrollableWidgetGroup#isMouseOverElement} 继承自
 * {@code WidgetGroup}，语义是「子树命中测试」：逆序问遍所有 visible 子控件，任一命中就算命中。
 * 而滚动时 {@code addWidget} 只把**完全滚出**视口的行设为不可见，半截露在视口上沿的行
 * （相对 y ∈ (-行高, 0)）仍然 visible。于是这些行虽然被 scissor 裁掉看不见，
 * 命中测试却算数 —— 它们的绝对矩形会探出视口、盖住上方的控件（搜索框）。
 *
 * <p>{@code mouseClicked} / {@code mouseWheelMove} / {@code drawInForeground} /
 * {@code keyPressed} 全都用这个 {@code isMouseOverElement} 当门禁，所以一个覆写全修。
 *
 * <p>把命中测试收紧为「视口自身矩形」即与 scissor 的实际裁剪范围一致：看不见的地方点不到。
 */
public class ClippedScrollGroup extends DraggableScrollableWidgetGroup {

    public ClippedScrollGroup(int x, int y, int width, int height) {
        super(x, y, width, height);
    }

    /**
     * 只看视口自身矩形，不下钻子树。
     *
     * <p>子控件若真的落在视口内，它在 {@code checkClickedDragged} 里仍会被单独问一次，
     * 所以收紧这里不会漏掉任何合法点击。
     */
    @Override
    public boolean isMouseOverElement(double mouseX, double mouseY) {
        Position pos = getPosition();
        Size size = getSize();
        return isMouseOver(pos.x, pos.y, size.width, size.height, mouseX, mouseY);
    }
}
