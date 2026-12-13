package top.bogey.touch_tool.ui.custom.float_view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;

import androidx.appcompat.view.ContextThemeWrapper;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.FloatDisplayChromeBinding;
import top.bogey.touch_tool.utils.DisplayUtil;

// 两种虚拟屏预览共用外观，画面和窗口逻辑由各自管理。
final class DisplayPreviewChrome {
    final FloatDisplayChromeBinding binding;
    private final Context context;
    private final int inset;
    private final int headerHeight;

    @SuppressLint("ClickableViewAccessibility")
    DisplayPreviewChrome(FrameLayout owner, boolean compact, boolean clickThrough, Runnable close) {
        context = new ContextThemeWrapper(owner.getContext(), R.style.Theme_TouchTool);
        binding = FloatDisplayChromeBinding.inflate(LayoutInflater.from(context), owner, true);
        inset = dp(compact ? 5 : 8);
        headerHeight = dp(compact ? 48 : 56);

        owner.setPadding(inset, 0, inset, inset);
        owner.setBackground(shape(com.google.android.material.R.attr.colorSurfaceContainerHigh, compact ? 22 : 28));
        owner.setClipToOutline(true);
        owner.setElevation(dp(6));
        binding.displayHeader.getLayoutParams().height = headerHeight;
        // 接住标题栏的按下事件，悬浮窗容器会在移动超过阈值后接管拖动。
        binding.displayHeader.setOnTouchListener((view, event) -> true);
        binding.displayViewport.setBackground(shape(com.google.android.material.R.attr.colorSurfaceContainerLow, compact ? 16 : 21));
        binding.displayViewport.setClipToOutline(true);
        binding.displayGlyph.setBackground(shape(com.google.android.material.R.attr.colorSecondaryContainer, 18));
        if (compact) {
            binding.displayGlyph.setVisibility(View.GONE);
            binding.displayTitle.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
        }
        binding.displayClose.setVisibility(clickThrough ? View.GONE : View.VISIBLE);
        binding.displayClose.setOnClickListener(view -> close.run());
    }

    // 标题展示任务或应用名，副标题只显示屏号与当前操作模式。
    void setHeader(CharSequence title, CharSequence subtitle, int icon) {
        binding.displayTitle.setText(title);
        binding.displaySubtitle.setText(subtitle);
        binding.displayGlyph.setImageResource(icon);
    }

    // 等首帧时显示状态，并避免遮挡后续画面。
    void setFrameReady(boolean ready) {
        binding.displayWaiting.setVisibility(ready ? View.GONE : View.VISIBLE);
    }

    int[] windowSize(int contentWidth, int contentHeight) {
        return new int[]{contentWidth + 2 * inset, contentHeight + headerHeight + inset};
    }

    int viewportColor() {
        return DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurfaceContainerLow);
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(DisplayUtil.getAttrColor(context, color));
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private int dp(int value) {
        return Math.round(DisplayUtil.dp2px(context, value));
    }
}
