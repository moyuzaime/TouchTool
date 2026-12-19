package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.content.res.Configuration;
import android.graphics.Point;
import android.graphics.Rect;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.ScrollView;

import androidx.annotation.NonNull;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.slider.Slider;

import java.util.function.Supplier;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

// 仅包裹图片、区域、控件和颜色选取面板。收起后窗口只占一个按钮的大小。
@SuppressLint("ViewConstructor")
final class PickerPanel extends FrameLayout {
    final BasePicker<?> picker;
    final PickerLiveTest live;
    private Supplier<PickerLiveTest.Probe> source;
    private final Runnable reposition = this::fitWindow;
    private final Rect visible = new Rect();
    private int panelWidth;
    private MaterialButton restore;

    PickerPanel(BasePicker<?> owner) {
        super(owner.getContext());
        picker = owner;
        live = new PickerLiveTest(owner);
        panelWidth = Math.round(DisplayUtil.dp2px(getContext(), 264));
        owner.addView(this, LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    // 可测试的选取窗保留原面板，收起后用对应功能的图标恢复。
    void enableCollapse(View testBox, int icon, Supplier<PickerLiveTest.Probe> source) {
        this.source = source;
        // 选取页从空图到全屏图都保留测试页宽度，不让图片固有尺寸撑开窗口。
        View content = (View) findViewById(R.id.footer).getParent();
        panelWidth = testBox.getLayoutParams().width + content.getPaddingLeft() + content.getPaddingRight();
        content.setMinimumWidth(panelWidth);
        View button = findViewById(R.id.collapseButton);
        button.setVisibility(VISIBLE);
        button.setOnClickListener(v -> collapse());
        restore = (MaterialButton) LayoutInflater.from(getContext()).inflate(R.layout.float_picker_restore_button, this, false);
        restore.setIconResource(icon);
        restore.setVisibility(GONE);
        restore.setOnClickListener(v -> {
            live.stop();
            if (testBox.getVisibility() != VISIBLE) live.clear();
            restore.setVisibility(GONE);
            getChildAt(0).setVisibility(VISIBLE);
            prepareRestore();
        });
        addView(restore);
    }

    // 贴边展开时先测量面板，同一帧提交新位置和新尺寸，避免触摸原点停留在按钮的位置。
    private void prepareRestore() {
        if (!isAttachedToWindow() || FloatWindow.getView(picker.tag) != picker
                || !(getRootView().getLayoutParams() instanceof WindowManager.LayoutParams params)) return;
        Rect safe = DisplayUtil.getSafeArea(getContext());
        measure(MeasureSpec.makeMeasureSpec(safe.width(), MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(safe.height(), MeasureSpec.AT_MOST));
        int offset = DisplayUtil.getStatusBarHeight(getRootView(), params);
        int x = Math.min(params.x, safe.right - getMeasuredWidth());
        int y = Math.min(params.y, safe.bottom - offset - getMeasuredHeight());
        if (x != params.x || y != params.y) {
            FloatWindow.setLocation(picker.tag, EAnchor.TOP_LEFT, EAnchor.TOP_LEFT, new Point(x, y));
        }
    }

    // 收起时释放键盘焦点，保留原页面与参数草稿。
    void collapse() {
        View focused = findFocus();
        if (focused != null) focused.clearFocus();
        if (isAttachedToWindow() && FloatWindow.getView(picker.tag) == picker) {
            InputMethodManager ime = getContext().getSystemService(InputMethodManager.class);
            if (ime != null) ime.hideSoftInputFromWindow(getWindowToken(), 0);
            var helper = FloatWindow.getHelper(picker.tag);
            if (helper != null) helper.setFocusable(false, false);
        }
        getChildAt(0).setVisibility(GONE);
        restore.setVisibility(VISIBLE);
        resumeLive();
    }

    // 收起和重新显示时在主线程读取本次参数，未配置目标时只保留按钮。
    private void resumeLive() {
        if (collapsed() && isShown() && FloatWindow.getView(picker.tag) == picker) {
            live.start(source.get());
        }
    }

    private boolean collapsed() {
        return restore != null && restore.getVisibility() == VISIBLE;
    }

    // 先按设计宽度排版，再给中间滚动区分配剩余高度。原图分辨率不参与窗口宽度计算。
    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        if (collapsed()) {
            measureChild(restore, widthSpec, heightSpec);
            setMeasuredDimension(restore.getMeasuredWidth(), restore.getMeasuredHeight());
            return;
        }
        Rect safe = DisplayUtil.getSafeArea(getContext());
        int width = available(widthSpec, safe.width());
        int height = available(heightSpec, safe.height());
        float minHeight = DisplayUtil.dp2px(getContext(), 260);
        // 拖动时系统会拿上次窗口的实际高度重新测量，短面板不能把自己的高度当成小屏。
        float scale = Math.min(1f, Math.max(1, safe.height()) / minHeight);
        View card = getChildAt(0);
        card.measure(MeasureSpec.makeMeasureSpec(panelWidth, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec((int) (height / scale), MeasureSpec.AT_MOST));
        scale = Math.min(scale, (float) width / Math.max(1, card.getMeasuredWidth()));
        card.setPivotX(0);
        card.setPivotY(0);
        card.setScaleX(scale);
        card.setScaleY(scale);
        setMeasuredDimension(resolveSize(Math.round(card.getMeasuredWidth() * scale), widthSpec),
                resolveSize(Math.round(card.getMeasuredHeight() * scale), heightSpec));
    }

    private static int available(int spec, int safe) {
        return Math.max(1, MeasureSpec.getMode(spec) == MeasureSpec.UNSPECIFIED
                ? safe : Math.min(safe, MeasureSpec.getSize(spec)));
    }

    // 内容增高、收起、恢复和旋转后，用新的实际尺寸夹取窗口，拖动也沿用相同边界。
    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        View child = collapsed() ? restore : getChildAt(0);
        child.layout(0, 0, child.getMeasuredWidth(), child.getMeasuredHeight());
        if (!changed || !isAttachedToWindow()) return;
        // 等布局完成再向系统更新坐标。在 onLayout 中改窗口参数会让触摸原点停在旧位置。
        scheduleFit();
        if (isShown() && !insideScreen()) {
            getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    getViewTreeObserver().removeOnPreDrawListener(this);
                    return false;
                }
            });
        }
    }

    private boolean insideScreen() {
        int[] pos = new int[2];
        getLocationOnScreen(pos);
        Rect safe = DisplayUtil.getSafeArea(getContext());
        return safe.contains(pos[0], pos[1], pos[0] + getWidth(), pos[1] + getHeight());
    }

    @Override
    protected void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (collapsed()) {
            live.stop();
            live.clear();
            resumeLive();
        }
        requestLayout();
        scheduleFit();
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (live == null) return;
        if (visibility == VISIBLE) {
            scheduleFit();
            resumeLive();
        } else if (collapsed()) {
            live.stop();
            // hideAll 正在遍历悬浮窗列表，此时只隐藏标记，不移除窗口。
            live.mark(null);
        }
        live.syncVisibility();
    }

    private void scheduleFit() {
        if (!isAttachedToWindow()) return;
        removeCallbacks(reposition);
        post(reposition);
    }

    // 浮窗管理器已扣除窗口原点到屏幕顶部的差值，不能重复扣状态栏。
    private void fitWindow() {
        if (!isShown() || FloatWindow.getView(picker.tag) != picker) return;
        var helper = FloatWindow.getHelper(picker.tag);
        if (helper == null || !(getRootView().getLayoutParams() instanceof WindowManager.LayoutParams params)) return;
        Rect border = DisplayUtil.getSystemBarInsets(getContext());
        border.top = Math.max(0, border.top - DisplayUtil.getStatusBarHeight(getRootView(), params));
        helper.setBorder(border);
    }

    @Override
    protected void onDetachedFromWindow() {
        live.stop();
        live.clear();
        removeCallbacks(reposition);
        super.onDetachedFromWindow();
    }

    // 把滚动和滑杆交给面板处理。单按钮仍由悬浮窗管理器负责拖动。
    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (!collapsed() && event.getActionMasked() == MotionEvent.ACTION_DOWN
                && needsGesture(this, (int) event.getRawX(), (int) event.getRawY())) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        return super.dispatchTouchEvent(event);
    }

    // 根据控件的可见范围决定手势归属，保留标题拖动。
    private boolean needsGesture(ViewGroup group, int x, int y) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != VISIBLE) continue;
            if (child instanceof Slider || (child instanceof ScrollView &&
                    (child.canScrollVertically(-1) || child.canScrollVertically(1)))) {
                if (child.getGlobalVisibleRect(visible)) {
                    int[] origin = new int[2];
                    getRootView().getLocationOnScreen(origin);
                    if (visible.contains(x - origin[0], y - origin[1])) return true;
                }
            }
            if (child instanceof ViewGroup nested && needsGesture(nested, x, y)) return true;
        }
        return false;
    }
}
