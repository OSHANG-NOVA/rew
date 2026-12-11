package com.rew.ui.widget;

import com.lowdragmc.lowdraglib.gui.widget.TextFieldWidget;
import com.lowdragmc.lowdraglib.gui.widget.WidgetGroup;

/**
 * 数字输入框。
 *
 * <p>存在的理由是一个真实的坑：{@link TextFieldWidget} 每帧都会在 {@code updateScreen} 里
 * 做「取值器给出的文本 ≠ 输入框里的文本 → 立刻改回取值器的值」。只要取值器背后没有一个
 * 会跟着输入变化的字段，作者打的每一个字都会被下一帧擦掉 —— 表现就是「怎么改都被重置」。
 *
 * <p>所以这里把「输入框现在显示的文本」本身当作唯一真源：取值器直接返回它，
 * 回调也只把它写回去。两边永远一致，输入框就不会被外部拉回旧值。
 *
 * <p>另一个坑是 LDLib 自带的 {@code setNumbersOnly}：输入为空时它会立刻填回最小值，
 * 于是「清空再重打」变成了「在旧数字后面接着打」，同样没法用。这里改为自己过滤字符，
 * 允许暂时为空，取值时才回退到调用方给的默认值。
 */
public class NumberBox extends WidgetGroup {

    /** 输入框里现在显示的文本 —— 唯一真源。 */
    private String text;

    private final TextFieldWidget field;
    private final boolean decimal;

    /** 内容变化后的回调（每次键入都会调，调用方自己判断值有没有真的变）。 */
    private Runnable onChanged = () -> {};

    public NumberBox(int x, int y, int width, int height, String initial, boolean decimal) {
        super(x, y, width, height);
        this.decimal = decimal;
        this.text = initial == null ? "" : initial;

        this.field = new TextFieldWidget(0, 0, width, height,
                () -> NumberBox.this.text,
                value -> {
                    NumberBox.this.text = value == null ? "" : value;
                    onChanged.run();
                });
        this.field.setClientSideWidget();
        this.field.setValidator(NumberBox::sanitize);
        // 留够位数：GT 的 EU 量级到 long，流体到几十万 mB，18 位足够。
        this.field.setMaxStringLength(18);
        if (decimal) {
            this.field.setHoverTooltips("可填小数，例如 12.5");
        }
        addWidget(this.field);
    }

    public NumberBox setOnChanged(Runnable handler) {
        this.onChanged = handler == null ? () -> {} : handler;
        return this;
    }

    /** 允许空串与任意位数；小数点只留一个，且不能出现在开头。 */
    private static String sanitize(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        boolean dot = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            } else if (c == '.' && !dot && sb.length() > 0) {
                // 小数点只认一个，且必须是「数字后面」的那个。
                // 之所以不许以点开头：`.5` 用 Long.parseLong 解析会失败，
                // 回退成旧值，作者会以为自己的输入没被接受。
                sb.append(c);
                dot = true;
            }
        }
        return sb.toString();
    }

    public String text() {
        return text == null ? "" : text;
    }

    /** 当前文本对应的整数；空或非法时返回 {@code fallback}，并夹到 [min, max]。 */
    public long longValue(long fallback, long min, long max) {
        long value;
        try {
            value = Long.parseLong(text().trim());
        } catch (Exception e) {
            value = fallback;
        }
        return Math.max(min, Math.min(max, value));
    }

    /** 当前文本对应的小数；空或非法时返回 {@code fallback}。 */
    public double doubleValue(double fallback) {
        try {
            return Double.parseDouble(text().trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    /** 供外部主动改写（例如切换数据源后要回填默认值）。 */
    public void setText(String value) {
        this.text = value == null ? "" : value;
        this.field.setCurrentString(this.text);
    }

    public TextFieldWidget field() {
        return field;
    }
}
