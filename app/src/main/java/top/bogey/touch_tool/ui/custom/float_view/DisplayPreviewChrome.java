package top.bogey.touch_tool.ui.custom.float_view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.Layout;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.databinding.FloatDisplayChromeBinding;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.ThemeUtil;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

// 两种虚拟屏预览共用外观，画面和窗口逻辑由各自管理。
final class DisplayPreviewChrome {
    final FloatDisplayChromeBinding binding;
    private final Context context;
    private final int inset;
    private final int headerHeight;
    private final boolean taskPreview;
    private final boolean clickThrough;
    private final FrameLayout owner;
    private final Runnable resize;
    private boolean expanded;
    private boolean anchoredLeft;
    private boolean resizePending;
    private int customWidth;
    private float startX, startY, startWidth, startHeight;
    private long waitingSince = SystemClock.uptimeMillis();

    @SuppressLint("ClickableViewAccessibility")
    DisplayPreviewChrome(FrameLayout owner, boolean compact, boolean clickThrough, Runnable close, Runnable resize) {
        context = ThemeUtil.wrap(owner.getContext());
        this.owner = owner;
        this.resize = resize;
        this.clickThrough = clickThrough;
        taskPreview = compact;
        expanded = !compact;
        binding = FloatDisplayChromeBinding.inflate(LayoutInflater.from(context), owner, true);
        inset = dp(compact ? 2 : 8);
        headerHeight = dp(compact ? (clickThrough ? 42 : 48) : 56);

        owner.setPadding(inset, 0, inset, inset);
        owner.setBackground(shape(com.google.android.material.R.attr.colorSurfaceContainerHigh, compact ? 14 : 28));
        owner.setClipToOutline(true);
        owner.setElevation(dp(6));
        binding.displayHeader.getLayoutParams().height = headerHeight;
        // 标题和箭头共享点击区，滑动超过阈值后由悬浮窗容器接管拖动。
        if (clickThrough) {
            binding.displayResize.setVisibility(View.GONE);
            binding.displayGrip.setVisibility(View.GONE);
        } else {
            GradientDrawable grip = shape(com.google.android.material.R.attr.colorSurfaceContainerHigh, 16);
            grip.setAlpha(225);
            binding.displayGrip.setBackground(grip);
            binding.displayGrip.setOnTouchListener(this::dragCorner);
            updateResizeIcon();
            binding.displayHeader.setOnClickListener(view -> {
                customWidth = 0;
                expanded = !expanded;
                updateResizeIcon();
                resize.run();
            });
        }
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

    // 日志窗同款右下角手柄。按下即拦住父窗拖动，手柄手势不传给虚拟屏内的应用。
    @SuppressLint("ClickableViewAccessibility")
    private boolean dragCorner(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                view.getParent().requestDisallowInterceptTouchEvent(true);
                startX = event.getRawX();
                startY = event.getRawY();
                startWidth = binding.displayViewport.getWidth();
                startHeight = binding.displayViewport.getHeight();
            }
            case MotionEvent.ACTION_MOVE -> {
                float dx = event.getRawX() - startX;
                float dy = event.getRawY() - startY;
                // 将指尖位移投影到画面对角线上，横竖方向拖动都能保持原比例。
                float factor = (dx * startWidth + dy * startHeight)
                        / Math.max(1f, startWidth * startWidth + startHeight * startHeight);
                resizeTo(startWidth * (1 + factor));
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.getParent().requestDisallowInterceptTouchEvent(false);
        }
        return true;
    }

    // 只改悬浮窗尺寸，连续移动合并到下一帧。固定左上角，靠近屏幕边缘时由窗口管理器限位。
    void resizeTo(float width) {
        if (!owner.isAttachedToWindow() || clickThrough) return;
        customWidth = Math.max(1, Math.round(width));
        if (resizePending) return;
        resizePending = true;
        owner.postOnAnimation(() -> {
            resizePending = false;
            if (owner.isAttachedToWindow()) resize.run();
        });
    }

    // 标题展示任务或应用名，副标题只显示屏号与当前操作模式。
    void setHeader(CharSequence title, CharSequence subtitle, int icon) {
        binding.displayTitle.setText(title);
        binding.displaySubtitle.setText(subtitle);
        binding.displayGlyph.setImageResource(icon);
    }

    // 小窗优先留出屏号与操作空间。
    private void updateResizeIcon() {
        binding.displayGlyph.setVisibility(!taskPreview && expanded ? View.VISIBLE : View.GONE);
        binding.displayResize.setImageResource(expanded ? R.drawable.icon_zoom_in_map : R.drawable.icon_zoom_out_map);
        binding.displayResize.setContentDescription(context.getText(expanded
                ? R.string.display_preview_shrink : R.string.display_preview_expand));
    }

    // 穿透模式没有缩放与关闭按钮，副标题则比普通模式长。
    private int compactHeaderWidth() {
        float title = Layout.getDesiredWidth(binding.displayTitle.getText(), binding.displayTitle.getPaint());
        float subtitle = Layout.getDesiredWidth(binding.displaySubtitle.getText(), binding.displaySubtitle.getPaint());
        int close = binding.displayClose.getVisibility() == View.GONE ? 0 : binding.displayClose.getLayoutParams().width;
        int arrow = clickThrough ? 0 : binding.displayResize.getLayoutParams().width;
        return binding.displayHeader.getPaddingStart() + (int) Math.ceil(Math.max(title, subtitle))
                + binding.displayHeader.getPaddingEnd() + close + arrow;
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

    // 标题栏提供两档快捷尺寸，手柄和双指可在屏幕范围内连续调整。
    int[] windowSize(int logicalWidth, int logicalHeight) {
        Rect screen = DisplayUtil.getScreenArea(context);
        boolean landscape = logicalWidth > logicalHeight;
        int maxHeight = Math.max(1, Math.round(screen.height() * 0.88f) - headerHeight - inset);
        int maxWidth = Math.min(dp(landscape ? 560 : 300), Math.round(screen.width() * (landscape ? 0.85f : 0.7f)));
        float ratio = logicalWidth / (float) logicalHeight;
        int width = Math.min(maxWidth, Math.round(maxHeight * ratio));
        if (customWidth > 0) {
            int limit = Math.min(screen.width() - 2 * inset, Math.round(maxHeight * ratio));
            int minimum = taskPreview ? dp(106) : dp(148);
            width = Math.min(limit, Math.max(minimum, customWidth));
            boolean large = width >= Math.round(Math.min(maxWidth, limit) * 0.8f);
            if (expanded != large) {
                expanded = large;
                updateResizeIcon();
            }
            if (!taskPreview) binding.displayGlyph.setVisibility(large && width >= dp(208) ? View.VISIBLE : View.GONE);
        } else if (!expanded) {
            int preferred = taskPreview ? dp(landscape ? 204 : 134) : dp(landscape ? 240 : 180);
            if (taskPreview) preferred = Math.min(preferred, Math.round(dp(landscape ? 110 : 235) * ratio));
            width = Math.min(preferred, Math.round(width * 0.65f));
            maxHeight = Math.round(maxHeight * 0.75f);
        }
        // 主屏横放而虚拟屏较窄时，为只读窗保留标题宽度，画面仍等比居中。
        if (taskPreview) {
            int header = compactHeaderWidth();
            int minimum = customWidth > 0 ? dp(106) : Math.min(dp(150), header);
            width = Math.max(width, Math.min(maxWidth, minimum));
            binding.displayResize.setVisibility(clickThrough || width < header ? View.GONE : View.VISIBLE);
        }
        width = Math.max(1, width);
        int height = Math.max(1, Math.min(maxHeight, Math.round(width / ratio)));
        return new int[]{width + 2 * inset, height + headerHeight + inset};
    }

    // 按拖动后的锚点重排，避免切换大小时跳回初始位置。
    void resizeWindow(String tag, int[] size) {
        if (customWidth > 0 && !anchoredLeft) {
            int[] origin = new int[2];
            owner.getLocationOnScreen(origin);
            FloatWindow.setLocation(tag, EAnchor.TOP_LEFT, EAnchor.TOP_LEFT, new Point(origin[0], origin[1]));
            anchoredLeft = true;
        }
        Point location = FloatWindow.getLocation(tag);
        EAnchor anchor = anchoredLeft ? EAnchor.TOP_LEFT : taskPreview ? EAnchor.TOP_RIGHT : EAnchor.CENTER;
        if (location != null) FloatWindow.setLocation(tag, anchor, anchor, location);
        FloatWindow.setSize(tag, size[0], size[1]);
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
