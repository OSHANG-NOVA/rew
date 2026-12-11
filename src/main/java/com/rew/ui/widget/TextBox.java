package com.rew.ui.widget;

import com.lowdragmc.lowdraglib.gui.widget.TextFieldWidget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;

/**
 * 自由文本输入框。
 *
 * <p>与 {@link NumberBox} 同一个理由：{@link TextFieldWidget} 每帧都会在
 * {@code updateScreen} 里把输入框拉回取值器的值。只要取值器背后不是「输入框自己」，
 * 作者打的字就会被下一帧擦掉。这里把输入框里的文本当作唯一真源，两边永远一致。
 */
public class TextBox extends WidgetGroup {

    private String text;
    private final TextFieldWidget field;

    public TextBox(int x, int y, int width, int height, String initial) {
        super(x, y, width, height);
        this.text = initial == null ? "" : initial;
        this.field = new TextFieldWidget(0, 0, width, height,
                () -> TextBox.this.text,
                value -> TextBox.this.text = value == null ? "" : value);
        this.field.setClientSideWidget();
        this.field.setMaxStringLength(160);
        addWidget(this.field);
    }

    public String text() {
        return text == null ? "" : text;
    }

    public void setText(String value) {
        this.text = value == null ? "" : value;
        this.field.setCurrentString(this.text);
    }

    public TextFieldWidget field() {
        return field;
    }
}
