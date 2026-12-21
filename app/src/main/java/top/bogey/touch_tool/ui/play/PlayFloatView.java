package top.bogey.touch_tool.ui.play;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorInflater;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.ViewConfiguration;
import android.graphics.Path;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.util.Size;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.shape.ShapeAppearanceModel;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.setting.SettingSave;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.FloatPlayBinding;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.blueprint.picker.FloatBaseCallback;
import top.bogey.touch_tool.ui.custom.float_view.KeepAliveFloatView;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatDockSide;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindowHelper;

public class PlayFloatView extends FrameLayout implements FloatInterface, ITaskListener {
    public static final int UNIT_DP_SIZE = 2;
    public static final int BUTTON_DP_SIZE = 32;
    public static final int UNIT_GROW_DP_SIZE = 8;


    private static String HIDE_PACKAGE = null;
    private static long HIDE_TIME = 0;
    private static boolean NOT_PLAY_HIDE = false;

    private final FloatPlayBinding binding;

    private final Handler handler;
    private final int padding = SettingSaver.MANUAL_PLAY_VIEW_PADDING.get() * UNIT_DP_SIZE;

    private final Paint surfacePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path surfacePath = new Path();
    private final float[] corners = new float[8];
    private ValueAnimator transition;
    private boolean leftEdge;
    private float progress;
    private float anchorFraction;
    private int handleColor;
    private int panelColor;
    private float handleWidth;
    private float handleHeight;
    private Drawable tabArrow;
    private static final int TAB_HEIGHT_DP = 36;
    private static final int TAB_RADIUS_DP = 10;
    private boolean touching;
    private boolean moved;
    private boolean swiping;
    private boolean downLeft;
    private float downX, downY;
    private Point downPos;
    private final Runnable collapse = () -> {
        if (isAttachedToWindow() && !touching && transition == null && expanded()) animateExpand(false);
    };
    private int runningTaskCount = 0;

    public static void showActions(List<TaskInfoSummary.ManualExecuteInfo> actions) {
        TaskInfoSummary.PackageActivity packageActivity = TaskInfoSummary.getInstance().getPackageActivity();
        if (packageActivity != null && packageActivity.packageName().equals(HIDE_PACKAGE)) return;
        if (System.currentTimeMillis() < HIDE_TIME) return;
        HIDE_PACKAGE = null;
        HIDE_TIME = 0;

        KeepAliveFloatView keepView = (KeepAliveFloatView) FloatWindow.getView(KeepAliveFloatView.class.getName());
        if (keepView == null) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            View playFloatView = FloatWindow.getView(PlayFloatView.class.getName());
            if (playFloatView == null) {
                if (!actions.isEmpty()) new PlayFloatView(keepView.getThemeContext(), actions).show();
            } else {
                ((PlayFloatView) playFloatView).setActions(actions);
            }
        });
    }

    public static void addRunningAction(TaskRunnable runnable) {
        TaskInfoSummary.PackageActivity packageActivity = TaskInfoSummary.getInstance().getPackageActivity();
        if (packageActivity != null && packageActivity.packageName().equals(HIDE_PACKAGE)) return;
        if (System.currentTimeMillis() < HIDE_TIME) return;
        HIDE_PACKAGE = null;
        HIDE_TIME = 0;

        KeepAliveFloatView keepView = (KeepAliveFloatView) FloatWindow.getView(KeepAliveFloatView.class.getName());
        if (keepView == null) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            PlayFloatView playFloatView = (PlayFloatView) FloatWindow.getView(PlayFloatView.class.getName());
            if (playFloatView == null) {
                playFloatView = new PlayFloatView(keepView.getThemeContext());
                playFloatView.show();
            }
            playFloatView.addAction(runnable);
        });
    }

    // 任务停止/结束（C6 注册表观察者）后刷新运行状态：显示中的悬浮窗逐项重查
    public static void refreshRunningState() {
        new Handler(Looper.getMainLooper()).post(() -> {
            for (View view : FloatWindow.getViews(PlayFloatView.class)) {
                if (view instanceof PlayFloatView playFloatView) playFloatView.refreshPlayButton();
            }
        });
    }

    public PlayFloatView(@NonNull Context context) {
        super(context);
        binding = FloatPlayBinding.inflate(LayoutInflater.from(context), this, true);
        DisplayUtil.setViewMargin(binding.playButtonBox, padding, 0, padding, 0);

        int alpha = SettingSaver.MANUAL_PLAY_VIEW_NOT_USED_FADE_LEVEL.get();
        setAlpha(NOT_PLAY_HIDE ? alpha / 100f : 1f);

        handler = new Handler(Looper.getMainLooper());

        applyHandle();
        int side = SettingSaver.MANUAL_PANEL_SIDE.get();
        applyDockShape(side == 1 || (side == 0 && SettingSaver.MANUAL_PLAY_VIEW_POS.get().x < -DisplayUtil.getScreenSize(context).getWidth() / 2), false);

        refreshExpand(SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.get());
        binding.dragSpaceButton.setOnClickListener(v -> animateExpand(true));

        binding.dragSpaceButton.setOnLongClickListener(v -> {
            hide(SettingSaver.MANUAL_PLAY_VIEW_HIDE_TYPE.get());
            return true;
        });

        binding.closeButton.setOnClickListener(v -> animateExpand(false));

        binding.closeButton.setOnLongClickListener(v -> {
            hide(SettingSaver.MANUAL_PLAY_VIEW_HIDE_TYPE.get());
            return true;
        });

        binding.buttonBox.setOnHierarchyChangeListener(new OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {

            }

            @Override
            public void onChildViewRemoved(View parent, View child) {
                int childCount = binding.buttonBox.getChildCount();
                if (childCount == 0) dismiss();
            }
        });

        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service != null) service.addListener(this);

        playHide(true);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (transition != null) transition.cancel();
        removeCallbacks(collapse);
        handler.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service != null) service.removeListener(this);
    }

    public PlayFloatView(Context context, List<TaskInfoSummary.ManualExecuteInfo> actions) {
        this(context);
        setActions(actions);
    }

    public void addAction(TaskRunnable runnable) {
        Task task = runnable.getStartTask();
        StartAction action = runnable.getStartAction();
        PlayFloatItemView itemView = new PlayFloatItemView(getContext(), task, action);
        itemView.setPanel(this);
        binding.buttonBox.addView(itemView);
        itemView.setNeedRemove(true);
        itemView.onStart(runnable);
        runnable.addListener(itemView);

        if (runnable.isInterrupt()) itemView.onFinish(runnable);
    }

    public void setActions(List<TaskInfoSummary.ManualExecuteInfo> actions) {
        Set<ManualStartAction> already = new HashSet<>();
        Set<PlayFloatItemView> needRemove = new HashSet<>();

        int childCount = binding.buttonBox.getChildCount();
        for (int index = childCount - 1; index >= 0; index--) {
            PlayFloatItemView itemView = (PlayFloatItemView) binding.buttonBox.getChildAt(index);
            // 如果itemView不在actions中，则移除
            boolean flag = true;
            for (TaskInfoSummary.ManualExecuteInfo info : actions) {
                Task task = info.task();
                ManualStartAction action = info.action();
                if (itemView.check(task, action)) {
                    already.add(action);
                    itemView.setNeedRemove(false);
                    flag = false;
                    break;
                }
            }
            if (flag) needRemove.add(itemView);
        }

        boolean expand = false;
        for (TaskInfoSummary.ManualExecuteInfo info : actions) {
            Task task = info.task();
            ManualStartAction action = info.action();
            if (already.contains(action)) continue;
            if (action.isExpand()) expand = true;
            PlayFloatItemView itemView = new PlayFloatItemView(getContext(), task, action);
            itemView.setVisibility(isHideNotRunningPlayItem() ? View.GONE : View.VISIBLE);
            itemView.setPanel(this);
            binding.buttonBox.addView(itemView);
        }
        if (expand && transition == null && binding.playButtonBox.getVisibility() != VISIBLE) refreshExpand(true);

        needRemove.forEach(PlayFloatItemView::tryRemoveFromParent);
    }

    // 让设置页预览与收起时的触摸区使用相同尺寸。
    public static void styleHandle(View view) {
        Context context = view.getContext();
        int size = SettingSaver.MANUAL_PLAY_VIEW_ZOOM_SIZE.get();
        int base = BUTTON_DP_SIZE * 2 / 3;
        int width = Math.round(DisplayUtil.dp2px(context, base + (BUTTON_DP_SIZE - base) / 2 * (size - 1)));
        DisplayUtil.setViewWidth(view, width);
        if (SettingSaver.MANUAL_PANEL_SWIPE.get() == 0) {
            // 点击模式使用贴边圆角按钮，底部保留透明触摸区。
            float r = DisplayUtil.dp2px(context, TAB_RADIUS_DP);
            GradientDrawable surface = new GradientDrawable();
            surface.setCornerRadii(new float[]{r, r, 0, 0, 0, 0, r, r});
            int fill = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurfaceContainerHighest);
            int primary = DisplayUtil.getAttrColor(context, androidx.appcompat.R.attr.colorPrimary);
            surface.setColor(new ColorStateList(new int[][]{{android.R.attr.state_pressed}, {}},
                    new int[]{ColorUtils.blendARGB(fill, primary, 0.12f), fill}));
            Drawable arrow = AppCompatResources.getDrawable(context, R.drawable.icon_keyboard_arrow_left).mutate();
            arrow.setTint(primary);
            LayerDrawable tab = new LayerDrawable(new Drawable[]{surface, arrow});
            int height = Math.round(DisplayUtil.dp2px(context, TAB_HEIGHT_DP));
            int icon = Math.round(DisplayUtil.dp2px(context, 20));
            tab.setLayerHeight(0, height);
            tab.setLayerGravity(0, Gravity.TOP | Gravity.FILL_HORIZONTAL);
            tab.setLayerSize(1, icon, icon);
            tab.setLayerGravity(1, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            tab.setLayerInsetTop(1, (height - icon) / 2);
            view.setStateListAnimator(null);
            view.setAlpha(1f);
            view.setBackground(tab);
            DisplayUtil.setViewHeight(view, Math.round(DisplayUtil.dp2px(context, 48)));
            return;
        }
        view.setBackgroundResource(R.drawable.manual_play_handle);
        if (view.getId() == R.id.dragSpaceButton) {
            view.setStateListAnimator(AnimatorInflater.loadStateListAnimator(context, R.animator.manual_play_handle));
        } else view.setAlpha(0.62f);
        int w = Math.round(DisplayUtil.dp2px(context, SettingSaver.MANUAL_PANEL_THICKNESS.get()));
        int h = Math.round(DisplayUtil.dp2px(context, SettingSaver.MANUAL_PANEL_LENGTH.get()));
        LayerDrawable layers = (LayerDrawable) view.getBackground().mutate();
        layers.setLayerSize(0, w, h);
        layers.setLayerInsetRight(0, w);
        ((GradientDrawable) layers.getDrawable(0)).setCornerRadius(w / 2f);
        DisplayUtil.setViewHeight(view, h + 2 * w);
        view.invalidate();
    }

    // 重置时同步当前实例，避免等到窗口重建才回到右侧。
    public static void resetPosition() {
        if (FloatWindow.getView(PlayFloatView.class.getName()) instanceof PlayFloatView panel) {
            FloatWindow.setLocation(PlayFloatView.class.getName(), EAnchor.TOP_LEFT, EAnchor.CENTER_RIGHT, new Point());
            panel.post(() -> panel.refreshCorner(false));
        }
    }

    // 动画从当前收起轮廓开始，停靠侧只影响镜像方向。
    private void applyHandle() {
        styleHandle(binding.dragSpaceButton);
        LayerDrawable layers = (LayerDrawable) binding.dragSpaceButton.getBackground();
        if (SettingSaver.MANUAL_PANEL_SWIPE.get() == 0) {
            tabArrow = AppCompatResources.getDrawable(getContext(), R.drawable.icon_keyboard_arrow_left).mutate();
            tabArrow.setTint(DisplayUtil.getAttrColor(getContext(), androidx.appcompat.R.attr.colorPrimary));
            int half = Math.round(DisplayUtil.dp2px(getContext(), 10));
            tabArrow.setBounds(-half, -half, half, half);
            handleWidth = binding.dragSpaceButton.getLayoutParams().width;
            handleHeight = layers.getLayerHeight(0);
            return;
        }
        tabArrow = null;
        handleWidth = layers.getLayerWidth(0);
        handleHeight = layers.getLayerHeight(0);
    }

    // 配置变化时原位调整，不重建正在运行的任务按钮。
    public static void refreshOptions() {
        if (FloatWindow.getView(PlayFloatView.class.getName()) instanceof PlayFloatView panel) {
            panel.applyHandle();
            panel.alignToEdge(panel.inLeft());
            panel.scheduleCollapse();
        }
    }

    // 展开状态以实际面板为准。
    private boolean expanded() {
        return binding.playButtonBox.getVisibility() == VISIBLE;
    }

    // 独立于淡化计时，按住、动画中或弹出隐藏选项时不收拢。
    private void scheduleCollapse() {
        removeCallbacks(collapse);
        if (!touching && expanded() && transition == null && SettingSaver.MANUAL_PANEL_IDLE.get()
                && FloatWindow.getView(PlayFloatHideChoiceView.class.getName()) == null) {
            postDelayed(collapse, SettingSaver.MANUAL_PANEL_SECONDS.get() * 1000L);
        }
    }

    // 只响应本面板的启动与继续操作。
    void onManualRun(boolean resumed) {
        if (SettingSaver.MANUAL_PANEL_RUN.get() && (!resumed || SettingSaver.MANUAL_PANEL_RESUME.get())) {
            removeCallbacks(collapse);
            post(() -> {
                if (isAttachedToWindow() && expanded() && transition == null) animateExpand(false);
            });
        }
    }

    // 切换实际窗口尺寸，收起后只保留可调宽度的触摸区。
    private void refreshExpand(boolean expand) {
        if (SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.get() != expand) {
            SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.set(expand);
        }
        binding.playButtonBox.setVisibility(expand ? VISIBLE : GONE);
        binding.dragSpaceButton.setVisibility(expand ? GONE : VISIBLE);
        scheduleCollapse();
    }

    // 动画期间保持展开尺寸，只有两端切换真实窗口，避免逐帧重新布局。
    private void animateExpand(boolean expand) {
        if (transition != null || expanded() == expand) return;
        removeCallbacks(collapse);
        playHide(false);
        leftEdge = inLeft();
        handleColor = DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOnSurface);
        // 展开从按下的亮色起步，收起落到细条的静止透明度。
        if (!expand) handleColor = ColorUtils.setAlphaComponent(handleColor, Math.round(255 * 0.62f));
        panelColor = binding.playButtonBox.getCardBackgroundColor().getDefaultColor();
        // 收放过程共用较高一端的窗口，以同一纵向百分比对齐两种轮廓。
        anchorFraction = SettingSaver.MANUAL_PANEL_CUSTOM.get() ? positionSetting().get() / 100f : 0f;
        binding.getRoot().setMinimumHeight(binding.dragSpaceButton.getLayoutParams().height);
        progress = expand ? 0f : 1f;
        transition = ValueAnimator.ofFloat(progress, 1f - progress);
        transition.setDuration(tabArrow != null ? (expand ? 210 : 180) : (expand ? 290 : 240));
        transition.setInterpolator(new PathInterpolator(0.32f, 0f, 0.25f, 1f));
        transition.addUpdateListener(animation -> {
            progress = (float) animation.getAnimatedValue();
            // 内容保持原始比例，只在轮廓足够宽时逐渐显现。
            binding.playButtonBox.setAlpha(Math.max(0f, (progress - 0.35f) / 0.65f));
            invalidate();
        });
        transition.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                transition = null;
                binding.getRoot().setMinimumHeight(0);
                binding.playButtonBox.setTranslationY(0);
                refreshExpand(expand);
                binding.playButtonBox.setAlpha(1f);
                invalidate();
                playHide(true);
            }
        });
        if (expand) {
            binding.playButtonBox.setAlpha(0f);
            refreshExpand(true);
        }
        transition.start();
    }

    // 从收起按钮或侧边条的实际边界过渡到卡片，裁剪揭开任务列表。
    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        if (transition == null) {
            super.dispatchDraw(canvas);
            return;
        }
        View panel = binding.playButtonBox;
        float unit = handleWidth;
        float inset = tabArrow == null ? unit : 0;
        float x = leftEdge ? inset : getWidth() - unit - inset;
        float rest = 1f - progress;
        float left = x * rest + panel.getLeft() * progress;
        float right = (x + unit) * rest + panel.getRight() * progress;
        float handleTop = inset + (getHeight() - binding.dragSpaceButton.getLayoutParams().height) * anchorFraction;
        float top = handleTop * rest + panel.getY() * progress;
        float bottom = (handleTop + handleHeight) * rest + (panel.getY() + panel.getHeight()) * progress;
        float endRadius = padding == 0 ? DisplayUtil.dp2px(getContext(), BUTTON_DP_SIZE / 2f) : Math.min(panel.getWidth(), panel.getHeight()) / 2f;
        float startRadius = tabArrow == null ? unit / 2 : DisplayUtil.dp2px(getContext(), TAB_RADIUS_DP);
        float radius = startRadius * rest + endRadius * progress;
        float edgeRadius = (tabArrow == null ? startRadius * rest : 0) + (padding == 0 ? 0 : endRadius * progress);
        corners[0] = corners[1] = corners[6] = corners[7] = leftEdge ? edgeRadius : radius;
        corners[2] = corners[3] = corners[4] = corners[5] = leftEdge ? radius : edgeRadius;
        surfacePath.rewind();
        surfacePath.addRoundRect(left, top, right, bottom, corners, Path.Direction.CW);
        surfacePaint.setColor(tabArrow == null ? ColorUtils.blendARGB(handleColor, panelColor, Math.min(1f, progress * 2)) : panelColor);
        canvas.drawPath(surfacePath, surfacePaint);
        int save = canvas.save();
        canvas.clipPath(surfacePath);
        if (tabArrow != null && progress < 0.55f) {
            int arrowSave = canvas.save();
            canvas.translate((left + right) / 2, top + handleHeight / 2);
            if (leftEdge) canvas.scale(-1, 1);
            canvas.rotate(90 * progress);
            tabArrow.setAlpha(Math.round(255 * (1 - progress / 0.55f)));
            tabArrow.draw(canvas);
            canvas.restoreToCount(arrowSave);
        }
        super.dispatchDraw(canvas);
        canvas.restoreToCount(save);
    }

    // 自定义手势只在集合面板接管，横向与纵向一旦判定便不再切换。
    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        boolean end = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
        if (action == MotionEvent.ACTION_DOWN) {
            touching = true;
            removeCallbacks(collapse);
            downX = event.getRawX();
            downY = event.getRawY();
            downLeft = inLeft();
            moved = swiping = false;
            downPos = customGesture() ? FloatWindow.getLocation(PlayFloatView.class.getName()) : null;
            if ((customGesture() || transition != null) && getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (touching && transition == null && customGesture() && action == MotionEvent.ACTION_MOVE) {
            float dx = event.getRawX() - downX, dy = event.getRawY() - downY;
            if (!moved && Math.hypot(dx, dy) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                moved = true;
                swiping = SettingSaver.MANUAL_PANEL_SWIPE.get() != 0 && Math.abs(dx) > Math.abs(dy);
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
            }
            if (moved && !swiping && downPos != null && !SettingSaver.MANUAL_PANEL_LOCK.get()) {
                int x = downPos.x;
                if (SettingSaver.MANUAL_PANEL_SIDE.get() == 0) x += Math.round(dx);
                FloatWindow.setLocation(PlayFloatView.class.getName(), EAnchor.TOP_LEFT, EAnchor.CENTER_RIGHT,
                        new Point(x, downPos.y + Math.round(dy)));
                refreshCorner(true);
            }
        }
        if (end && moved && transition == null) {
            if (swiping && action == MotionEvent.ACTION_UP) {
                float inward = (event.getRawX() - downX) * (downLeft ? 1 : -1);
                float threshold = DisplayUtil.dp2px(getContext(), SettingSaver.MANUAL_PANEL_DISTANCE.get());
                if ((expanded() ? -inward : inward) >= threshold) animateExpand(!expanded());
            } else if (!swiping && downPos != null && !SettingSaver.MANUAL_PANEL_LOCK.get()) {
                saveDrag();
            }
        }
        // 仅侧滑时取消普通轻点，保留长按和无障碍点击。
        if (action == MotionEvent.ACTION_UP && !moved && !expanded() && SettingSaver.MANUAL_PANEL_SWIPE.get() == 1) {
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            moved = true;
        }
        boolean handled = moved || super.dispatchTouchEvent(event);
        if (end) {
            touching = false;
            scheduleCollapse();
        }
        return handled || customGesture();
    }

    // 未配置手势或定位时保留原来的窗口拖动逻辑。
    private boolean customGesture() {
        return SettingSaver.MANUAL_PANEL_SWIPE.get() != 0 || SettingSaver.MANUAL_PANEL_LOCK.get()
                || SettingSaver.MANUAL_PANEL_SIDE.get() != 0 || SettingSaver.MANUAL_PANEL_CUSTOM.get();
    }

    // 拖动后记录当前朝向下的相对高度。
    private void saveDrag() {
        Point pos = FloatWindow.getLocation(PlayFloatView.class.getName());
        if (pos == null) return;
        Size size = DisplayUtil.getScreenSize(getContext());
        if (SettingSaver.MANUAL_PANEL_CUSTOM.get()) {
            int y = pos.y + size.getHeight() / 2 - safeTop();
            positionSetting().set(Math.clamp(Math.round(100f * y / travel()), 0, 100));
        }
        boolean left = inLeft();
        pos.x = left ? -size.getWidth() : 0;
        SettingSaver.MANUAL_PLAY_VIEW_POS.set(pos);
        alignToEdge(left);
    }

    // 裁剪中的按钮尚未完全出现，避免误启动任务。
    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        return transition != null || super.onInterceptTouchEvent(event);
    }

    // 拖动时按实际位置判断方向。
    private void refreshCorner(boolean dragging) {
        applyDockShape(inLeft(), dragging);
    }

    // 停靠侧确定后立即更新箭头和圆角，避免刚换边时先画出旧方向。
    void applyDockShape(boolean left, boolean dragging) {
        binding.dragSpaceButton.setScaleX(left ? -1f : 1f);
        if (padding != 0) return;
        float radius = DisplayUtil.dp2px(getContext(), BUTTON_DP_SIZE / 2f);
        float leftRadius = left && !dragging ? 0 : radius;
        float rightRadius = !left && !dragging ? 0 : radius;
        binding.playButtonBox.setShapeAppearanceModel(ShapeAppearanceModel.builder()
                .setTopLeftCornerSize(leftRadius).setBottomLeftCornerSize(leftRadius)
                .setTopRightCornerSize(rightRadius).setBottomRightCornerSize(rightRadius)
                .build());
    }

    private void refreshPlayButton() {
        post(() -> {
            MainAccessibilityService service = MainApplication.getInstance().getService();
            if (service != null && service.isEnabled()) {
                int count = binding.buttonBox.getChildCount();
                for (int i = 0; i < count; i++) {
                    PlayFloatItemView view = (PlayFloatItemView) binding.buttonBox.getChildAt(i);
                    if (service.isTaskRunning(view.task, view.startAction)) {
                        view.setVisibility(VISIBLE);
                    } else {
                        view.setVisibility(isHideNotRunningPlayItem() ? GONE : VISIBLE);
                    }
                }
            }
        });
    }

    private boolean isHideNotRunningPlayItem() {
        return SettingSaver.MANUAL_PLAY_VIEW_BUTTON_HIDE_WHEN_EXECUTE.get() && runningTaskCount > 0;
    }

    private boolean inLeft() {
        int[] location = new int[2];
        getLocationOnScreen(location);
        Size size = DisplayUtil.getScreenSize(getContext());
        return location[0] < (size.getWidth() - getWidth()) / 2;
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (transition != null) {
            binding.playButtonBox.setTranslationY((getHeight() - binding.playButtonBox.getHeight()) * anchorFraction);
        }
        if (!changed) return;
        if (!isLaidOut()) {
            post(() -> alignToEdge(inLeft()));
            return;
        }
        boolean leftSide = transition != null ? leftEdge : inLeft();
        // 右侧换宽时先更新窗口位置，跳过仍带旧横坐标的那一帧。
        getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                getViewTreeObserver().removeOnPreDrawListener(this);
                alignToEdge(leftSide);
                return leftSide;
            }
        });
    }

    // 在可操作区域内计算纵向行程，避免底部按钮被系统导航栏遮挡。
    private int travel() {
        return Math.max(1, DisplayUtil.getSafeArea(getContext()).height() - getHeight());
    }

    // 将物理屏幕安全区换算成窗口坐标。
    private int safeTop() {
        return DisplayUtil.getSafeArea(getContext()).top - DisplayUtil.getStatusBarHeight(this, null);
    }

    // 两个方向分别保留百分比。
    private SettingSave<Integer> positionSetting() {
        Size size = DisplayUtil.getScreenSize(getContext());
        return size.getWidth() > size.getHeight() ? SettingSaver.MANUAL_PANEL_LANDSCAPE : SettingSaver.MANUAL_PANEL_PORTRAIT;
    }

    // 等窗口接收新尺寸后再贴边，让触摸坐标与屏幕上的细条同步。
    private void alignToEdge(boolean leftEdge) {
        String tag = PlayFloatView.class.getName();
        if (!isAttachedToWindow() || FloatWindow.getView(tag) != this) return;
        Point pos = FloatWindow.getLocation(tag);
        if (pos == null) return;
        int side = SettingSaver.MANUAL_PANEL_SIDE.get();
        if (side != 0) leftEdge = side == 1;
        Size size = DisplayUtil.getScreenSize(getContext());
        pos.x = leftEdge ? -size.getWidth() : 0;
        if (SettingSaver.MANUAL_PANEL_CUSTOM.get()) {
            pos.y = safeTop() + Math.round(travel() * positionSetting().get() / 100f) - size.getHeight() / 2;
        } else if (customGesture()) {
            pos.y = SettingSaver.MANUAL_PLAY_VIEW_POS.get().y;
        }
        FloatWindow.setLocation(tag, EAnchor.TOP_LEFT, EAnchor.CENTER_RIGHT, pos);
        applyDockShape(leftEdge, false);
    }

    @Override
    public void show() {
        Point pos = SettingSaver.MANUAL_PLAY_VIEW_POS.get();
        FloatWindow.with(MainApplication.getInstance().getService())
                .setTag(PlayFloatView.class.getName())
                .setLayout(this)
                .setDockSide(FloatDockSide.HORIZONTAL)
                .setAnchor(EAnchor.TOP_LEFT)
                .setLocation(EAnchor.CENTER_RIGHT, pos.x, pos.y)
                .setCallback(new PlayFloatCallback())
                .setSpecial(true)
                .setHideByScreenshot(SettingSaver.MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT.get())
                .show();
    }

    @Override
    public void dismiss() {
        removeCallbacks(collapse);
        // 先停掉延时任务，避免窗口关闭后回调仍在跑
        handler.removeCallbacksAndMessages(null);
        FloatWindow.dismiss(PlayFloatView.class.getName());
    }

    public void hide(int hideType) {
        switch (hideType) {
            case 1 -> {
                TaskInfoSummary.PackageActivity packageActivity = TaskInfoSummary.getInstance().getPackageActivity();
                if (packageActivity != null) HIDE_PACKAGE = packageActivity.packageName();
                dismiss();
            }
            case 2 -> {
                HIDE_TIME = System.currentTimeMillis() + 3 * 50 * 1000;
                dismiss();
            }

            case 3 -> {
                removeCallbacks(collapse);
                new PlayFloatHideChoiceView(getContext(), this::hide) {
                    @Override protected void onDetachedFromWindow() {
                        super.onDetachedFromWindow();
                        if (PlayFloatView.this.isAttachedToWindow()) PlayFloatView.this.post(PlayFloatView.this::scheduleCollapse);
                    }
                }.show();
            }

            default -> dismiss();
        }
    }

    private void playHide(boolean hide) {
        handler.removeCallbacksAndMessages(null);
        if (hide) {
            if (runningTaskCount == 0 && SettingSaver.MANUAL_PLAY_VIEW_NOT_USED_FADE.get()) {
                handler.postDelayed(() -> {
                    int alpha = SettingSaver.MANUAL_PLAY_VIEW_NOT_USED_FADE_LEVEL.get();
                    animate().alpha(alpha / 100f);
                    NOT_PLAY_HIDE = true;
                }, 10000);
            }
        } else {
            post(() -> animate().alpha(1f));
            NOT_PLAY_HIDE = false;
        }
    }

    @Override
    public void onStart(TaskRunnable runnable) {
        StartAction startAction = runnable.getStartAction();
        if (startAction instanceof ManualStartAction manualStartAction) {
            if (!manualStartAction.isSingleShow()) {
                runningTaskCount++;
                refreshPlayButton();
            }
        }

        handler.removeCallbacksAndMessages(null);
        post(() -> animate().alpha(1f));
        NOT_PLAY_HIDE = false;
    }

    @Override
    public void onFinish(TaskRunnable runnable) {
        StartAction startAction = runnable.getStartAction();
        if (startAction instanceof ManualStartAction manualStartAction) {
            if (!manualStartAction.isSingleShow()) {
                runningTaskCount--;
                refreshPlayButton();
            }
        }

        playHide(true);
    }

    private static class PlayFloatCallback extends FloatBaseCallback {

        @Override
        public void onShow(String tag) {

        }

        @Override
        public void onDismiss() {

        }

        @Override
        public void onDrag() {
            super.onDrag();
            View view = FloatWindow.getView(PlayFloatView.class.getName());
            if (view instanceof PlayFloatView playFloatView) {
                playFloatView.refreshCorner(true);
                playFloatView.handler.removeCallbacksAndMessages(null);
                playFloatView.playHide(false);
            }
        }

        @Override
        public void onDragEnd() {
            super.onDragEnd();
            FloatWindowHelper helper = FloatWindow.getHelper(PlayFloatView.class.getName());
            if (helper != null) {
                Point point = helper.getRelativePoint();
                SettingSaver.MANUAL_PLAY_VIEW_POS.set(point);
            }

            View view = FloatWindow.getView(PlayFloatView.class.getName());
            if (view instanceof PlayFloatView playFloatView) {
                playFloatView.refreshExpand(SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.get());
                playFloatView.refreshCorner(false);
                playFloatView.playHide(true);
            }
        }

        @Override
        public void onRotate() {
            super.onRotate();
            View view = FloatWindow.getView(PlayFloatView.class.getName());
            if (view instanceof PlayFloatView playFloatView) {
                playFloatView.postDelayed(() -> playFloatView.alignToEdge(playFloatView.inLeft()), 200);
            }
        }
    }
}
