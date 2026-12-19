package top.bogey.touch_tool.ui.blueprint.picker;

import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.method.ScrollingMovementMethod;
import android.text.style.ClickableSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.TextView;

import androidx.annotation.NonNull;

import java.util.List;
import java.util.function.Consumer;

import top.bogey.touch_tool.bean.save.model.ModelResult;

// 原文用系统链接支持键盘和无障碍点选，触摸时先区分点击与滚动。
final class OcrRowMovement extends LinkMovementMethod {
    private ClickableSpan pressed;
    private float downX;
    private float downY;
    private int slop;

    // 按模型条目建立链接，屏幕换行、重复文本都不会改变取值。
    static CharSequence links(List<ModelResult> rows, Consumer<String> pick) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        for (ModelResult row : rows) {
            String value = row.getText();
            if (value == null || value.isEmpty()) continue;
            if (text.length() > 0) text.append('\n');
            int start = text.length();
            text.append(value);
            text.setSpan(new ClickableSpan() {
                @Override
                public void onClick(@NonNull View widget) {
                    pick.accept(value);
                }

                @Override
                public void updateDrawState(@NonNull TextPaint paint) {
                    paint.setColor(paint.linkColor);
                }
            }, start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return text;
    }

    // 同一条原文中按下、抬起才填入。滚动、长按、取消和多指操作均不选取。
    @Override
    public boolean onTouchEvent(TextView view, Spannable text, MotionEvent event) {
        float x = event.getX(), y = event.getY();
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = x;
            downY = y;
            slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
            pressed = rowAt(view, text, y);
        } else if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN
                || Math.abs(x - downX) >= slop || Math.abs(y - downY) >= slop) {
            pressed = null;
        }
        boolean handled = ScrollingMovementMethod.getInstance().onTouchEvent(view, text, event);
        if (action == MotionEvent.ACTION_UP && pressed != null) {
            ClickableSpan row = pressed;
            pressed = null;
            if (event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout()
                    && row == rowAt(view, text, y)) {
                row.onClick(view);
                return true;
            }
        }
        return handled;
    }

    // 整行均可点，使用滚动后的实际排版位置查找所属条目。
    private static ClickableSpan rowAt(TextView view, Spannable text, float y) {
        Layout layout = view.getLayout();
        int local = (int) y - view.getTotalPaddingTop();
        if (layout == null || local < 0 || y >= view.getHeight() - view.getTotalPaddingBottom()) return null;
        int top = local + view.getScrollY();
        if (top >= layout.getHeight()) return null;
        int start = layout.getLineStart(layout.getLineForVertical(top));
        if (start >= text.length()) return null;
        ClickableSpan[] rows = text.getSpans(start, start + 1, ClickableSpan.class);
        return rows.length == 0 ? null : rows[0];
    }
}
