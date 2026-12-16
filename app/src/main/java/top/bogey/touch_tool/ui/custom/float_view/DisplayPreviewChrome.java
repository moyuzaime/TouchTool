package top.bogey.touch_tool.ui.custom.float_view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.Layout;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.FloatDisplayChromeBinding;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThemeUtil;

// 两种虚拟屏预览共用外观，画面和窗口逻辑由各自管理。
final class DisplayPreviewChrome {
    final FloatDisplayChromeBinding binding;
    private final Context context;
    private final int inset;
    private final int headerHeight;
    private long waitingSince = SystemClock.uptimeMillis();

    @SuppressLint("ClickableViewAccessibility")
    DisplayPreviewChrome(FrameLayout owner, boolean compact, boolean clickThrough, Runnable close) {
        context = ThemeUtil.wrap(owner.getContext());
        binding = FloatDisplayChromeBinding.inflate(LayoutInflater.from(context), owner, true);
        inset = dp(compact ? 2 : 8);
        headerHeight = dp(compact ? (clickThrough ? 42 : 48) : 56);

        owner.setPadding(inset, 0, inset, inset);
        owner.setBackground(shape(com.google.android.material.R.attr.colorSurfaceContainerHigh, compact ? 14 : 28));
        owner.setClipToOutline(true);
        owner.setElevation(dp(6));
        binding.displayHeader.getLayoutParams().height = headerHeight;
        // 接住标题栏的按下事件，悬浮窗容器会在移动超过阈值后接管拖动。
        binding.displayHeader.setOnTouchListener((view, event) -> true);
        binding.displayViewport.setBackground(shape(com.google.android.material.R.attr.colorSurfaceContainerLow, compact ? 12 : 21));
        binding.displayViewport.setClipToOutline(true);
        binding.displayGlyph.setBackground(shape(com.google.android.material.R.attr.colorSecondaryContainer, 18));
        if (compact) {
            binding.displayGlyph.setVisibility(View.GONE);
            binding.displayHeader.setPaddingRelative(dp(8), 0, clickThrough ? dp(4) : 0, 0);
            if (clickThrough) {
                binding.displaySubtitle.setTextSize(10);
                binding.displaySubtitle.setLetterSpacing(0);
            }
            binding.displayTitle.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium);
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

    // 穿透模式没有关闭按钮，副标题则比普通模式长。
    int compactHeaderWidth() {
        float title = Layout.getDesiredWidth(binding.displayTitle.getText(), binding.displayTitle.getPaint());
        float subtitle = Layout.getDesiredWidth(binding.displaySubtitle.getText(), binding.displaySubtitle.getPaint());
        int close = binding.displayClose.getVisibility() == View.GONE ? 0 : binding.displayClose.getLayoutParams().width;
        return binding.displayHeader.getPaddingStart() + (int) Math.ceil(Math.max(title, subtitle))
                + binding.displayHeader.getPaddingEnd() + close;
    }

    // 等首帧时显示状态，并避免遮挡后续画面。
    void setFrameReady(boolean ready) {
        binding.displayWaiting.setVisibility(ready ? View.GONE : View.VISIBLE);
        if (!ready) {
            waitingSince = SystemClock.uptimeMillis();
            binding.displayWaitingProgress.setVisibility(View.VISIBLE);
            binding.displayWaitingText.setText(R.string.display_preview_waiting);
        }
    }

    // 超时后保留订阅，迟到的首帧仍能自动收起提示。
    void checkWaiting(DisplaySession session, boolean textureReady) {
        if (session == null || binding.displayWaiting.getVisibility() != View.VISIBLE
                || binding.displayWaitingProgress.getVisibility() != View.VISIBLE
                || SystemClock.uptimeMillis() - waitingSince < 5000) return;
        binding.displayWaitingProgress.setVisibility(View.GONE);
        binding.displayWaitingText.setText(session.hasReadableFrame()
                ? R.string.display_preview_draw_failed : R.string.display_preview_no_frame);
        AppLog.e("虚拟屏", "预览首帧显示超时，纹理就绪=" + textureReady + "，" + session.frameStatus());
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
