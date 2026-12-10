package top.bogey.touch_tool.ui.blueprint;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ComposePathEffect;
import android.graphics.CornerPathEffect;
import android.graphics.DashPathEffect;
import android.graphics.LightingColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.Trace;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.ShowTextAction;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.save.SavedCardGroup;
import top.bogey.touch_tool.bean.save.SavedGroupSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaveListener;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.save.variable.VariableSaveListener;
import top.bogey.touch_tool.bean.save.variable.VariableSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.card.CardDragMath;
import top.bogey.touch_tool.ui.blueprint.card.ShowTextActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinCachedView;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionByPinDialog;
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionDialog;
import top.bogey.touch_tool.ui.blueprint.undo.AddCardsCommand;
import top.bogey.touch_tool.ui.blueprint.undo.ArrangeCommand;
import top.bogey.touch_tool.ui.blueprint.undo.BlueprintUndoManager;
import top.bogey.touch_tool.ui.blueprint.undo.LinkCommand;
import top.bogey.touch_tool.ui.blueprint.undo.MoveCardsCommand;
import top.bogey.touch_tool.ui.blueprint.undo.PinAddRemoveCommand;
import top.bogey.touch_tool.ui.blueprint.undo.PinLinkSnapshot;
import top.bogey.touch_tool.ui.blueprint.undo.PinReorderCommand;
import top.bogey.touch_tool.ui.blueprint.undo.PinValueCommand;
import top.bogey.touch_tool.ui.blueprint.undo.PropertyCommand;
import top.bogey.touch_tool.ui.blueprint.undo.RemoveCardsCommand;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.PngStreamWriter;

public class CardLayoutView extends FrameLayout implements TaskSaveListener, VariableSaveListener {
    public static final int GRID_DP_SIZE = 12;

    public enum TouchState {
        TOUCH_NONE,
        TOUCH_BACKGROUND,
        TOUCH_CARD,
        TOUCH_PIN,

        TOUCH_SCALE,
        TOUCH_SELECT_AREA,

        TOUCH_DRAG_BACKGROUND,
        TOUCH_DRAG_CARD,
        TOUCH_DRAG_PIN,
        TOUCH_DRAG_LINK
    }

    private static final long LONG_TOUCH_TIME = 300L;

    public interface OnScaleChangedListener {
        void onScaleChanged(float scale);
    }

    private OnScaleChangedListener scaleChangedListener;

    // 卡片组暂存：每组是一批动作 id，只存内存不落盘
    private final List<SavedCardGroup> savedCardGroups = new ArrayList<>();
    // 框选等批量改选中时先跳过工具栏刷新
    private boolean batchSelecting = false;
    private final List<ActionCard> savedGroupHighlightCards = new ArrayList<>();
    private int highlightedGroup = -1;
    private boolean savedGroupPanelOpen = false;
    private Runnable onCanvasTouchListener;
    private View savedGroupPanel;
    private ViewGroup savedGroupListBox;
    private View savedGroupButton;
    // 顶栏入口：有暂存组时常驻，用来在没有选中卡片时也能打开面板
    private View savedGroupBarButton;
    private final java.util.Map<android.view.View, com.google.android.material.badge.BadgeDrawable> savedGroupBadges = new java.util.LinkedHashMap<>();

    // 连线跳转：记住跳转前的视图位置，供「跳回」还原
    private PinView focusLinkPin;
    private PinView focusLinkOpposite;
    private View jumpBackButton;
    private boolean searchActive = false;
    private boolean hasSavedOffset = false;
    private float savedOffsetX;
    private float savedOffsetY;

    private final Handler longTouchHandler;
    private final Handler doubleTouchHandler;

    private final float gridSize;
    private final Paint gridPaint;
    private final Paint linkPaint;

    private final ScaleGestureDetector detector;

    private TouchState touchState = TouchState.TOUCH_NONE;
    final Set<ActionCard> selectedCards = new HashSet<>();
    private ActionCard touchedCard;
    // 按下时命中的卡片（onInterceptTouchEvent 只在 DOWN 重算，MOVE 复用）
    private ActionCard interceptCard;

    private final Map<String, String> selectedLinks = new HashMap<>();
    private PinView touchedPin;
    private PinView lastTouchedPin;
    private PinView dragOnPin;

    private RectF selectArea = new RectF();
    private SelectActionDialog actionDialog = null;

    private ViewGroup cacheBox = null;
    private RectF cacheBoxArea = new RectF();
    private final List<CachedPin> cachedPins = new ArrayList<>();

    private float startX, startY, realStartX, realStartY;
    private float lastX, lastY;
    // 拖卡跟手换算：整格位移 + 不足一格的视觉余量（按屏幕像素折算，见 CardDragMath）
    private final CardDragMath.Tracker dragTracker = new CardDragMath.Tracker();
    private boolean movingTouch = false;

    private float offsetX, offsetY, scale;
    // 布局信息按 taskId 键控：修复「recycle 后重新 parse 出新实例身份 → 丢布局信息 + 强引用泄漏」
    private final Map<String, TaskEditLayoutInfo> layoutInfoMap = new HashMap<>();
    // 会话缓存场景：taskId → 已物化卡片，上限 3，返回上层任务时复用
    private final Map<String, CardScene> sceneCache = new LinkedHashMap<>();
    // 会话缓存按「缓存卡片总数」封顶：一个 3000 卡任务物化窗口就 ~260 张（约 100MB），
    // 按任务个数留 3 个会在切几次大任务后把 512MB 堆吃满（已实测 OOM）。
    // 窗口虚拟化之后单窗只有几十张，这里再压到 60 张，缓存只对「小任务来回切」有意义
    private static final int MAX_SCENE_CARDS = 60;
    // 当前是否为恢复的缓存场景（未经 CardLoader 物化）
    private boolean restored = false;

    private final Map<String, ActionCard> cards = new HashMap<>();
    private Task task;

    // 视口虚拟化（大任务）：只物化视口附近卡片，远屏卡片按需重建，避免几十万 View 撑爆堆。
    // 普通任务（<= 阈值）仍全量物化，行为与旧版一致。
    private List<Action> allActions = new ArrayList<>();    // 全量动作快照，供按需物化
    private final Map<String, Action> actionById = new HashMap<>();   // id → 动作，队列刷新不再回扫全表
    private boolean virtualize = false;
    // 虚拟化按需物化队列：元素就是 Action，入队/出队与判重都是 O(1)
    private final java.util.ArrayDeque<Action> materializeQueue = new java.util.ArrayDeque<>();
    private final Set<String> queuedIds = new HashSet<>();
    private boolean materializeScheduled = false;
    // 物化窗口（内容坐标）：按当前视口外扩半屏，视口没变就不重算
    private final RectF windowAreaContent = new RectF();
    private final RectF viewportTmp = new RectF();           // 视口（内容坐标），供加载排序复用
    private final Set<String> windowKeepIds = new HashSet<>();   // 窗口内动作 id，复用避免每次 new
    private final List<String> windowPrefetchIds = new ArrayList<>(); // 视口外、窗口内的预取候选
    private final RectF windowTmpRect = new RectF();        // 动作矩形临时量（窗口判定/缺口检查复用）
    private boolean shadowRestoreScheduled = false;         // 阴影恢复已排到下一帧
    private final RectF lastRefreshVp = new RectF();        // 上次刷新窗口时的视口，用于去重
    private boolean panUpdateScheduled = false;             // 平移/缩放/边缘滚动的卡片更新合并到下一帧
    // 平移方向预取：临时态期间按当前偏移补建进入窗口的卡片，长距离滑动不再只有线没有卡
    private static final long PAN_PREFETCH_INTERVAL_MS = 100L;
    private static final int PAN_PREFETCH_BATCH = 2;
    private long lastPanPrefetchMs = 0;
    private final RectF lastPanPrefetchVp = new RectF();
    // 相机临时态：手势/动画期间只改 offset、不搬子 View（dispatchDraw 整体 translate），一次临时态一对
    // begin/commit；期间卡片坐标就是提交时的基准，谁也不能再 updateCardsPos，否则平移量会被叠两次
    private boolean cameraTransient = false;
    private float cameraBaseOffsetX, cameraBaseOffsetY;     // 临时态起点，画布平移量 = 当前偏移 - 基线
    private ValueAnimator offsetAnimator;                   // 当前平移动画，用于打断上一次
    // 连线场景：内容坐标 + 场景索引 + 同色合并；只在成员变化时重建（见 LinkScene）
    private final LinkScene linkScene = new LinkScene();
    // 绘制阶段复用的内容坐标视口，避免每帧 new RectF
    private final RectF linkViewport = new RectF();
    private final PointF linkStartTmp = new PointF();
    private final PointF linkEndTmp = new PointF();
    // 框选/选中虚框：区域与 PathEffect 都复用，只在缩放变化时按新网格重建
    private final RectF selectLinkArea = new RectF();
    private DashPathEffect selectDashEffect;
    private CornerPathEffect selectCornerEffect;
    private ComposePathEffect selectPathEffect;
    private float selectEffectGridSize = -1f;
    // 绘制路径里用到的颜色只解析一次：主题/动态色变化随 View 重建
    private final int colorPrimaryInverse;
    private final int colorPrimaryVariant;
    // 导出截图时不做连线裁剪，视口给一个足够大的范围
    private static final float CAPTURE_VIEWPORT = 1_000_000f;
    private boolean capturing = false;
    private final RectF hotCardArea = new RectF();          // 平移路径复用，避免每卡每帧 new RectF
    private final RectF hotWindowArea = new RectF();
    private final RectF hitCardArea = new RectF();          // 点选命中的卡片区域，别和 hotCardArea 抢
    // 连线圆角半径用内容单位（= 网格），缩放只改画布矩阵，因此建一次就够
    private CornerPathEffect linkCornerEffect;
    // 拖拽临时线画在屏幕坐标里，圆角要用缩放后的半径，随缩放重建
    private CornerPathEffect dragCornerEffect;
    private float dragCornerGridSize = -1f;

    // 网格批绘制缓冲：细线/粗线/中心线各一组 float[]，一次 drawLines 画完，避免每帧逐线 drawLine
    private float[] gridThinLines = new float[0];
    private float[] gridBigLines = new float[0];
    private float[] gridCenterLines = new float[0];

    // 拖动中的边缘自动滚动：指针停在边缘带里时按帧推画布，替代「每个 MOVE 事件固定 20px」的事件级滚动
    private final Runnable edgeScrollRunnable = this::edgeScrollTick;
    private boolean edgeScrollScheduled = false;
    private float touchX, touchY;                           // 最近一次触摸位置（屏幕坐标，边缘滚动按它算速度）

    // 按下态高亮：按下瞬间记下命中的卡片/针脚热区，抬起或开始拖动时清除
    private ActionCard pressedCard;
    private PinView pressedPin;
    private final RectF pressedCardArea = new RectF();
    private final RectF pressedPinArea = new RectF();
    private final Paint pressedCardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pressedPinPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    // 选中卡片连线的加亮滤镜：每帧 new 一次是白分支分配
    private final LightingColorFilter selectedLinkFilter;

    private boolean editable = true;

    // 撤销/重做：会话级历史由 BlueprintView 持有并注入，切任务时清空
    private BlueprintUndoManager undoManager;

    // 卡片拖动起点：进入 TOUCH_DRAG_CARD 时记录，抬手指时对比
    private Map<String, Point> dragStartPositions;
    // 长按针脚拽线时清空前的连线快照；抬手指/取消时与当前状态对比后记一条命令
    private Map<String, Map<String, String>> pendingLinkBefore;

    private boolean loaded = false;

    // 加载耗时打点：setTask 记录起点，onAllLoaded 记录终点（压测用）
    private long loadStartNanos = 0;
    private boolean windowFillLogged = false;

    // 单卡物化工厂（Constructor 缓存），加载状态机只经它建卡
    private final CardFactory factory = new CardFactory();
    // 加载状态机：令牌/取消 + 帧预算 + 视口优先 + whenLoaded（唯一事实来源）
    private final CardLoader loader = new CardLoader(new CardLoader.Host() {
        @Override public Task getTask() { return task; }
        // 加载阶段建卡一律懒建值控件：先出卡片骨架，进入可见区再补 widget
        @Override public ActionCard createCard(Action action) { return obtainCard(action, true); }
        @Override public void attachCards(List<ActionCard> batch) { attachBatch(batch); }
        @Override public void onAllLoaded() {
            if (task == null) return;
            long ms = (System.nanoTime() - loadStartNanos) / 1_000_000;
            android.util.Log.d("BlueprintPerf", "load " + task.getTitle() + ": " + ms + " ms, cards=" + cards.size());
            // 校验推迟到首帧之后：它要对每张可见卡跑一遍动作校验并改写错误条
            postDelayed(CardLayoutView.this::checkCards, 300);
            invalidate();
            refreshMaterializedWindow();            // 首批就绪后按视口收紧窗口
        }
        @Override public RectF viewportInContent() {
            if (getWidth() <= 0 || getHeight() <= 0) return null;
            // 复用成员矩形：返回的只是给排序读取的临时值，调用方不得持有
            viewportTmp.set(-offsetX, -offsetY, getWidth() - offsetX, getHeight() - offsetY);
            return viewportTmp;
        }
        @Override public float scaleGridSize() { return getScaleGridSize(); }
        @Override public boolean isViewLaidOut() { return getWidth() > 0 && getHeight() > 0; }
        @Override public boolean isDetached() { return detached; }
        @Override public int materializedCount() { return cards.size(); }
        @Override public boolean canMaterialize(String actionId) {
            return actionById.containsKey(actionId) && !cards.containsKey(actionId);
        }
    });
    private boolean detached = false;

    // checkCards/syncCards 的 debounce 标记：连续 save 只跑一次
    private boolean checkCardsPending = false;
    private boolean syncCardsPending = false;
    // 进入视口后补校验的卡片：按批合并，错误 Toast 只弹一次
    private final Set<ActionCard> checkPendingCards = new HashSet<>();
    private boolean checkPendingScheduled = false;

    public CardLayoutView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);

        setSaveEnabled(false);
        setSaveFromParentEnabled(false);

        longTouchHandler = new Handler(Looper.getMainLooper());
        doubleTouchHandler = new Handler(Looper.getMainLooper());

        gridSize = DisplayUtil.dp2px(context, GRID_DP_SIZE);

        colorPrimaryVariant = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorPrimaryVariant);
        colorPrimaryInverse = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorPrimaryInverse);

        gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        gridPaint.setStrokeWidth(1);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setColor(colorPrimaryVariant);
        gridPaint.setAlpha(BlueprintGrid.BASE_ALPHA);

        linkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        linkPaint.setStyle(Paint.Style.STROKE);
        linkPaint.setStrokeCap(Paint.Cap.ROUND);
        linkPaint.setStrokeJoin(Paint.Join.ROUND);

        // 按下态高亮：卡片一层淡色，针脚热区再深一点，抬手即消失
        pressedCardPaint.setStyle(Paint.Style.FILL);
        pressedCardPaint.setColor(DisplayUtil.getAttrColor(context, androidx.appcompat.R.attr.colorPrimary));
        pressedCardPaint.setAlpha(0x14);
        pressedPinPaint.setStyle(Paint.Style.FILL);
        pressedPinPaint.setColor(DisplayUtil.getAttrColor(context, androidx.appcompat.R.attr.colorPrimary));
        pressedPinPaint.setAlpha(0x40);

        selectedLinkFilter = new LightingColorFilter(getResources().getColor(R.color.SelectedPinMul, null), getResources().getColor(R.color.SelectedPinAdd, null));

        detector = new ScaleGestureDetector(context, new ScaleGestureDetector.OnScaleGestureListener() {
            @Override
            public boolean onScale(@NonNull ScaleGestureDetector detector) {
                float oldScale = scale;
                float newScale = BlueprintCamera.clampScale(scale * detector.getScaleFactor());
                if (newScale == oldScale) return true;      // 已经到缩放边界，不必白刷一帧

                // 以两指中点为锚点缩放：锚点下的内容保持不动
                offsetX = BlueprintCamera.anchoredOffset(offsetX, detector.getFocusX(), oldScale, newScale);
                offsetY = BlueprintCamera.anchoredOffset(offsetY, detector.getFocusY(), oldScale, newScale);
                scale = newScale;

                if (scaleChangedListener != null) scaleChangedListener.onScaleChanged(scale);
                // 缩放必须当帧落到实处：连线/网格用新 scale、卡片还是旧坐标的话，
                // 一帧之内两套几何并存，画面就是闪的（拖到下一帧合并重排只适合边缘滚动）
                updateCardsPos();
                invalidate();
                return true;
            }

            @Override
            public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
                // 缩放接管前必须收尾：临时态（背景拖拽/平移动画）若还留着，缩放会把平移量在卡片上叠两次
                settleTouchForScale();
                commitCameraTransient();
                touchState = TouchState.TOUCH_SCALE;
                return true;
            }

            @Override
            public void onScaleEnd(@NonNull ScaleGestureDetector detector) {
                touchState = TouchState.TOUCH_NONE;
                loader.reorderRemaining();              // 缩放结束重排未物化队列
                refreshMaterializedWindow();            // 虚拟化：按新视口重算窗口
                logViewportGaps("scale");               // 缩放后视口里不该出现「有动作没卡片」
            }
        });
        // 单手快速缩放：框架的 quick scale（双击后按住上下拖）已能完成，
        // 不再另写一套 GestureDetector——它与 ScaleGestureDetector 抢事件反而容易互相打断
        detector.setQuickScaleEnabled(true);

        TaskSaver.getInstance().addListener(this);
        VariableSaver.getInstance().addListener(this);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        LIVE_VIEWS.put(this, Boolean.TRUE);
    }

    @Override
    protected void onDetachedFromWindow() {
        detached = true;
        cancelEdgeScroll();
        LIVE_VIEWS.remove(this);
        loader.cancel();                                    // 取消在途批次
        super.onDetachedFromWindow();
        TaskSaver.getInstance().removeListener(this);
        VariableSaver.getInstance().removeListener(this);
    }

    // 视图销毁时主动断开所有卡片引用：卡片注册在 Action 上，这棵树一旦被别的对象（Fragment 字段、
    // 导航缓存、静态监听）留住，一窗卡片（数百个 View）会整批存活，切几次大任务就能把 512MB 堆吃满
    public void releaseAllCards() {
        loader.cancel();
        stopOffsetAnimation();                              // 先摘监听再取消，别在销毁路径上补画卡片
        cancelEdgeScroll();
        cameraTransient = false;
        capturing = false;
        pressedCard = null;
        pressedPin = null;
        for (ActionCard card : cards.values()) {
            if (card == null) continue;
            removeView(card);
        }
        cards.clear();
        sceneCache.clear();
        clearCardPool();
        ActionCard.clearMeasureCache();
        clearMaterializeQueue();
        linkScene.clear();
        pendingReposition.clear();
        checkPendingCards.clear();
        selectedCards.clear();
    }

    // 存活实例登记：系统内存紧张时由 MainApplication 统一回调，释放离屏卡片
    private static final java.util.Map<CardLayoutView, Boolean> LIVE_VIEWS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public static void trimAll() {
        for (CardLayoutView view : new ArrayList<>(LIVE_VIEWS.keySet())) {
            if (view != null) view.releaseOffscreenCards();
        }
    }

    // 释放视口外卡片（虚拟化会按需重建），并清掉会话缓存与连线缓存；执行大任务前也会调用来腾堆
    public void releaseOffscreenCards() {
        if (cards.isEmpty()) return;
        List<String> removes = new ArrayList<>();
        for (Map.Entry<String, ActionCard> entry : cards.entrySet()) {
            ActionCard card = entry.getValue();
            if (card != null && !card.isNeedDraw()) removes.add(entry.getKey());
        }
        for (String id : removes) {
            ActionCard card = cards.remove(id);
            if (card != null) removeView(card);
        }
        sceneCache.clear();
        linkScene.markDirty();
        if (!removes.isEmpty()) {
            android.util.Log.d("BlueprintPerf", "trim offscreen removed=" + removes.size() + " left=" + cards.size());
        }
    }

    public float getScaleValue() {
        return scale;
    }

    // 以视图中心为锚点缩放，供缩放条调用
    public void setScaleValue(float value) {
        float newScale = BlueprintCamera.clampScale(value);
        if (newScale == scale) return;
        // 缩放条是相机的另一个写者：先把在途的平移/动画收尾，否则平移量会被叠加两次
        stopOffsetAnimation();
        commitCameraTransient();
        offsetX = BlueprintCamera.anchoredOffset(offsetX, getWidth() / 2f, scale, newScale);
        offsetY = BlueprintCamera.anchoredOffset(offsetY, getHeight() / 2f, scale, newScale);
        scale = newScale;
        if (scaleChangedListener != null) scaleChangedListener.onScaleChanged(scale);
        // 缩到很低时切 LOD：卡片视图全部回收，改画代理；放大回来再物化
        if (updateLodMode()) return;
        // 与手势缩放一致：缩放条改完当帧就落到卡片上，否则连线和卡片会差一帧
        updateCardsPos();
        invalidate();
    }

    public void setOnScaleChangedListener(OnScaleChangedListener listener) {
        scaleChangedListener = listener;
        if (listener != null) listener.onScaleChanged(scale);
    }

    // 跳到指定方向上最远的卡片：0 左、1 上、2 右、3 下
    // 按屏幕比例平移画布
    public void panBy(float dx, float dy) {
        animateOffsetTo(offsetX + dx, offsetY + dy);
    }
    // 平移到某个方向的边界（不改变选中）
    public void panToEdge(int direction) {
        float halfWidth = getWidth() / 2f;
        float halfHeight = getHeight() / 2f;
        float dx = direction == 0 ? halfWidth : direction == 2 ? -halfWidth : 0;
        float dy = direction == 1 ? halfHeight : direction == 3 ? -halfHeight : 0;
        panBy(dx, dy);
    }
    public void jumpToEdge(int direction) {
        jumpToEdge(direction, false);
    }

    // forceSelect=true 时无论当前有无选中，都把目标卡片设为唯一选中（方向盘切换卡片用）
    public void jumpToEdge(int direction, boolean forceSelect) {
        if (cards.isEmpty()) return;

        ActionCard target = null;
        int edgeValue = 0;
        for (ActionCard card : cards.values()) {
            Point pos = card.getAction().getPos();
            if (pos == null) continue;
            int value = (direction == 0 || direction == 2) ? pos.x : pos.y;
            if (target == null || ((direction == 0 || direction == 1) ? value < edgeValue : value > edgeValue)) {
                target = card;
                edgeValue = value;
            }
        }
        if (target == null) return;

        Point pos = target.getAction().getPos();
        float grid = getScaleGridSize();
        if (direction == 0 || direction == 2) {
            animateOffsetTo(-pos.x * grid + (getWidth() - target.getWidth() * scale) / 2f, offsetY);
        } else {
            animateOffsetTo(offsetX, -pos.y * grid + (getHeight() - target.getHeight() * scale) / 3f);
        }

        if (forceSelect || selectedCards.isEmpty()) {
            cleanSelectedCards();
            addSelectedCard(target);
        }
        target.bringToFront();
    }

    private void animateOffsetTo(float toX, float toY) {
        animateOffsetTo(toX, toY, null);
    }

    private void animateOffsetTo(float toX, float toY, Runnable endAction) {
        // 连续点击方向盘会叠加多个动画：先停掉上一个，避免偏移互相打架、收尾重复执行
        stopOffsetAnimation();
        // 上一段手势若还没收尾，先落到卡片上，动画的基线才不会串味
        commitCameraTransient();

        float fromX = offsetX;
        float fromY = offsetY;

        // 动画期间同样只平移画布，不动子 View；结束后一次性把偏移落到卡片上
        beginCameraTransient();

        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        offsetAnimator = animator;
        animator.addUpdateListener(a -> {
            float fraction = (float) a.getAnimatedValue();
            offsetX = fromX + (toX - fromX) * fraction;
            offsetY = fromY + (toY - fromY) * fraction;
            invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animation != offsetAnimator) return;   // 已被新动画替换
                offsetAnimator = null;
                commitCameraTransient();                   // 把最终偏移一次性写进卡片并重建缓存
                if (endAction != null) endAction.run();
            }
        });
        animator.start();
    }

    // ===== 卡片组暂存 =====

    public void initSavedGroupViews(View panel, ViewGroup listBox, View button) {
        savedGroupPanel = panel;
        savedGroupListBox = listBox;
        savedGroupButton = button;
        button.setOnClickListener(v -> onSavedGroupButtonClick());
        // 长按清空全部暂存组，先确认，避免误触把整组配置清掉
        button.setOnLongClickListener(v -> {
            confirmClearSavedGroups();
            return true;
        });
        refreshSavedGroupViews();
    }

    // 清空全部暂存组：先弹确认框
    private void confirmClearSavedGroups() {
        if (savedCardGroups.isEmpty()) return;
        if (isSavedGroupAddMode()) return;
        new MaterialAlertDialogBuilder(getContext())
                .setTitle(R.string.blueprint_saved_group_clear)
                .setMessage(R.string.blueprint_saved_group_clear_confirm)
                .setPositiveButton(R.string.remove_task, (dialog, which) -> {
                    savedCardGroups.clear();
                    highlightedGroup = -1;
                    savedGroupPanelOpen = false;
                    clearSavedGroupHighlight();
                    saveSavedGroups();
                    refreshSavedGroupViews();
                    Toast.makeText(getContext(), R.string.blueprint_saved_group_cleared, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // 顶栏常驻入口：只要存在暂存组就显示，没有选中卡片时也能打开面板
    // 暂存组数量角标：画进按钮图标右上角，不占宽度也不会被裁切
    public void addSavedGroupBadge(android.view.View anchor) {
        if (anchor == null) return;
        savedGroupBadges.put(anchor, null);
        refreshSavedGroupViews();
    }

    private void updateSavedGroupBadges(boolean empty) {
        for (java.util.Map.Entry<android.view.View, com.google.android.material.badge.BadgeDrawable> entry : savedGroupBadges.entrySet()) {
            android.view.View anchor = entry.getKey();
            if (!(anchor instanceof com.google.android.material.button.MaterialButton button)) continue;
            if (!(button.getIcon() instanceof BadgeIconDrawable)) {
                android.graphics.drawable.Drawable icon = button.getIcon();
                if (icon == null) continue;
                // 与工具栏其它图标同色：直接设 iconTint，绘制时按动态主色着色
                button.setIconTint(android.content.res.ColorStateList.valueOf(
                        DisplayUtil.getAttrColor(button.getContext(), androidx.appcompat.R.attr.colorPrimary)));
                BadgeIconDrawable badgeIcon = new BadgeIconDrawable(button.getContext(), icon);
                badgeIcon.setCount(empty ? 0 : savedCardGroups.size());
                button.setIcon(badgeIcon);
            } else {
                ((BadgeIconDrawable) button.getIcon()).setCount(empty ? 0 : savedCardGroups.size());
            }
        }
    }
    // 画布按下回调：用于收起其它浮动面板（如复制组面板）
    public void setOnCanvasTouchListener(Runnable listener) {
        onCanvasTouchListener = listener;
    }

    public void setSavedGroupBarButton(View button) {
        savedGroupBarButton = button;
        button.setOnClickListener(v -> {
            if (savedCardGroups.isEmpty()) return;
            savedGroupPanelOpen = !savedGroupPanelOpen;
            refreshSavedGroupViews();
        });
        // 与选中工具栏里的暂存按钮一致：长按可清空
        button.setOnLongClickListener(v -> {
            confirmClearSavedGroups();
            return true;
        });
        refreshSavedGroupViews();
    }

    private Set<String> currentSelectionIds() {
        Set<String> ids = new HashSet<>();
        for (ActionCard card : selectedCards) {
            if (card != null && card.getAction() != null) ids.add(card.getAction().getId());
        }
        return ids;
    }

    private boolean isSavedGroupAddMode() {
        Set<String> ids = currentSelectionIds();
        if (ids.isEmpty()) return false;
        for (SavedCardGroup group : savedCardGroups) {
            if (group.getIds().containsAll(ids)) return false;
        }
        return true;
    }

    private void onSavedGroupButtonClick() {
        if (isSavedGroupAddMode()) {
            Set<String> ids = currentSelectionIds();
            savedCardGroups.add(new SavedCardGroup(buildDefaultGroupName(ids), ids));
            highlightedGroup = savedCardGroups.size() - 1;
            savedGroupPanelOpen = true;
            saveSavedGroups();
        } else {
            savedGroupPanelOpen = !savedGroupPanelOpen;
        }
        refreshSavedGroupViews();
    }

    // 新建组默认用卡片备注命名；都没有备注时用卡片名
    private String buildDefaultGroupName(Set<String> ids) {
        List<ActionCard> groupCards = new ArrayList<>();
        for (String id : ids) {
            ActionCard card = cards.get(id);
            if (card != null) groupCards.add(card);
        }
        // 按位置排序，保证「第一张」每次都是同一张
        groupCards.sort((o1, o2) -> {
            Point p1 = o1.getAction().getPos();
            Point p2 = o2.getAction().getPos();
            int byY = Integer.compare(p1.y, p2.y);
            return byY != 0 ? byY : Integer.compare(p1.x, p2.x);
        });

        for (ActionCard card : groupCards) {
            String description = card.getAction().getDescription();
            if (description != null && !description.trim().isEmpty()) return trimGroupName(description);
        }
        if (!groupCards.isEmpty()) return trimGroupName(groupCards.get(0).getAction().getTitle());
        return "";
    }

    private String trimGroupName(String name) {
        if (name == null) return "";
        String result = name.trim().replace('\n', ' ');
        return result.length() > 16 ? result.substring(0, 16) + "…" : result;
    }

    // 组内容变化后写回本地，切换任务或重启后仍能恢复
    private void saveSavedGroups() {
        if (task == null) return;
        SavedGroupSaver.getInstance().saveGroups(task.getId(), savedCardGroups);
    }

    private List<ActionCard> resolveSavedGroup(int index) {
        List<ActionCard> result = new ArrayList<>();
        if (index >= 0 && index < savedCardGroups.size()) {
            for (String id : savedCardGroups.get(index).getIds()) {
                ActionCard card = cards.get(id);
                if (card != null) result.add(card);
            }
        }
        return result;
    }

    private void clearSavedGroupHighlight() {
        for (ActionCard card : savedGroupHighlightCards) {
            if (card != null) {
                card.setSavedGroupHighlight(false);
                if (selectedCards.contains(card)) card.setSelected(true);
            }
        }
        savedGroupHighlightCards.clear();
    }

    private void applySavedGroupHighlight(List<ActionCard> groupCards) {
        clearSavedGroupHighlight();
        if (groupCards.isEmpty()) return;
        for (ActionCard card : groupCards) {
            if (card != null && card.getAction() != null && cards.get(card.getAction().getId()) == card) {
                card.setSavedGroupHighlight(true);
                savedGroupHighlightCards.add(card);
            }
        }
    }

    public boolean focusSavedGroup(int index) {
        List<ActionCard> groupCards = resolveSavedGroup(index);
        if (groupCards.isEmpty()) return false;
        highlightedGroup = index;
        // 跳转的同时把组内卡片选中，方便接着拖动或复制
        cleanSelectedCards();
        for (ActionCard card : groupCards) addSelectedCard(card);
        RectF area = calculateCardsArea(groupCards);
        animateOffsetTo(getWidth() / 2f - area.centerX(), getHeight() / 2f - area.centerY(),
                () -> applySavedGroupHighlight(groupCards));
        invalidate();
        refreshSavedGroupViews();
        return true;
    }

    public void moveSavedGroupToViewCenter(int index) {
        List<ActionCard> groupCards = resolveSavedGroup(index);
        if (groupCards.isEmpty()) return;
        highlightedGroup = index;
        if (!moveCardsToViewCenter(groupCards)) {
            Toast.makeText(getContext(), R.string.blueprint_move_selected_here_noop, Toast.LENGTH_SHORT).show();
        }
        applySavedGroupHighlight(groupCards);
        refreshSavedGroupViews();
    }

    public void removeSavedGroup(int index) {
        if (index < 0 || index >= savedCardGroups.size()) return;
        savedCardGroups.remove(index);
        if (savedCardGroups.isEmpty()) {
            highlightedGroup = -1;
            savedGroupPanelOpen = false;
            clearSavedGroupHighlight();
        } else if (highlightedGroup == index) {
            highlightedGroup = -1;
            clearSavedGroupHighlight();
        } else if (highlightedGroup > index) {
            highlightedGroup--;
            applySavedGroupHighlight(resolveSavedGroup(highlightedGroup));
        }
        saveSavedGroups();
        refreshSavedGroupViews();
    }

    private void refreshSavedGroupViews() {
        if (savedGroupPanel == null || savedGroupListBox == null || savedGroupButton == null) return;

        boolean addMode = isSavedGroupAddMode();
        boolean empty = savedCardGroups.isEmpty();
        // 按钮本身挂在底部工具栏里，只切换它自己的可见性，不能动整个按钮组
        savedGroupButton.setVisibility(!empty || addMode ? View.VISIBLE : View.GONE);
        updateSavedGroupBadges(empty);
        if (savedGroupBarButton != null) savedGroupBarButton.setVisibility(empty ? View.GONE : View.VISIBLE);

        if (savedGroupButton instanceof MaterialButton button) {
            button.setIconResource(addMode ? R.drawable.icon_radio_button_unchecked : R.drawable.icon_radio_button_checked);
        }

        boolean open = savedGroupPanelOpen && !empty;
        setSavedGroupPanelOpen(open);
        if (!open) return;

        int rowHeight = (int) DisplayUtil.dp2px(getContext(), 36);
        int padding = (int) DisplayUtil.dp2px(getContext(), 8);
        ViewGroup.LayoutParams params = savedGroupPanel.getLayoutParams();
        if (params != null) {
            params.height = Math.min(rowHeight * 4 + padding, savedCardGroups.size() * rowHeight + padding);
            savedGroupPanel.requestLayout();
        }

        savedGroupListBox.removeAllViews();
        int buttonSize = (int) DisplayUtil.dp2px(getContext(), 32);
        for (int i = 0; i < savedCardGroups.size(); i++) {
            final int index = i;
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight));

            SavedCardGroup group = savedCardGroups.get(i);
            TextView indexView = new TextView(getContext());
            String name = group.getName();
            if (name.isEmpty()) name = getContext().getString(R.string.blueprint_saved_group_default, i + 1);
            indexView.setText(name + " · " + group.getIds().size());
            indexView.setMaxLines(1);
            indexView.setEllipsize(TextUtils.TruncateAt.END);
            indexView.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            indexView.setTextSize(12);
            indexView.setTextColor(DisplayUtil.getAttrColor(getContext(), androidx.appcompat.R.attr.colorPrimary));
            indexView.setPadding((int) DisplayUtil.dp2px(getContext(), 6), 0, (int) DisplayUtil.dp2px(getContext(), 6), 0);
            indexView.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            // 当前组用圆角底色标出，避免整块方块贴边的生硬感
            GradientDrawable rowBackground = new GradientDrawable();
            rowBackground.setCornerRadius(DisplayUtil.dp2px(getContext(), 8));
            rowBackground.setColor(i == highlightedGroup
                    ? DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorTertiaryContainer)
                    : Color.TRANSPARENT);
            indexView.setBackground(rowBackground);
            indexView.setOnClickListener(v -> focusSavedGroup(index));
            // 长按编号给这一组改名
            indexView.setOnLongClickListener(v -> {
                AppUtil.showEditDialog(getContext(), R.string.blueprint_saved_group_name, group.getName(), newName -> {
                    group.setName(newName == null ? "" : newName);
                    saveSavedGroups();
                    refreshSavedGroupViews();
                });
                return true;
            });
            row.addView(indexView);

            row.addView(makeSavedGroupActionButton(buttonSize, R.drawable.icon_delete, R.string.remove_task,
                    v -> removeSavedGroup(index)));
            row.addView(makeSavedGroupActionButton(buttonSize, R.drawable.icon_my_location, R.string.blueprint_move_selected_here,
                    v -> moveSavedGroupToViewCenter(index)));
            savedGroupListBox.addView(row);
        }
    }

    // 面板带动画展开/收起，避免硬切造成的突兀感
    private void setSavedGroupPanelOpen(boolean open) {
        if (savedGroupPanel == null) return;
        float shift = DisplayUtil.dp2px(getContext(), 8);
        savedGroupPanel.animate().cancel();
        if (open) {
            if (savedGroupPanel.getVisibility() != View.VISIBLE) {
                savedGroupPanel.setVisibility(View.VISIBLE);
                savedGroupPanel.setAlpha(0f);
                savedGroupPanel.setTranslationY(shift);
            }
            savedGroupPanel.animate().alpha(1f).translationY(0f).setDuration(160).start();
        } else if (savedGroupPanel.getVisibility() == View.VISIBLE) {
            savedGroupPanel.animate().alpha(0f).translationY(shift).setDuration(140)
                    .withEndAction(() -> savedGroupPanel.setVisibility(View.GONE)).start();
        }
    }

    public View makeSavedGroupActionButton(int size, int iconRes, int descRes, OnClickListener listener) {
        MaterialButton button = new MaterialButton(getContext(), null, com.google.android.material.R.attr.materialIconButtonStyle);
        button.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        button.setIconResource(iconRes);
        button.setIconTint(ColorStateList.valueOf(DisplayUtil.getAttrColor(getContext(), androidx.appcompat.R.attr.colorPrimary)));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setPadding(0, 0, 0, 0);
        button.setContentDescription(getContext().getString(descRes));
        button.setOnClickListener(listener);
        return button;
    }

    // 卡片被删除时，把它的 id 从所有暂存组里剔除，空了就整组移除
    private boolean pruneSavedGroupsOnCardRemoved(ActionCard card) {
        if (card == null || card.getAction() == null) return false;
        return pruneSavedGroupsOnCardRemoved(card.getAction().getId());
    }

    private boolean pruneSavedGroupsOnCardRemoved(String id) {
        if (id == null || savedCardGroups.isEmpty()) return false;

        boolean changed = false;
        boolean clearHighlight = false;
        int shift = 0;
        for (int i = savedCardGroups.size() - 1; i >= 0; i--) {
            Set<String> group = savedCardGroups.get(i).getIds();
            if (!group.remove(id)) continue;
            if (group.isEmpty()) {
                savedCardGroups.remove(i);
                if (i == highlightedGroup) {
                    changed = true;
                    clearHighlight = true;
                } else {
                    if (i < highlightedGroup) shift++;
                    changed = true;
                }
            } else {
                changed = true;
            }
        }
        if (!changed) return false;

        if (clearHighlight) {
            highlightedGroup = -1;
            clearSavedGroupHighlight();
        } else {
            highlightedGroup -= shift;
        }
        saveSavedGroups();
        refreshSavedGroupViews();
        return true;
    }

    // 把一批动作副本粘贴到视图中心（复制卡片用，参考暂存组的居中逻辑）
    public void pasteActionsAtViewCenter(List<Action> actions) {
        if (actions == null || actions.isEmpty()) return;
        cleanSelectedCards();

        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (Action action : actions) {
            Point pos = action.getPos();
            if (pos == null) continue;
            minX = Math.min(minX, pos.x);
            maxX = Math.max(maxX, pos.x);
            minY = Math.min(minY, pos.y);
            maxY = Math.max(maxY, pos.y);
        }
        if (minX == Integer.MAX_VALUE) return;

        float grid = getScaleGridSize();
        if (grid <= 0 || getWidth() <= 0 || getHeight() <= 0) return;
        float areaCx = (minX + maxX) / 2f;
        float areaCy = (minY + maxY) / 2f;
        int dx = Math.round((getWidth() / 2f - offsetX) / grid - areaCx);
        int dy = Math.round((getHeight() / 2f - offsetY) / grid - areaCy);

        for (Action action : actions) {
            Point pos = action.getPos();
            if (pos != null) pos.offset(dx, dy);
            ActionCard card = addCard(action);
            if (card != null) addSelectedCard(action);
        }
    }
    private boolean moveCardsToViewCenter(Collection<ActionCard> collection) {
        if (collection.isEmpty()) return false;
        List<ActionCard> movable = new ArrayList<>();
        for (ActionCard card : new HashSet<>(collection)) {
            if (card == null || card.getAction() == null) continue;
            if (card.getAction().isLocked()) continue;
            if (cards.get(card.getAction().getId()) != card) continue;
            movable.add(card);
        }
        if (movable.isEmpty()) return false;

        float grid = getScaleGridSize();
        if (grid <= 0 || getWidth() <= 0 || getHeight() <= 0) return false;

        RectF area = calculateCardsArea(movable);
        int dx = Math.round((getWidth() / 2f - offsetX - area.centerX()) / grid);
        int dy = Math.round((getHeight() / 2f - offsetY - area.centerY()) / grid);
        if (dx == 0 && dy == 0) return false;

        for (ActionCard card : movable) {
            Point pos = card.getAction().getPos();
            if (pos == null) continue;
            pos.x += dx;
            pos.y += dy;
            updateCardPos(card);
        }
        return true;
    }

    // ===== 连线跳转 / 跳回 =====

    public void setJumpBackButton(View button) {
        jumpBackButton = button;
        updateJumpBackButton();
    }

    // 搜索期间隐藏跳回按钮，把 saveBox 的宽度让给搜索框
    public void setSearchActive(boolean active) {
        searchActive = active;
        updateJumpBackButton();
    }

    private void updateJumpBackButton() {
        if (jumpBackButton == null) return;
        boolean visible = !searchActive && focusLinkPin != null;
        jumpBackButton.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    // 点击针脚：有多条连线时先选一条，再跳到对面那张卡片
    private void focusPinLink(PinView pinView) {
        if (pinView == null) return;
        Map<String, String> links = pinView.getPin().getLinks();
        if (links.isEmpty()) return;
        if (links.size() > 1) {
            showBranchSelector(pinView);
            return;
        }
        Map.Entry<String, String> entry = links.entrySet().iterator().next();
        PinView opposite = findPinView(entry.getValue(), entry.getKey());
        if (opposite != null) showFocusLink(pinView, opposite);
    }

    private PinView findPinView(String ownerId, String pinId) {
        ActionCard card = cards.get(ownerId);
        return card == null ? null : card.getPinView(pinId);
    }

    private void showBranchSelector(PinView pinView) {
        List<Map.Entry<String, String>> entries = new ArrayList<>(pinView.getPin().getLinks().entrySet());
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) labels.add(buildLinkLabel(i, entries.get(i)));

        new MaterialAlertDialogBuilder(getContext())
                .setTitle(R.string.blueprint_focus_link_title)
                .setAdapter(new ArrayAdapter<>(getContext(), R.layout.widget_textview_item, labels), (dialog, which) -> {
                    Map.Entry<String, String> entry = entries.get(which);
                    PinView opposite = findPinView(entry.getValue(), entry.getKey());
                    if (opposite != null) showFocusLink(pinView, opposite);
                })
                .show();
    }

    private String buildLinkLabel(int index, Map.Entry<String, String> entry) {
        Action action = task == null ? null : task.getAction(entry.getValue());
        if (action == null) return (index + 1) + ". " + entry.getKey();
        Pin pin = action.getPinById(entry.getKey());
        return (index + 1) + ". " + action.getTitle() + " · " + (pin == null ? "" : pin.getTitle());
    }

    private void showFocusLink(PinView pin, PinView opposite) {
        if (pin == null || opposite == null) return;
        if (!hasSavedOffset) {
            savedOffsetX = offsetX;
            savedOffsetY = offsetY;
            hasSavedOffset = true;
        }
        focusLinkPin = pin;
        focusLinkOpposite = opposite;
        updateJumpBackButton();
        focusLinkedCard(opposite);
    }

    private void focusLinkedCard(PinView opposite) {
        ActionCard card = cards.get(opposite.getPin().getOwnerId());
        if (card == null) return;
        offsetX += getWidth() / 2f - (card.getX() + card.getWidth() / 2f);
        offsetY += getHeight() / 2f - (card.getY() + card.getHeight() / 2f);
        updateCardsPos();

        cleanSelectedCards();
        addSelectedCard(card);
        card.bringToFront();
        invalidate();
    }

    public void jumpBack() {
        if (!hasSavedOffset) return;
        hasSavedOffset = false;
        focusLinkPin = null;
        focusLinkOpposite = null;
        updateJumpBackButton();
        animateOffsetTo(savedOffsetX, savedOffsetY);
    }

    public void setTask(Task task) {
        Trace.beginSection("task.load");                    // Step 0 打点：任务加载总入口
        loadStartNanos = System.nanoTime();                  // 加载耗时打点起点
        windowFillLogged = false;
        lodMode = false;                                     // 换任务：代理场景作废，重新按缩放判定
        lodDirty = true;
        lodCards.clear();
        lodCardsById.clear();
        lodLinkPath.reset();
        loader.cancel();                                    // 作废旧批次
        if (this.task != null) {
            TaskEditLayoutInfo layoutInfo = layoutInfoMap.computeIfAbsent(this.task.getId(), t -> new TaskEditLayoutInfo());
            layoutInfo.setOffsetX(offsetX);
            layoutInfo.setOffsetY(offsetY);
            layoutInfo.setScale(scale);
            // 暂存当前场景（切到不同任务时），返回时复用
            if (this.task != task) stashScene(this.task.getId());
        }
        TaskEditLayoutInfo layoutInfo = layoutInfoMap.computeIfAbsent(task.getId(), t -> new TaskEditLayoutInfo());

        this.task = task;
        loaded = false;                                     // 暂留兼容，最终由 loader.isReady() 替代
        offsetX = layoutInfo.getOffsetX();
        offsetY = layoutInfo.getOffsetY();
        scale = layoutInfo.getScale();
        // 切任务时相机重新起算：临时态与连线场景都属于上一个任务
        cameraTransient = false;
        linkScene.clear();
        clearCardPool();                                    // 复用池里的卡片属于上一个任务
        pressedCard = null;
        pressedPin = null;
        dragStartPositions = null;
        pendingLinkBefore = null;
        cleanSelectedCards();
        clearCachePins();

        // 虚拟化判定：大任务只建视口窗口，其余按需物化
        allActions = new ArrayList<>(task.getActions());
        actionById.clear();
        for (int i = 0, size = allActions.size(); i < size; i++) {
            Action action = allActions.get(i);
            if (action != null) actionById.put(action.getId(), action);
        }
        // 执行链成环自检：只沿执行针脚（isVertical）走有向图，避免把普通数据连线误报成回指
        if (isDebuggable() && hasExecutionCycle()) {
            Toast.makeText(getContext(), R.string.blueprint_link_cycle_tip, Toast.LENGTH_SHORT).show();
        }
        virtualize = allActions.size() > BlueprintWindow.VIRTUALIZE_THRESHOLD;
        clearMaterializeQueue();
        loader.setLimit(virtualize ? computeWindowLimit() : Integer.MAX_VALUE);

        // 切换任务时载入该任务自己的卡片组
        savedCardGroups.clear();
        savedCardGroups.addAll(SavedGroupSaver.getInstance().getGroups(task.getId()));
        highlightedGroup = -1;
        savedGroupPanelOpen = false;
        clearSavedGroupHighlight();
        refreshSavedGroupViews();

        cards.values().forEach(this::removeView);
        cards.clear();

        // 优先复用会话缓存场景，未命中再交给 CardLoader 物化（虚拟化任务不走场景缓存，避免只恢复窗口）
        // 取出并移除：虚拟化任务就算命中旧缓存也不用，顺便把残留场景释放掉
        CardScene scene = sceneCache.remove(task.getId());
        if (virtualize) scene = null;
        if (scene != null && !scene.getCards().isEmpty()) {
            restored = true;
            for (ActionCard card : scene.getCards().values()) {
                cards.put(card.getAction().getId(), card);
                addView(card);
            }
            updateCardsPos();
            checkCards();
            invalidate();
            linkScene.markDirty();
        } else {
            restored = false;
            loader.load(task);                              // 快照 + 视口排序 + 帧预算
        }
        Trace.endSection();
    }

    // debug 构建判定：本模块没开 buildConfig，按 ApplicationInfo 的 FLAG_DEBUGGABLE 判断
    private boolean isDebuggable() {
        return (getContext().getApplicationInfo().flags
                & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    // 任务内执行链是否成环：动作列表顺序只是存档顺序，不能按“目标下标 <= 当前下标”判回指；
    // 这里只沿执行针脚（isVertical）建邻接表，再做 DFS 三色环检测。
    private boolean hasExecutionCycle() {
        Map<String, List<String>> graph = new HashMap<>(Math.max(16, allActions.size() * 2));
        for (Action action : allActions) {
            if (action == null || action.getId() == null) continue;
            graph.put(action.getId(), new ArrayList<>());
        }
        for (Action action : allActions) {
            if (action == null || action.getId() == null) continue;
            List<String> next = graph.get(action.getId());
            if (next == null) continue;
            for (Pin pin : action.getPins()) {
                if (pin == null || !pin.isOut() || !pin.isVertical()) continue;
                for (String targetId : pin.getLinks().values()) {
                    if (graph.containsKey(targetId)) next.add(targetId);
                }
            }
        }

        Map<String, Integer> state = new HashMap<>(Math.max(16, graph.size() * 2));
        for (String id : graph.keySet()) {
            if (state.getOrDefault(id, 0) == 0 && hasCycleFrom(id, graph, state)) return true;
        }
        return false;
    }

    private boolean hasCycleFrom(String id, Map<String, List<String>> graph, Map<String, Integer> state) {
        state.put(id, 1);
        List<String> next = graph.get(id);
        if (next != null) {
            for (String child : next) {
                int childState = state.getOrDefault(child, 0);
                if (childState == 1) return true;
                if (childState == 0 && hasCycleFrom(child, graph, state)) return true;
            }
        }
        state.put(id, 2);
        return false;
    }

    // 视口虚拟化：按当前视口（外扩半屏）物化进入的卡片、回收离开的卡片。
    // 卡片视图被回收后 Pin/监听随 detach 释放，GC 可真正拿回内存。
    private void refreshMaterializedWindow() {
        if (!virtualize || !loader.isReady() || task == null) return;
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        computeWindowArea(offsetX, offsetY, w, h);
        if (updateLodMode()) return;                            // LOD 模式不建卡片，只画代理
        if (windowAreaContent.equals(lastRefreshVp)) return;   // 视口没变，无需重算（防布局/动画回环）
        lastRefreshVp.set(windowAreaContent);
        applyWindow(false);
    }

    // ===== P2：Canvas LOD（低缩放 / 多卡同屏兜底） =====
    // 视口里同时出现的卡片超过 LOD_VISIBLE_LIMIT、或缩放到 LOD_SCALE_LIMIT 以下时，
    // 不再为每张卡建 View，改由 dispatchDraw 直接画「圆角矩形 + 标题 + 针脚点 + 近似连线」；
    // 点一下代理卡才把那一张物化成真实卡片，放大回正常范围后恢复真实卡片。
    private static final int LOD_VISIBLE_LIMIT = 150;
    private static final float LOD_SCALE_LIMIT = 0.3f;

    private boolean lodMode;
    private boolean lodDirty = true;
    private final List<LodCard> lodCards = new ArrayList<>();
    private final java.util.Map<String, LodCard> lodCardsById = new java.util.HashMap<>();
    private final Path lodLinkPath = new Path();
    private final Path lodFillPath = new Path();
    private final Path lodStrokePath = new Path();
    private final Path lodDotPath = new Path();
    private final RectF lodTmpRect = new RectF();
    private Paint lodCardPaint, lodStrokePaint, lodTextPaint, lodDotPaint;

    // LOD 代理卡：只保留内容坐标矩形与标题（尺寸优先取真实缓存，取不到按网格估算）
    private static final class LodCard {
        String id;
        String title;
        float left, top, right, bottom;
    }

    // 视口内可见卡数量（按内容坐标矩形与视口相交算，不依赖已物化的卡片）
    private int countVisibleActions() {
        if (task == null) return 0;
        float g = gridSize;
        float left = -offsetX / scale, top = -offsetY / scale;
        float right = (getWidth() - offsetX) / scale, bottom = (getHeight() - offsetY) / scale;
        float density = getResources().getDisplayMetrics().scaledDensity;
        int count = 0;
        for (int i = 0, size = allActions.size(); i < size; i++) {
            Action action = allActions.get(i);
            if (action == null) continue;
            Point pos = action.getPos();
            if (pos == null) continue;
            long packed = ActionCard.measuredSizeOf(action.getId());
            float cardW = packed != 0 ? (float) (packed >> 32) : 6.5f * g;
            float cardH = packed != 0 ? (float) (int) packed : (1.4f + action.getPins().size() * 0.9f) * g;
            float cx = pos.x * g, cy = pos.y * g;
            if (cx + cardW < left || cx > right || cy + cardH < top || cy > bottom) continue;
            count++;
        }
        return count;
    }

    // 按当前缩放/可见卡数切换 LOD；返回 true 表示这一帧已经开始 LOD（调用方不要再物化窗口）
    private boolean updateLodMode() {
        if (!virtualize || task == null || capturing) return false;
        int visible = countVisibleActions();
        boolean shouldLod = visible > LOD_VISIBLE_LIMIT || scale < LOD_SCALE_LIMIT;
        if (shouldLod == lodMode) {
            if (lodMode) buildLodScene();
            return lodMode;
        }
        if (shouldLod) {
            android.util.Log.d("BlueprintPerf", "lod on: scale=" + scale + ", visible=" + visible);
            enterLodMode();
        } else {
            android.util.Log.d("BlueprintPerf", "lod off: scale=" + scale + ", visible=" + visible);
            exitLodMode();
        }
        return lodMode;
    }

    // 进 LOD：把已物化的卡片全部回收（进复用池），改成画代理
    private void enterLodMode() {
        lodMode = true;
        lodDirty = true;
        clearMaterializeQueue();
        for (ActionCard card : new ArrayList<>(cards.values())) {
            if (card == null) continue;
            selectedCards.remove(card);
            removeView(card);
            poolCard(card);
        }
        cards.clear();
        linkScene.clear();
        buildLodScene();
        refreshEditView();
        invalidate();
    }

    // 退 LOD：清代理，回到正常窗口物化
    private void exitLodMode() {
        lodMode = false;
        lodCards.clear();
        lodCardsById.clear();
        lodLinkPath.reset();
        lastRefreshVp.setEmpty();          // 强制下一帧重算窗口
        invalidate();
        refreshMaterializedWindow();
    }

    // 代理场景：卡片矩形 + 近似连线（只在卡片/连线/位置变化后重建，平移缩放不重建）
    private void buildLodScene() {
        if (!lodMode && lodCards.isEmpty()) return;
        if (!lodDirty) return;
        lodDirty = false;
        lodCards.clear();
        lodCardsById.clear();
        lodLinkPath.reset();
        lodFillPath.reset();
        lodStrokePath.reset();
        lodDotPath.reset();
        float g = gridSize;
        float density = getResources().getDisplayMetrics().scaledDensity;
        float lodRadius = g * 0.9f;        for (int i = 0, size = allActions.size(); i < size; i++) {
            Action action = allActions.get(i);
            if (action == null) continue;
            Point pos = action.getPos();
            if (pos == null) continue;
            long packed = ActionCard.measuredSizeOf(action.getId());
            float cardW = packed != 0 ? (float) (packed >> 32) : 6.5f * g;
            float cardH = packed != 0 ? (float) (int) packed : (1.4f + action.getPins().size() * 0.9f) * g;
            LodCard lodCard = new LodCard();
            lodCard.id = action.getId();
            lodCard.title = action.getTitle();
            lodCard.left = pos.x * g;
            lodCard.top = pos.y * g;
            lodCard.right = lodCard.left + cardW;
            lodCard.bottom = lodCard.top + cardH;
            lodCards.add(lodCard);
            lodCardsById.put(lodCard.id, lodCard);
            // 卡片矩形批量进 Path：每帧只画两次（填充 + 描边），不再逐卡 drawRoundRect
            lodTmpRect.set(lodCard.left, lodCard.top, lodCard.right, lodCard.bottom);
            lodFillPath.addRoundRect(lodTmpRect, lodRadius, lodRadius, Path.Direction.CW);
            lodStrokePath.addRoundRect(lodTmpRect, lodRadius, lodRadius, Path.Direction.CW);
            // 针脚点也批量进 Path（左右各三个）
            float dotR = g * 0.16f;
            for (int d = 0; d < 3; d++) {
                float dy = lodCard.top + g * (0.9f + d * 0.45f);
                if (dy > lodCard.bottom - dotR) break;
                lodDotPath.addCircle(lodCard.left + g * 0.25f, dy, dotR, Path.Direction.CW);
                lodDotPath.addCircle(lodCard.right - g * 0.25f, dy, dotR, Path.Direction.CW);
            }
        }
        // 近似连线：两端卡片矩形的左右中点直连（真连线端点要针脚槽位，LOD 下没有 View 可取）
        java.util.Set<String> drawn = new java.util.HashSet<>();        for (int i = 0, size = allActions.size(); i < size; i++) {
            Action action = allActions.get(i);
            if (action == null) continue;
            LodCard from = lodCardsById.get(action.getId());
            if (from == null) continue;
            List<Pin> pins = action.getPins();
            for (int p = 0; p < pins.size(); p++) {
                Pin pin = pins.get(p);
                if (pin == null || !pin.isLinked()) continue;
                Map<String, String> links = pin.getLinks();
                for (Map.Entry<String, String> entry : links.entrySet()) {
                    LodCard to = lodCardsById.get(entry.getValue());
                    if (to == null) continue;
                    String key = from.id.compareTo(to.id) < 0 ? from.id + '|' + to.id : to.id + '|' + from.id;
                    if (!drawn.add(key)) continue;
                    float x1 = pin.isOut() ? from.right : from.left;
                    float y1 = (from.top + from.bottom) / 2f;
                    float x2 = pin.isOut() ? to.left : to.right;
                    float y2 = (to.top + to.bottom) / 2f;
                    lodLinkPath.moveTo(x1, y1);
                    lodLinkPath.lineTo(x2, y2);
                }
            }
        }
        android.util.Log.d("BlueprintPerf", "lod scene: cards=" + lodCards.size() + ", links=" + drawn.size());
    }

    // 画代理：全部在内容坐标下画（canvas 已 translate+scale），低缩放时文字太小就不画
    private void drawLodScene(Canvas canvas) {
        buildLodScene();
        if (lodCardPaint == null) {
            float density = getResources().getDisplayMetrics().scaledDensity;
            lodCardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            lodCardPaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorSurfaceContainerHigh));
            lodStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            lodStrokePaint.setStyle(Paint.Style.STROKE);
            lodStrokePaint.setStrokeWidth(gridSize * 0.12f);
            lodStrokePaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOutlineVariant));
            lodTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            lodTextPaint.setTextSize(11 * density);
            lodTextPaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOnSurface));
            lodDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            lodDotPaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOutline));
            lodDotPaint.setStyle(Paint.Style.STROKE);
            lodDotPaint.setStrokeWidth(gridSize * 0.08f);
        }
        canvas.save();
        canvas.translate(offsetX, offsetY);
        canvas.scale(scale, scale);
        // 视口在内容坐标下的范围（只用来决定哪些代理卡补画标题——矩形/点/连线都已批量成 Path）
        float left = -offsetX / scale, top = -offsetY / scale;
        float right = (getWidth() - offsetX) / scale, bottom = (getHeight() - offsetY) / scale;
        // 连线在下、代理卡在上（与真实卡片一致的层次），否则低缩放下线会糊住卡片标题
        if (!lodLinkPath.isEmpty()) {
            lodStrokePaint.setStrokeWidth(gridSize * 0.18f);
            lodStrokePaint.setColor(colorPrimaryVariant);
            canvas.drawPath(lodLinkPath, lodStrokePaint);
            lodStrokePaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOutlineVariant));
            lodStrokePaint.setStrokeWidth(gridSize * 0.12f);
        }
        canvas.drawPath(lodFillPath, lodCardPaint);
        canvas.drawPath(lodStrokePath, lodStrokePaint);
        if (scale >= 0.25f && !lodDotPath.isEmpty()) {
            // 点只有描边：复用描边画笔
            lodDotPaint.setStrokeWidth(gridSize * 0.08f);
            canvas.drawPath(lodDotPath, lodDotPaint);
        }
        // 标题：缩得太小时文字小于 6px，画了也看不清，直接跳过（省下几百次 drawText）
        boolean drawText = scale >= 0.4f;
        if (drawText) {
            for (int i = 0, size = lodCards.size(); i < size; i++) {
                LodCard lodCard = lodCards.get(i);
                if (lodCard.title == null) continue;
                if (lodCard.right < left || lodCard.left > right || lodCard.bottom < top || lodCard.top > bottom) continue;
                if (cards.containsKey(lodCard.id)) continue;   // 已物化成真实卡片的不用再画代理
                float textX = lodCard.left + gridSize * 0.5f;
                float textY = lodCard.top + gridSize * 0.9f;
                if (textY < lodCard.bottom - gridSize * 0.2f) {
                    canvas.drawText(lodCard.title, 0, Math.min(lodCard.title.length(), 12), textX, textY, lodTextPaint);
                }
            }
        }
        canvas.restore();
    }

    // LOD 下点代理卡：把这一张物化成真实卡片（其余仍是代理），之后可正常点选/编辑
    private boolean materializeLodCardAt(float x, float y) {
        if (!lodMode || task == null) return false;
        float contentX = (x - offsetX) / scale;
        float contentY = (y - offsetY) / scale;
        for (int i = 0, size = lodCards.size(); i < size; i++) {
            LodCard lodCard = lodCards.get(i);
            if (contentX < lodCard.left || contentX > lodCard.right
                    || contentY < lodCard.top || contentY > lodCard.bottom) continue;
            if (cards.containsKey(lodCard.id)) return false;
            Action action = actionById.get(lodCard.id);
            if (action == null) return false;
            ActionCard card = obtainCard(action, true);
            cards.put(lodCard.id, card);
            addView(card);
            updateCardPos(card);
            card.setNeedDraw(true);
            linkScene.markDirty();
            invalidate();
            return true;
        }
        return false;
    }

    // 位置/连线变化时让代理场景重建
    private void markLodDirty() {
        lodDirty = true;
    }

    // 视口外扩半屏后得到物化窗口（内容坐标）：够提前物化，又不会把整片网格拉进来
    private void computeWindowArea(float offsetX, float offsetY, float width, float height) {
        float m = BlueprintWindow.margin(width, height);
        windowAreaContent.set(-offsetX - m, -offsetY - m, width - offsetX + m, height - offsetY + m);
    }

    // 平移方向预取：临时态期间窗口不刷新（子 View 停在基准坐标），这里按当前偏移把进入窗口的
    // 未物化卡片补上，每 100ms 最多建 2 张，摊到多帧、不产生单帧长任务。
    // 新卡按临时态基准偏移摆放，屏幕位置由 dispatchDraw 的平移量统一叠加
    private void prefetchForPan() {
        if (!virtualize || task == null || !loader.isReady() || !cameraTransient) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastPanPrefetchMs < PAN_PREFETCH_INTERVAL_MS) return;
        lastPanPrefetchMs = now;
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        computeWindowArea(offsetX, offsetY, w, h);
        if (windowAreaContent.equals(lastPanPrefetchVp) && materializeQueue.isEmpty()) return;
        lastPanPrefetchVp.set(windowAreaContent);
        applyWindow(true);
        // 预取已经把卡片对齐到当前窗口，收尾的 refreshMaterializedWindow 不必再回扫一遍
        lastRefreshVp.set(windowAreaContent);
    }

    // 首批物化上限：按当前视口里的可见卡数算，与任务总卡数无关
    private int computeWindowLimit() {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return BlueprintWindow.windowLimit(0);
        float g = getScaleGridSize();
        float left = -offsetX, top = -offsetY, right = w - offsetX, bottom = h - offsetY;
        int visible = 0;
        for (int i = 0, size = allActions.size(); i < size; i++) {
            Action action = allActions.get(i);
            if (action == null) continue;
            Point pos = action.getPos();
            if (pos == null) continue;
            if (BlueprintWindow.intersects(left, top, right, bottom,
                    pos.x * g, pos.y * g, pos.x * g + 3 * g, pos.y * g + 2 * g)) {
                visible++;
            }
        }
        return BlueprintWindow.windowLimit(visible);
    }

    // 动作在「子 View 坐标」里的矩形：屏幕坐标 = 本矩形 + (offsetX, offsetY)。
    // 尺寸优先用实测值（CardMeasureCache，未乘缩放），没量过才退回 3×2 格的旧估算——
    // 估算值比真实卡片小得多，拿它判窗口会让「左上角刚出屏、身体还在屏上」的卡被当成视口外回收掉
    private void actionWindowRect(Action action, float g, RectF out) {
        out.setEmpty();
        Point pos = action == null ? null : action.getPos();
        if (pos == null) return;
        long packed = ActionCard.measuredSizeOf(action.getId());
        float width, height;
        if (packed != 0) {
            width = (float) (packed >> 32) * scale;
            height = (float) (int) packed * scale;
        } else {
            width = 3f * g;
            height = 2f * g;
        }
        float left = pos.x * g;
        float top = pos.y * g;
        out.set(left, top, left + Math.max(width, 1f), top + Math.max(height, 1f));
    }

    // 动作的真实矩形（含实测尺寸）是否落在当前物化窗口里
    private boolean isInWindow(Action action, float g) {
        actionWindowRect(action, g, windowTmpRect);
        if (windowTmpRect.isEmpty()) return false;
        return BlueprintWindow.intersects(windowAreaContent.left, windowAreaContent.top,
                windowAreaContent.right, windowAreaContent.bottom,
                windowTmpRect.left, windowTmpRect.top, windowTmpRect.right, windowTmpRect.bottom);
    }

    // 卡片视图当前是否真的压在屏幕上（临时态里子 View 停在起点，画布平移量要一起算）。
    // 窗口矩形只是估算，回收前必须用这条「事实」兜底，否则滑一下就会有卡凭空消失
    private boolean cardIntersectsViewport(ActionCard card) {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return true;                 // 还没布局，宁可保留
        if (card.getWidth() <= 0 || card.getHeight() <= 0) return true;
        float panX = cameraTransient ? offsetX - cameraBaseOffsetX : 0f;
        float panY = cameraTransient ? offsetY - cameraBaseOffsetY : 0f;
        float left = card.getX() + panX;
        float top = card.getY() + panY;
        float right = left + card.getWidth() * card.getScaleX();
        float bottom = top + card.getHeight() * card.getScaleY();
        return left < width && right > 0 && top < height && bottom > 0;
    }

    /**
     * 按当前物化窗口回收/入队卡片。
     *
     * <p>两档优先级：视口内的卡一张都不能少（缩得很小时可能很多），视口外的预取用上限顶住——
     * 密集网格（卡片互相重叠）下窗口面积可以框住几百个动作，不设上限就等于把旧的 120 张窗口又拉了回来。
     *
     * @param duringPan 平移临时态期间：新卡按临时态基准偏移直接摆放，且每批只建寥寥几张
     */
    private void applyWindow(boolean duringPan) {
        if (lodMode) return;                    // LOD 下不物化卡片，代理由 dispatchDraw 画
        float g = getScaleGridSize();
        float viewLeft = -offsetX;
        float viewTop = -offsetY;
        float viewRight = getWidth() - offsetX;
        float viewBottom = getHeight() - offsetY;
        windowKeepIds.clear();
        windowPrefetchIds.clear();
        int visible = 0;
        for (int i = 0, size = allActions.size(); i < size; i++) {
            Action action = allActions.get(i);
            if (action == null) continue;
            // 按实测尺寸判可见：估算的 3×2 格比真实卡片小，会把「压着屏幕边缘」的卡挡在视口外
            actionWindowRect(action, g, windowTmpRect);
            if (windowTmpRect.isEmpty()) continue;
            if (BlueprintWindow.intersects(viewLeft, viewTop, viewRight, viewBottom,
                    windowTmpRect.left, windowTmpRect.top, windowTmpRect.right, windowTmpRect.bottom)) {
                windowKeepIds.add(action.getId());
                visible++;
            } else if (isInWindow(action, g)) {
                windowPrefetchIds.add(action.getId());
            }
        }
        // 视口内全保留，余下的预算给视口外预取
        int budget = Math.max(0, Math.max(BlueprintWindow.MAX_LIMIT, visible) - visible);
        for (int i = 0, size = windowPrefetchIds.size(); i < size && i < budget; i++) {
            windowKeepIds.add(windowPrefetchIds.get(i));
        }

        // 回收离开窗口的卡片（removeView 触发 detach，释放针脚/动作监听）
        if (!cards.isEmpty()) {
            List<String> remove = null;
            for (String id : cards.keySet()) {
                if (windowKeepIds.contains(id)) continue;
                // 兜底：窗口矩形仍是估算（预算截断/尺寸缺失时会被判成窗外），卡片视图实际压着屏幕就必须留
                ActionCard card = cards.get(id);
                if (card != null && cardIntersectsViewport(card)) {
                    windowKeepIds.add(id);
                    continue;
                }
                if (remove == null) remove = new ArrayList<>();
                remove.add(id);
            }
            if (remove != null) {
                for (int i = 0, size = remove.size(); i < size; i++) {
                    ActionCard card = cards.remove(remove.get(i));
                    if (card != null) {
                        selectedCards.remove(card);
                        removeView(card);
                        // 进复用池：平移往返再次进入视口时直接用回原 View（省掉重建与值控件）
                        poolCard(card);
                    }
                }
                linkScene.markDirty();
                refreshEditView();
            }
        }

        // 进入窗口的卡片入队，按帧预算分批物化
        for (int i = 0, size = allActions.size(); i < size; i++) {
            Action action = allActions.get(i);
            if (action == null) continue;
            String id = action.getId();
            if (!windowKeepIds.contains(id) || cards.containsKey(id)) continue;
            if (queuedIds.add(id)) materializeQueue.add(action);
        }

        if (duringPan) materializeInWindow(PAN_PREFETCH_BATCH);
        else scheduleMaterializeFlush();
        // 收尾那次窗口刷新才打点：平移中的预取每 100ms 一次，打出来只会淹掉 logcat
        if (!duringPan) {
            android.util.Log.d("BlueprintPerf", "window keep=" + windowKeepIds.size()
                    + " visible=" + visible + " cards=" + cards.size() + " queue=" + materializeQueue.size());
        }
    }

    // ===== 卡片复用池 =====
    // 窗口回收的卡片不立即丢给 GC：同一批卡片来回平移时直接挂回原 View，省掉 MaterialCardView/针脚 View 的重建。
    // 池里保留的是「同一动作对象」的卡片，不做跨动作重绑（避免监听/撤销命令指向错的动作）。
    private static final int CARD_POOL_LIMIT = 16;
    private final java.util.LinkedHashMap<String, ActionCard> cardPool = new java.util.LinkedHashMap<>(16, 0.75f, true);

    private void poolCard(ActionCard card) {
        if (!virtualize || card == null) return;
        Action action = card.getAction();
        if (action == null || actionById.get(action.getId()) != action) return;   // 动作已删除：不复用
        card.setSelected(false);
        card.setAlpha(1f);
        cardPool.put(action.getId(), card);
        while (cardPool.size() > CARD_POOL_LIMIT) {
            java.util.Iterator<java.util.Map.Entry<String, ActionCard>> iterator = cardPool.entrySet().iterator();
            if (!iterator.hasNext()) break;
            iterator.next();
            iterator.remove();
        }
    }

    // 取复用卡片：动作对象必须还是同一个（改动后整卡重建的路径不受影响）
    private ActionCard takePooledCard(Action action) {
        if (cardPool.isEmpty() || action == null) return null;
        ActionCard card = cardPool.remove(action.getId());
        if (card == null) return null;
        if (card.getAction() != action) return null;
        return card;
    }

    private void clearCardPool() {
        cardPool.clear();
    }

    // 物化一张卡：优先复用池里同一动作的旧卡（子 View 与值控件都已建好），否则新建
    private ActionCard obtainCard(Action action, boolean lazyWidgets) {
        ActionCard pooled = takePooledCard(action);
        if (pooled != null) return pooled;
        return factory.create(getContext(), task, action, lazyWidgets);
    }

    // 直接从队列里建若干张窗口内的卡片（平移预取 + 分批物化共用）；返回实际建了几张
    private int materializeInWindow(int maxCount) {
        if (task == null || maxCount <= 0 || materializeQueue.isEmpty()) return 0;
        float g = getScaleGridSize();
        List<ActionCard> batch = null;
        long start = System.nanoTime();
        while (!materializeQueue.isEmpty() && (batch == null || batch.size() < maxCount)
                && (System.nanoTime() - start) < 8_000_000L) {
            Action action = materializeQueue.poll();
            if (action == null) continue;
            String id = action.getId();
            queuedIds.remove(id);
            if (cards.containsKey(id) || !isInWindow(action, g)) continue;
            if (batch == null) batch = new ArrayList<>();
            batch.add(obtainCard(action, true));
        }
        if (batch == null) return 0;
        attachBatch(batch);
        return batch.size();
    }

    // 分批物化：每次 post 只建少量卡（<8ms / <8 张），中间让出主线程给输入事件
    private void scheduleMaterializeFlush() {
        if (materializeScheduled || materializeQueue.isEmpty()) return;
        materializeScheduled = true;
        post(() -> {
            materializeScheduled = false;
            if (task == null) { clearMaterializeQueue(); return; }
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) { clearMaterializeQueue(); return; }
            computeWindowArea(offsetX, offsetY, w, h);
            float g = getScaleGridSize();
            List<ActionCard> batch = null;
            long start = System.nanoTime();
            while (!materializeQueue.isEmpty() && (System.nanoTime() - start) < 8_000_000L
                    && (batch == null || batch.size() < 8)) {
                Action action = materializeQueue.poll();
                if (action == null) continue;
                String id = action.getId();
                queuedIds.remove(id);
                if (cards.containsKey(id)) continue;
                if (!isInWindow(action, g)) continue;   // 已移出视口，跳过
                ActionCard card = obtainCard(action, true);
                if (batch == null) batch = new ArrayList<>();
                batch.add(card);
            }
            if (batch != null) attachBatch(batch);
            if (!materializeQueue.isEmpty()) {
                scheduleMaterializeFlush();
            } else if (!windowFillLogged && task != null && !cards.isEmpty()) {
                // 视口窗口填满：与 load（首批就绪）一起构成 §8 的两个加载指标。
                // 退出页面时残留的 flush 会在这里看到空场景，不能当成「填满」记一笔
                windowFillLogged = true;
                long ms = (System.nanoTime() - loadStartNanos) / 1_000_000;
                android.util.Log.d("BlueprintPerf", "window " + task.getTitle()
                        + ": " + ms + " ms, cards=" + cards.size());
            }
        });
    }

    private void clearMaterializeQueue() {
        materializeQueue.clear();
        queuedIds.clear();
    }

    // 队列里可能有已删除的动作：按 id 摘掉（队列很短，线性扫描足够）
    private void removeQueuedAction(String actionId) {
        if (!queuedIds.remove(actionId)) return;
        java.util.Iterator<Action> iterator = materializeQueue.iterator();
        while (iterator.hasNext()) {
            Action action = iterator.next();
            if (action != null && actionId.equals(action.getId())) iterator.remove();
        }
    }

    // 虚拟化下需要整图操作（截图/导出）时，先把全部卡片物化（导出要完整卡片，不懒建 widget）
    private void materializeAll() {
        if (!virtualize || task == null) return;
        List<ActionCard> batch = null;
        for (int i = 0, size = allActions.size(); i < size; i++) {
            Action action = allActions.get(i);
            if (action == null) continue;
            if (cards.containsKey(action.getId())) continue;
            if (batch == null) batch = new ArrayList<>();
            batch.add(obtainCard(action, false));
        }
        if (batch != null) attachBatch(batch);
        for (ActionCard card : cards.values()) {
            card.ensureWidgets();
        }
        clearMaterializeQueue();
        updateCardsPosForce();
        linkScene.markDirty();
        linkScene.rebuild(cards);           // 导出在后台线程绘制，连线列表必须在这里定稿
    }

    // 把当前已物化卡片暂存到会话缓存；大任务不缓存，其余按卡片总数封顶淘汰最旧
    private void stashScene(String taskId) {
        if (cards.isEmpty()) return;
        // 虚拟化任务的窗口一次就有几十张卡，缓存它们等于把堆推向 OOM；返回该任务时重建窗口即可
        if (virtualize) return;
        CardScene scene = new CardScene();
        for (Map.Entry<String, ActionCard> entry : cards.entrySet()) {
            scene.getCards().put(entry.getKey(), entry.getValue());
        }
        sceneCache.remove(taskId);
        sceneCache.put(taskId, scene);
        int total = 0;
        for (CardScene cached : sceneCache.values()) total += cached.getCards().size();
        while (total > MAX_SCENE_CARDS && !sceneCache.isEmpty()) {
            String oldest = sceneCache.keySet().iterator().next();
            CardScene removed = sceneCache.remove(oldest);
            if (removed != null) total -= removed.getCards().size();
        }
    }

    /** 任务内容被整体替换（任务代码 apply 等）后作废该任务的缓存场景 */
    public void invalidateScene(String taskId) {
        sceneCache.remove(taskId);
    }

    public ActionCard newCard(Action action) {              // 兼容旧调用点，内部转 factory
        return factory.create(getContext(), task, action);
    }

    // CardLoader 回调：把本批卡片转成 id→卡 的映射，供 updateCardsPos(Map) 定位
    private Map<String, ActionCard> batchMap(List<ActionCard> batch) {
        Map<String, ActionCard> map = new HashMap<>();
        for (ActionCard card : batch) map.put(card.getAction().getId(), card);
        return map;
    }

    // 添加卡片
    public ActionCard addCard(Action action) {
        ActionCard card = addCardInternal(action);
        if (card != null && undoManager != null) {
            undoManager.record(new AddCardsCommand(this, task, List.of(card.getAction())));
        }
        return card;
    }

    // 单入口：命令重做也走这里（记录由 BlueprintUndoManager 在执行期间抑制）
    private ActionCard addCardInternal(Action action) {
        if (action == null || task == null) return null;

        // 单个任务内只能有一个
        if (action.hasFlag(Action.SINGLE_IN_TASK)) {
            List<Action> actions = task.getActions(action.getClass());
            if (!actions.isEmpty()) {
                Toast.makeText(getContext(), R.string.custom_action_single_error, Toast.LENGTH_SHORT).show();
                return null;
            }
        }

        if (action instanceof SyncAction syncAction) {
            // 任务中这个动作互相同步数据
            if (action.hasFlag(Action.SYNC_IN_TASK)) {
                List<Action> actions = task.getActions(action.getClass());
                if (!actions.isEmpty()) {
                    Action first = actions.get(0);
                    Action newCopy = first.newCopy();
                    newCopy.setPos(action.getPos());
                    syncAction = (SyncAction) newCopy;
                    action = newCopy;
                }
            }
            syncAction.sync(task);
        }

        task.addAction(action);
        if (!allActions.contains(action)) allActions.add(action);
        actionById.put(action.getId(), action);
        ActionCard card = newCard(action);
        cards.put(action.getId(), card);
        addView(card);
        updateCardPos(card);
        linkScene.markDirty();

        // 新卡片淡入并轻微放大，避免凭空出现
        card.setAlpha(0f);
        card.setScaleX(scale * 0.92f);
        card.setScaleY(scale * 0.92f);
        card.animate()
                .alpha(1f)
                .scaleX(scale)
                .scaleY(scale)
                .setDuration(180)
                .setInterpolator(new DecelerateInterpolator())
                .start();
        return card;
    }

    public void removeCard(ActionCard card) {
        if (card == null) return;
        removeCards(List.of(card));
    }

    // 多选删除合成一条命令：先抓快照，再逐张移除
    public void removeCards(Collection<ActionCard> cardsToRemove) {
        if (task == null || cardsToRemove == null || cardsToRemove.isEmpty()) return;
        List<ActionCard> valid = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (ActionCard card : cardsToRemove) {
            if (card == null || card.getAction() == null) continue;
            String id = card.getAction().getId();
            if (!ids.add(id)) continue;
            if (cards.get(id) != card) continue;
            valid.add(card);
        }
        if (valid.isEmpty()) return;

        if (undoManager != null) {
            List<Action> actions = new ArrayList<>();
            for (ActionCard card : valid) actions.add(card.getAction());
            undoManager.record(new RemoveCardsCommand(this, task, actions));
        }
        for (ActionCard card : valid) removeCardInternal(card, true);
    }

    private void removeCardInternal(ActionCard card, boolean animate) {
        if (card == null) return;
        Action action = card.getAction();
        if (action == null) return;
        String id = action.getId();
        action.getPins().forEach(pin -> pin.clearLinks(task));
        task.removeAction(id);
        allActions.removeIf(a -> a != null && id.equals(a.getId()));
        actionById.remove(id);
        removeQueuedAction(id);
        cardPool.remove(id);                                // 动作删了，复用池里的旧卡也不能再用
        cards.remove(id);
        linkScene.markDirty();
        pruneSavedGroupsOnCardRemoved(id);

        if (selectedCards.remove(card)) refreshEditView();

        if (!animate) {
            removeView(card);
            card.setAlpha(1f);
            return;
        }
        // 淡出后再移除视图，避免卡片直接消失
        card.animate()
                .alpha(0f)
                .scaleX(scale * 0.92f)
                .scaleY(scale * 0.92f)
                .setDuration(120)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    removeView(card);
                    card.setAlpha(1f);
                })
                .start();
    }

    public void initCardPos(ActionCard card) {
        card.measure(0, 0);
        float width = card.getMeasuredWidth() * scale;
        float height = card.getMeasuredHeight() * scale;
        float x, y;
        if (lastX <= 0 && lastY <= 0) {
            x = (getWidth() - width) / 2f;
            y = (getHeight() - height) / 5f;
        } else {
            x = lastX - width / 2f;
            y = lastY - height / 2f;
        }
        card.getAction().setPos((int) ((x - offsetX) / getScaleGridSize()), (int) ((y - offsetY) / getScaleGridSize()));
        updateCardPos(card);
        // 首帧加卡时卡片尚未布局，setNeedDraw 可能基于零尺寸误判；布局完成后再用真实几何重算一次可见性
        scheduleReposition(card);
    }

    // 卡片拖动中不足一格的视觉余量（屏幕像素）：数据坐标是整格，这里补上贴手的连续位移
    private float dragRestX, dragRestY;

    public void updateCardPos(ActionCard card) {
        // 拖动中的卡片还带着不足一格的余量：整体刷新位置（边缘滚动/收尾前置）时不要把它抹回格心
        if ((dragRestX != 0f || dragRestY != 0f) && touchState == TouchState.TOUCH_DRAG_CARD
                && selectedCards.contains(card)) {
            updateCardPos(card, dragRestX, dragRestY);
            return;
        }
        updateCardPos(card, 0f, 0f);
    }

    /**
     * @param restX 拖动中不足一格的视觉余量（屏幕像素），叠在整格位置上；收尾传 0
     */
    private void updateCardPos(ActionCard card, float restX, float restY) {
        Action action = card.getAction();
        Point pos = action.getPos();
        float g = getScaleGridSize();
        int cardW = card.getWidth();
        int cardH = card.getHeight();

        // 余量同时记到卡片上（换算成内容坐标）：连线端点与选中虚框按数据位置换算，
        // 不带上这段余量就会「卡片在走、连线和虚框还钉在格上」
        if (scale > 0f) card.setDragRest(restX / scale, restY / scale);
        else card.clearDragRest();

        boolean visible;
        boolean wasVisible = card.isNeedDraw();
        if (cardW <= 0 || cardH <= 0) {
            // 未布局（宽高为 0）时可见性判定会退化成点比较，一律先按可见处理；
            // 但必须等布局完成后再重算一次，否则窗口里视口外的卡会一直按可见渲染（还留着阴影）
            visible = true;
            scheduleReposition(card);
        } else {
            hotCardArea.set(pos.x * g, pos.y * g, pos.x * g + cardW * scale, pos.y * g + cardH * scale);
            hotCardArea.offset(offsetX + restX, offsetY + restY);
            hotWindowArea.set(0, 0, getWidth(), getHeight());
            visible = RectF.intersects(hotWindowArea, hotCardArea) || hotWindowArea.contains(hotCardArea);
        }

        // 本来就在视口外、平移后仍在视口外：位置不用刷新，省掉 250 张卡每帧的 setX/setY 与 invalidate
        if (!visible && !card.isNeedDraw()) return;

        // 缩放只在缩放操作时变，平移里重复 set 会触发无谓 invalidate
        if (card.getScaleX() != scale) card.setScaleX(scale);
        if (card.getScaleY() != scale) card.setScaleY(scale);
        // 临时态里子 View 停在临时态起点，平移量由 dispatchDraw 的 translate 统一叠加；
        // 这里必须写起点坐标，写当前 offset 会让这张卡比别的卡多走一段（画布平移被叠两次）
        float writeOffsetX = cameraTransient ? cameraBaseOffsetX : offsetX;
        float writeOffsetY = cameraTransient ? cameraBaseOffsetY : offsetY;
        card.updateCardPos(pos.x * g + writeOffsetX + restX, pos.y * g + writeOffsetY + restY);
        card.setNeedDraw(visible);
        // 新进入视口的卡补一次校验（首帧的全量校验只覆盖首屏）
        if (visible && !wasVisible) scheduleCheckCard(card);
    }

    // 未布局卡片的补位统一合并到下一帧：逐卡 post 会让一窗卡片排几十个 Runnable
    private final List<ActionCard> pendingReposition = new ArrayList<>();
    private boolean repositionScheduled = false;

    private void scheduleReposition(ActionCard card) {
        if (!pendingReposition.contains(card)) pendingReposition.add(card);
        if (repositionScheduled) return;
        repositionScheduled = true;
        postOnAnimation(() -> {
            repositionScheduled = false;
            for (int i = 0, size = pendingReposition.size(); i < size; i++) {
                ActionCard c = pendingReposition.get(i);
                if (c.getParent() == this) updateCardPos(c);
            }
            pendingReposition.clear();
        });
    }

    // 批量挂载：一次布局代替逐张 addView 触发的 N 次全量 measure/layout（加载 O(N²) 的主因）。
    // 卡片先全部进树，再统一按视口摆放；suppressLayout 让中间过程不请求布局
    private void attachBatch(List<ActionCard> batch) {
        if (batch == null || batch.isEmpty()) return;
        suppressLayout(true);
        try {
            for (int i = 0, size = batch.size(); i < size; i++) {
                ActionCard card = batch.get(i);
                cards.put(card.getAction().getId(), card);
                addView(card);
            }
        } finally {
            suppressLayout(false);          // 只在这里 requestLayout 一次
        }
        if (cameraTransient) {
            // 临时态期间子 View 停在基准位置，平移量由 dispatchDraw 统一叠加
            for (int i = 0, size = batch.size(); i < size; i++) placeCardAtBase(batch.get(i));
        } else {
            updateCardsPos(batchMap(batch));
        }
        linkScene.markDirty();
    }

    // 临时态期间新加的卡：按临时态起点摆放（当前偏移里含临时平移量，直接写会叠两次）
    private void placeCardAtBase(ActionCard card) {
        Action action = card.getAction();
        Point pos = action.getPos();
        if (pos == null) return;
        float g = getScaleGridSize();
        if (card.getScaleX() != scale) card.setScaleX(scale);
        if (card.getScaleY() != scale) card.setScaleY(scale);
        card.updateCardPos(pos.x * g + cameraBaseOffsetX, pos.y * g + cameraBaseOffsetY);
        // 预取卡就在视口边上，值控件补建后再让它参与绘制，避免「先画一帧没有值控件的卡」
        card.setNeedDraw(true);
        card.ensureWidgets();
    }

    public void updateCardsPos() {
        updateCardsPos(cards);
    }

    // 临时态（平移手势/平移动画）里子 View 不重排，可见性只在收尾时统一重算；
    // 于是「被平移带进可见区」的卡会一直是隐藏状态，画面只剩连线。这里按当前画布平移量
    // 把进入可见区的隐藏卡重新点亮：卡片坐标不用改，它的显示位置由 dispatchDraw 的 translate 决定。
    // 反向（离开可见区）不在这里做——出界卡被父容器裁掉，收尾时按新偏移统一重算。
    private void revealCardsInViewport(float panDx, float panDy) {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;
        float left = -panDx;
        float top = -panDy;
        float right = left + width;
        float bottom = top + height;
        float g = getScaleGridSize();
        // 子 View 停在临时态起点，点亮后它会被落在「数据位置 + 本次基准」，判可见也得按这个位置算
        float baseX = cameraTransient ? cameraBaseOffsetX : offsetX;
        float baseY = cameraTransient ? cameraBaseOffsetY : offsetY;
        for (ActionCard card : cards.values()) {
            if (card == null || card.isNeedDraw()) continue;
            float cardWidth = card.getWidth() * scale;
            float cardHeight = card.getHeight() * scale;
            if (cardWidth <= 0f || cardHeight <= 0f) continue;
            // 隐藏卡的 getX/getY 可能停在更早一次的偏移上（窗外卡不刷新位置），
            // 拿陈旧坐标判可见性就是「该亮的不亮」；按数据位置 + 本次基准算它真正会落在哪里
            Point pos = card.getAction().getPos();
            if (pos == null) continue;
            float cardLeft = pos.x * g + baseX;
            float cardTop = pos.y * g + baseY;
            if (cardLeft < right && cardLeft + cardWidth > left
                    && cardTop < bottom && cardTop + cardHeight > top) {
                updateCardPos(card);
            }
        }
    }

    // ===== 相机事务 =====
    // 相机的三件套（offset/scale）只允许经这一对方法进出临时态；平移动画、手势拖动、缩放条
    // 都先 begin/commit 再改，这样「谁在临时态」「何时把偏移落到卡片」只有一个答案。

    // 进入临时态：只累加 offset，不动子 View，由 dispatchDraw 整体 translate
    private void beginCameraTransient() {
        if (cameraTransient) return;
        cameraTransient = true;
        cameraBaseOffsetX = offsetX;
        cameraBaseOffsetY = offsetY;
        // 临时态期间关阴影：投影合成是 RenderThread 的固定成本。SHADOW_OFF_DURING_PAN 置 false
        // 可整体对比「阴影常驻」时的表现（阴影切换本身是一次整屏变化，也会被看成闪）
        if (SHADOW_OFF_DURING_PAN) setCardsShadowEnabled(false);
    }

    // 退出临时态：把临时平移量一次性落到卡片上（视觉上连续，不跳）。
    // 连线用内容坐标构建，相机怎么动都不影响路径，所以这里不需要清任何连线缓存
    private void commitCameraTransient() {
        if (!cameraTransient) return;
        cameraTransient = false;
        updateCardsPos();               // 此时已退出临时态，偏移会真正写进卡片
        loader.reorderRemaining();      // 平移结束重排未物化队列
        // 预取（prefetchForPan）会把 lastRefreshVp 提前写成本次窗口：先停手再松手时偏移与预取时一致，
        // 不去重就会整段跳过窗口重算，最后一段进入视口的卡永远留在队列里（表现为「滑一下卡就没了」）
        lastRefreshVp.setEmpty();
        refreshMaterializedWindow();    // 虚拟化：按新视口重算窗口
        flushWindowQueue();             // 窗口被跳过/预算截断时也要把已入队的卡补出来
        restoreShadowsAfterSettle();    // 阴影单独占一帧恢复，别和上面的全量重排挤在同一帧
        logViewportGaps("commit");
    }

    // 阴影恢复排到下一帧：本帧已经做了全量重排 + 窗口刷新，再叠 N 张卡的投影重建必然掉帧
    private void restoreShadowsAfterSettle() {
        if (shadowRestoreScheduled) return;
        shadowRestoreScheduled = true;
        postOnAnimation(() -> {
            shadowRestoreScheduled = false;
            // 期间又进了临时态（新手势/动画接力），保持关闭，等那一次收尾再恢复
            if (cameraTransient) return;
            setCardsShadowEnabled(true);
        });
    }

    // 队列兜底：窗口重算被去重跳过或预算截断时，已入队的卡片不会被任何人取出来
    private void flushWindowQueue() {
        if (!virtualize || materializeQueue.isEmpty()) return;
        android.util.Log.d("BlueprintPerf", "flush queue=" + materializeQueue.size() + " cards=" + cards.size());
        scheduleMaterializeFlush();
    }

    // 视口里应该有卡、实际却没有视图（或视图停在隐藏态）的动作。正常应为 0，
    // 一旦打出来就说明「卡片被隐藏」——是判窗口还是掉 needDraw 一眼能看出来。
    // 「没有视图」只在队列已空时才可疑：物化是分帧的，刚换完窗口时排队的卡本来就还没建出来
    private void logViewportGaps(String where) {
        if (task == null || allActions.isEmpty() || !loader.isReady()) return;
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;
        float g = getScaleGridSize();
        boolean queued = !materializeQueue.isEmpty();
        List<String> gaps = null;
        for (int i = 0, size = allActions.size(); i < size; i++) {
            Action action = allActions.get(i);
            if (action == null) continue;
            actionWindowRect(action, g, windowTmpRect);
            if (windowTmpRect.isEmpty()) continue;
            if (!BlueprintWindow.intersects(0, 0, width, height,
                    windowTmpRect.left + offsetX, windowTmpRect.top + offsetY,
                    windowTmpRect.right + offsetX, windowTmpRect.bottom + offsetY)) continue;
            ActionCard card = cards.get(action.getId());
            if (card != null && card.isNeedDraw()) continue;
            if (card == null && queued) continue;
            if (gaps == null) gaps = new ArrayList<>();
            gaps.add(action.getId() + (card == null ? "(无视图)" : "(隐藏)"));
        }
        if (gaps != null) {
            android.util.Log.w("BlueprintPerf", "viewport gap@" + where + " " + gaps.size() + "/" + allActions.size()
                    + ": " + gaps.subList(0, Math.min(6, gaps.size())));
        }
    }

    // 相机只允许一个写者：新手势/缩放/缩放条开始时先停掉在途平移动画（收尾交给调用方决定）
    private void stopOffsetAnimation() {
        if (offsetAnimator == null) return;
        offsetAnimator.removeAllListeners();
        offsetAnimator.removeAllUpdateListeners();
        offsetAnimator.cancel();
        offsetAnimator = null;
    }

    // 边缘自动滚动的卡片更新合并到下一帧：高刷屏一次手势能产生上百个 MOVE 事件，
    // 每个事件都 O(N) 重排全部卡片是滑动卡顿的主因。偏移已在事件里累加，这里只按最新偏移刷一次。
    // 注意：缩放不能走这里（连线用新 scale 算、卡片还是旧坐标会闪），它必须当帧 updateCardsPos。
    private void scheduleCameraUpdate() {
        if (panUpdateScheduled) return;
        panUpdateScheduled = true;
        postOnAnimation(() -> {
            panUpdateScheduled = false;
            updateCardsPos();
            invalidate();
        });
    }

    public void updateCardsPos(Map<String, ActionCard> cards) {
        // 临时态期间卡片坐标就是「提交时的基准」，任何一处改动都会和 dispatchDraw 的平移叠两次
        if (cameraTransient) return;
        cards.values().forEach(card -> {
            updateCardPos(card);
            // ShowTextActionCard 的 bringToFront 语义是「挪到最底层」（removeView + addView(0)），
            // 用「是不是最顶层」判断永远成立：捏合时每个缩放事件都会把这张卡摘下来再挂回去，
            // 卡片因此逐帧重建显示列表、看起来在跳。只有确实还有普通卡排在它前面时才需要挪一次。
            if (card instanceof ShowTextActionCard && !isBehindOtherCards(card)) {
                card.bringToFront();
            }
        });
    }

    // 显示卡是否已经排在所有普通卡之后（即已经处于最底层，不需要再重排）
    private boolean isBehindOtherCards(ActionCard card) {
        int index = indexOfChild(card);
        if (index <= 0) return true;
        for (int i = 0; i < index; i++) {
            View child = getChildAt(i);
            if (child instanceof ActionCard && !(child instanceof ShowTextActionCard)) return false;
        }
        return true;
    }

    // 整图操作（截图/导出/全量物化）前强制刷新所有卡片坐标：
    // 平时离屏卡会跳过位置更新以省开销，这些卡片的位置是旧的，整图绘制前必须补齐
    private void updateCardsPosForce() {
        float g = getScaleGridSize();
        for (ActionCard card : cards.values()) {
            Action action = card.getAction();
            Point pos = action.getPos();
            if (card.getScaleX() != scale) card.setScaleX(scale);
            if (card.getScaleY() != scale) card.setScaleY(scale);
            card.updateCardPos(pos.x * g + offsetX, pos.y * g + offsetY);
            card.setNeedDraw(true);
        }
    }

    public ActionCard getActionCard(Action action) {
        return cards.get(action.getId());
    }

    private ActionCard getActionCard(float x, float y, boolean checkLock) {
        // 子 View 顺序就是绘制顺序（末尾在最上层），从后往前找即「最上面的卡优先」。
        // 不要每次事件都新建成表再按 indexOfChild 排序——卡片多时那是每事件的 O(N²logN) 开销，
        // 而 onInterceptTouchEvent 在「按下针脚拽线」这类手势里每个事件都会走到这里
        for (int i = getChildCount() - 1; i >= 0; i--) {
            View child = getChildAt(i);
            if (!(child instanceof ActionCard card)) continue;
            Action action = card.getAction();
            if (action == null || action.getPos() == null) continue;
            if (checkLock && action.isLocked()) continue;
            if (getCardArea(card, hitCardArea).contains(x, y)) return card;
        }
        return null;
    }

    public void focusCard(String actionId) {
        // 虚拟化下目标卡可能还没物化：先按需建出来再聚焦
        if (!cards.containsKey(actionId) && task != null) {
            Action action = actionById.get(actionId);
            if (action != null) {
                ActionCard card = factory.create(getContext(), task, action);
                cards.put(actionId, card);
                addView(card);
                updateCardPos(card);
                linkScene.markDirty();
            }
        }
        focusCard(cards.get(actionId));
    }

    public void focusCard(ActionCard card) {
        if (card == null) return;

        cleanSelectedCards();
        addSelectedCard(card);
        card.bringToFront();
        Action action = card.getAction();
        Point pos = action.getPos();
        float x = -pos.x * getScaleGridSize() + (getWidth() - card.getWidth() * scale) / 2f;
        float y = -pos.y * getScaleGridSize() + (getHeight() - card.getHeight() * scale) / 3f;
        // 走相机事务：动画期间只平移画布、不逐帧搬全部卡片，结束后再让目标卡闪一下
        animateOffsetTo(x, y, card::startFocusAnim);
    }

    public void addSelectedCard(Action action) {
        ActionCard card = getActionCard(action);
        if (card != null) addSelectedCard(card);
    }

    private void addSelectedCard(ActionCard card) {
        selectedCards.add(card);
        card.setSelected(true);
        refreshEditView();
    }

    public boolean removeSelectedCard(Action action) {
        ActionCard card = getActionCard(action);
        if (card != null) return removeSelectedCard(card);
        return false;
    }

    private boolean removeSelectedCard(ActionCard card) {
        boolean removed = selectedCards.remove(card);
        card.setSelected(false);
        refreshEditView();
        return removed;
    }

    public void cleanSelectedCards() {
        selectedCards.forEach(card -> card.setSelected(false));
        selectedCards.clear();
        refreshEditView();
    }

    private void refreshEditView() {
        // 框选等批量改选中时先不刷新，等整批改完再统一刷新
        if (batchSelecting) return;
        BlueprintView.tryShowFloatingToolBar(!selectedCards.isEmpty());
        refreshSavedGroupViews();
    }

    public void refreshPinView() {
        cards.forEach((id, card) -> card.getPinViews().forEach((pinId, pinView) -> {
            pinView.refreshCopyButton();
            // 坐标控件按当前屏幕重新解析像素（旋转后不能继续显示旧屏幕的值）
            pinView.refreshWidgetValue();
        }));
    }

    private RectF getCardArea(ActionCard card) {
        return getCardArea(card, new RectF());
    }

    // 复用输出矩形的版本：框选每帧要遍历全部卡片，别再逐卡分配
    private RectF getCardArea(ActionCard card, RectF out) {
        float gridSize = getScaleGridSize();
        Point cardPos = card.getAction().getPos();
        if (cardPos == null) {          // 绘制路径也会用到，别让脏数据把整帧绘制打崩
            out.setEmpty();
            return out;
        }
        // 拖动中的卡还带着不足一格的余量：框选/选中虚框要按它的视觉位置算，否则虚框落后卡片半格
        float restX = card.getDragRestX() * scale;
        float restY = card.getDragRestY() * scale;
        float cardX = cardPos.x * gridSize + restX;
        float cardY = cardPos.y * gridSize + restY;
        float cardWidth = card.getWidth() * scale;
        float cardHeight = card.getHeight() * scale;
        out.set(cardX, cardY, cardX + cardWidth, cardY + cardHeight);
        return out;
    }

    private RectF calculateCardsArea(Collection<ActionCard> cards) {
        List<PointF> points = new ArrayList<>();
        cards.forEach(card -> {
            RectF cardArea = getCardArea(card);
            points.add(new PointF(cardArea.left, cardArea.top));
            points.add(new PointF(cardArea.right, cardArea.bottom));
        });
        return DisplayUtil.getPointFsArea(points);
    }

    public float getScaleGridSize() {
        return gridSize * scale;
    }

    public float getGridSize() {
        return gridSize;
    }

    // 拖动开始时记录选中卡片的网格坐标
    private Map<String, Point> captureSelectedPositions() {
        Map<String, Point> positions = new LinkedHashMap<>();
        for (ActionCard card : selectedCards) {
            if (card == null || card.getAction() == null || card.getAction().getPos() == null) continue;
            positions.put(card.getAction().getId(), new Point(card.getAction().getPos()));
        }
        return positions;
    }

    // 一次拖动手势结束时对比坐标，有变化才记一条
    private void finishCardMove() {
        settleCardDragOffset();                 // 先把不足一格的视觉余量归零，卡片落到整格上
        Map<String, Point> before = dragStartPositions;
        dragStartPositions = null;
        if (before == null || undoManager == null || task == null) return;
        Map<String, Point> after = new LinkedHashMap<>();
        for (String id : before.keySet()) {
            Action action = task.getAction(id);
            if (action == null || action.getPos() == null) continue;
            after.put(id, new Point(action.getPos()));
        }
        if (!before.equals(after)) {
            undoManager.record(new MoveCardsCommand(this, task, before, after));
        }
    }

    // 缩放接管手势前把在途的编辑手势落定：拖动补一条撤销、拽线把已断开的连线记账，再清空手势上下文。
    // 不落定就交给 ScaleGestureDetector 的话，这次拖动的位移/断线既不会进历史，也会留在半路状态里
    private void settleTouchForScale() {
        if (touchState == TouchState.TOUCH_DRAG_CARD) {
            finishCardMove();                       // 位移已经写进动作坐标，补一条撤销记录
        } else if (touchState == TouchState.TOUCH_DRAG_LINK && pendingLinkBefore != null && touchedPin != null) {
            recordLinkChange(pendingLinkBefore, List.of(touchedPin.getPin()), "断开连线");
        }
        dragStartPositions = null;
        pendingLinkBefore = null;
        dragOnPin = null;
        touchedPin = null;
        longTouchHandler.removeCallbacksAndMessages(null);
        doubleTouchHandler.removeCallbacksAndMessages(null);
    }

    private Map<String, Map<String, String>> captureLinks(Collection<Pin> pins) {
        return PinLinkSnapshot.capture(task, pins);
    }

    private Map<String, Map<String, String>> captureLinks(Pin... pins) {
        List<Pin> list = new ArrayList<>();
        for (Pin pin : pins) {
            if (pin != null) list.add(pin);
        }
        return captureLinks(list);
    }

    // 对比操作前后的连线快照，有变化才记一条（先清后加由 LinkCommand 负责）
    private void recordLinkChange(Map<String, Map<String, String>> before,
                                  Collection<Pin> pins, String label) {
        if (before == null || undoManager == null || task == null) return;
        Map<String, Map<String, String>> after = captureLinks(pins);
        if (!before.equals(after)) {
            undoManager.record(new LinkCommand(task, before, after, label));
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        float x = event.getX();
        float y = event.getY();
        // 命中检测只在 DOWN 做一次：MOVE 复用按下时的卡片，避免每个事件都遍历全部卡片
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            PinView.commitActiveValueEdit();
            interceptCard = getActionCard(x - offsetX, y - offsetY, false);
        }
        if (!editable) return true;

        ActionCard card = interceptCard;
        if (card != null && card.isEmptyPosition(x - card.getX(), y - card.getY())) {
            return true;
        }
        return super.onInterceptTouchEvent(event);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // 新手势开始前先收尾上一次被打断的临时态/缩放态：这两类状态不能跨手势残留
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            stopOffsetAnimation();
            commitCameraTransient();
            cancelEdgeScroll();
            if (touchState == TouchState.TOUCH_SCALE) touchState = TouchState.TOUCH_NONE;
        }
        detector.onTouchEvent(event);
        if (touchState == TouchState.TOUCH_SCALE) {
            longTouchHandler.removeCallbacksAndMessages(null);
            doubleTouchHandler.removeCallbacksAndMessages(null);
            return true;
        }

        float gridSize = getScaleGridSize();
        float x = event.getX();
        float y = event.getY();
        float realX = x - offsetX;
        float realY = y - offsetY;

        // 被系统取消（来电/手势冲突）时画布还停在半路，必须把平移量归零并落到卡片上
        if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            cancelEdgeScroll();
            clearPressedState();
            commitCameraTransient();
            // 拖动/拽线被取消：已经发生的位移与断线也要进历史，否则状态永久丢失
            if (touchState == TouchState.TOUCH_DRAG_CARD) {
                finishCardMove();
            } else if (touchState == TouchState.TOUCH_DRAG_LINK && pendingLinkBefore != null && touchedPin != null) {
                recordLinkChange(pendingLinkBefore, List.of(touchedPin.getPin()), "断开连线");
                pendingLinkBefore = null;
            }
        }

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                // 点画布任意位置收起暂存面板
                if (savedGroupPanelOpen) {
                    savedGroupPanelOpen = false;
                    refreshSavedGroupViews();
                }
                if (onCanvasTouchListener != null) onCanvasTouchListener.run();
                startX = x;
                startY = y;
                realStartX = realX;
                realStartY = realY;

                lastX = x;
                lastY = y;
                dragTracker.start(realX, realY);
                touchX = x;
                touchY = y;

                touchState = TouchState.TOUCH_BACKGROUND;
                touchedCard = null;
                touchedPin = null;
                selectedLinks.clear();
                movingTouch = false;
                dragStartPositions = null;
                pendingLinkBefore = null;

                longTouchHandler.removeCallbacksAndMessages(null);

                if (editable) {
                    CachedPin cachedPin = findCachedPin(x, y);
                    if (cachedPin != null) {
                        if (cachedPin.isDragPin()) {
                            touchState = TouchState.TOUCH_PIN;
                            touchedPin = cachedPin.getTouchedPin();
                        } else {
                            touchState = TouchState.TOUCH_DRAG_LINK;
                            touchedPin = cachedPin.getTouchedPin();
                            selectedLinks.putAll(cachedPin.getSelectedLinks());
                        }
                        removeCachePin(cachedPin);
                    } else {
                        ActionCard card = getActionCard(realX, realY, true);
                        if (card != null) {
                            touchState = TouchState.TOUCH_CARD;
                            touchedCard = card;

                            card.bringToFront();
                            PinView pinView = card.getLinkAblePinView(x - card.getX(), y - card.getY());
                            if (pinView != null) {
                                touchState = TouchState.TOUCH_PIN;
                                touchedPin = pinView;
                            }
                        }
                    }
                }

                // 按下态高亮：按住卡片/针脚时先给一层视觉反馈，开始拖动或抬手立即撤掉
                pressedCard = touchedCard;
                pressedPin = touchState == TouchState.TOUCH_PIN ? touchedPin : null;

                switch (touchState) {
                    case TOUCH_BACKGROUND -> {
                        if (!editable) break;
                        longTouchHandler.postDelayed(() -> {
                            touchState = TouchState.TOUCH_SELECT_AREA;
                            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        }, LONG_TOUCH_TIME);
                    }

                    case TOUCH_PIN -> longTouchHandler.postDelayed(() -> {
                        clearPressedState();
                        Pin pin = touchedPin.getPin();
                        if (pin.isLinked()) {
                            touchState = TouchState.TOUCH_DRAG_LINK;
                            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                            selectedLinks.putAll(pin.getLinks());
                            if (undoManager != null) pendingLinkBefore = captureLinks(pin);
                            pin.clearLinks(task);
                        }

                        Pin linkedPin = pin.getLinkedPin(task);
                        if (linkedPin == null) return;
                        Action action = task.getAction(linkedPin.getOwnerId());
                        if (action == null) return;

                        touchState = TouchState.TOUCH_NONE;
                        focusCard(action.getId());
                    }, LONG_TOUCH_TIME);
                }
            }
            case MotionEvent.ACTION_MOVE -> {
                touchX = x;
                touchY = y;
                // 起拖门槛用系统的触摸 slop（约 8dp），不要拿一整格当门槛：
                // 格子在高密度屏上是一整段（12dp≈42px），拿它当门槛会让卡片先「按住不动」再跳一格
                int touchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                if (Math.abs(x - startX) > touchSlop || Math.abs(y - startY) > touchSlop) movingTouch = true;

                if (movingTouch) {
                    longTouchHandler.removeCallbacksAndMessages(null);
                    clearPressedState();        // 开始拖动后不再保留按下态

                    switch (touchState) {
                        case TOUCH_BACKGROUND -> touchState = TouchState.TOUCH_DRAG_BACKGROUND;
                        case TOUCH_CARD -> {
                            touchState = TouchState.TOUCH_DRAG_CARD;
                            if (!selectedCards.contains(touchedCard)) {
                                cleanSelectedCards();
                                addSelectedCard(touchedCard);
                            }
                            // 一次手势记一条：起点在真正开始拖动时取
                            if (dragStartPositions == null) dragStartPositions = captureSelectedPositions();
                            // 起步前已经走掉的那段 slop 不再补给卡片：拖动基准从这里重新算，卡片不跳
                            dragTracker.start(realX, realY);
                        }
                        case TOUCH_PIN -> {
                            touchState = TouchState.TOUCH_DRAG_PIN;
                            cleanSelectedCards();
                        }
                    }
                }

                // 边缘自动滚动只在真正拖动的状态里做：缩放/空态下会把画布无谓地滚走。
                // 指针停在边缘带里时按帧推进（见 edgeScrollTick），不再按 MOVE 事件固定位移
                updateEdgeScroll();

                switch (touchState) {
                    case TOUCH_DRAG_BACKGROUND -> {
                        // 拖拽期间不搬任何子 View：只累加偏移，dispatchDraw 里整体 translate 画布，
                        // 抬手指时再一次性把偏移落到卡片上。子卡 display list 全程命中缓存。
                        beginCameraTransient();
                        offsetX += x - lastX;
                        offsetY += y - lastY;
                        lastX = x;
                        lastY = y;
                        // 平移窗口外的新卡按方向预取：临时期不刷新窗口，否则长距离滑动松手才补卡
                        prefetchForPan();
                        invalidate();
                    }

                    case TOUCH_SELECT_AREA -> updateSelectArea(x, y);

                    case TOUCH_DRAG_CARD -> moveSelectedCardsByPointer(x, y);

                    case TOUCH_DRAG_PIN, TOUCH_DRAG_LINK -> updateDragOnPin(x, y);
                }
            }

            case MotionEvent.ACTION_POINTER_UP -> {
                // 两指缩放到一指：把平移基准交还给剩下的那根手指，否则它会按缩放前的坐标算出一大段位移；
                // 缩放结束后剩余手指继续平移画布，手感与地图一致
                int remainIndex = -1;
                for (int i = 0; i < event.getPointerCount(); i++) {
                    if (i != event.getActionIndex()) {
                        remainIndex = i;
                        break;
                    }
                }
                if (remainIndex >= 0 && touchState == TouchState.TOUCH_NONE) {
                    startX = lastX = event.getX(remainIndex);
                    startY = lastY = event.getY(remainIndex);
                    touchX = lastX;
                    touchY = lastY;
                    realStartX = lastX - offsetX;
                    realStartY = lastY - offsetY;
                    dragTracker.start(realStartX, realStartY);
                    movingTouch = false;
                    touchState = TouchState.TOUCH_DRAG_BACKGROUND;
                }
            }

            case MotionEvent.ACTION_UP -> {
                cancelEdgeScroll();
                clearPressedState();
                longTouchHandler.removeCallbacksAndMessages(null);

                switch (touchState) {
                    case TOUCH_BACKGROUND -> {
                        cleanSelectedCards();
                        // LOD 下点一下代理卡：把这一张物化成真实卡片，其余仍是代理
                        if (lodMode) materializeLodCardAt(x, y);
                    }

                    case TOUCH_DRAG_BACKGROUND -> {
                        // 先把画布平移量归零，再把最终偏移一次性写进所有卡片（视觉上连续，不跳）
                        commitCameraTransient();
                    }

                    case TOUCH_CARD -> {
                        if (!removeSelectedCard(touchedCard)) {
                            if (selectedCards.size() == 1) {
                                cleanSelectedCards();
                            }
                            addSelectedCard(touchedCard);
                        }
                    }

                    case TOUCH_PIN -> {
                        doubleTouchHandler.removeCallbacksAndMessages(null);
                        if (lastTouchedPin == touchedPin) {
                            Pin pin = touchedPin.getPin();
                            if (pin.isLinked()) {
                                Map<String, Map<String, String>> before = captureLinks(pin);
                                pin.clearLinks(task);
                                recordLinkChange(before, List.of(pin), "断开连线");
                            }
                            lastTouchedPin = null;
                        } else {
                            lastTouchedPin = touchedPin;
                            doubleTouchHandler.postDelayed(() -> {
                                if (lastTouchedPin != null) focusPinLink(lastTouchedPin);
                                lastTouchedPin = null;
                            }, LONG_TOUCH_TIME);
                        }
                    }

                    case TOUCH_DRAG_CARD -> finishCardMove();

                    case TOUCH_DRAG_PIN, TOUCH_DRAG_LINK -> {
                        boolean movingLink = touchState == TouchState.TOUCH_DRAG_LINK;
                        Pin sourcePin = touchedPin == null ? null : touchedPin.getPin();
                        List<Pin> involved = new ArrayList<>();
                        if (sourcePin != null) involved.add(sourcePin);

                        ActionCard card = cacheBoxArea.contains(x, y) ? null : getActionCard(realX, realY, false);
                        if (card != null) involved.addAll(card.getAction().getPins());

                        // 长按拽线时源针脚已被清空，用清空前快照作 before；目标针脚的旧链现在补进来
                        Map<String, Map<String, String>> before;
                        if (movingLink && pendingLinkBefore != null) {
                            before = PinLinkSnapshot.copy(pendingLinkBefore);
                        } else if (sourcePin != null) {
                            before = captureLinks(sourcePin);
                        } else {
                            before = new LinkedHashMap<>();
                        }
                        for (Pin pin : involved) {
                            String key = PinLinkSnapshot.key(pin);
                            if (key != null) before.putIfAbsent(key, new HashMap<>(pin.getLinks()));
                        }

                        if (cacheBoxArea.contains(x, y)) {
                            // 拖动到缓存面板上
                            addCachePin();
                        } else if (card != null) {
                            boolean handled = false;
                            PinView pinView = card.getLinkAblePinView(x - card.getX(), y - card.getY());
                            if (pinView != null) {
                                Pin pin = pinView.getPin();
                                if (!movingLink) {
                                    if (pin.linkAble(sourcePin)) {
                                        pin.mutualAddLink(task, sourcePin);
                                        handled = true;
                                    }
                                } else {
                                    handled = pin.addLinks(task, selectedLinks);
                                }
                            }

                            if (!handled) tryLinkTouchPin(card.getAction());
                        } else {
                            showActionSelector();
                        }

                        // 无论成功、落到缓存还是弹选择框，都按前后快照记一条（挪线断掉也要能撤）
                        recordLinkChange(before, involved, movingLink ? "移动连线" : "连线");
                        pendingLinkBefore = null;
                    }
                }
                // 兜底：缩放/空态收尾时若还留着临时态（例如先抬起的是第二根手指），这里统一提交
                commitCameraTransient();
                touchState = TouchState.TOUCH_NONE;
                lastX = 0;
                lastY = 0;
            }
        }
        invalidate();
        return true;
    }

    // ===== 拖动中的边缘自动滚动 =====

    // 拖动状态下指针停在边缘带里：按帧推画布（越靠边越快），不依赖 MOVE 事件频率
    private void updateEdgeScroll() {
        if (!isEdgeScrollState(touchState) || (edgeScrollStepX() == 0 && edgeScrollStepY() == 0)) {
            cancelEdgeScroll();
            return;
        }
        if (edgeScrollScheduled) return;
        edgeScrollScheduled = true;
        postDelayed(edgeScrollRunnable, BlueprintEdgeScroll.INTERVAL_MS);
    }

    private void cancelEdgeScroll() {
        if (!edgeScrollScheduled) return;
        edgeScrollScheduled = false;
        removeCallbacks(edgeScrollRunnable);
    }

    private boolean isEdgeScrollState(TouchState state) {
        return state == TouchState.TOUCH_DRAG_CARD || state == TouchState.TOUCH_DRAG_PIN
                || state == TouchState.TOUCH_DRAG_LINK || state == TouchState.TOUCH_SELECT_AREA;
    }

    private float edgeScrollStepX() {
        return BlueprintEdgeScroll.step(touchX, getWidth(), DisplayUtil.dp2px(getContext(), BlueprintEdgeScroll.ZONE_DP),
                DisplayUtil.dp2px(getContext(), BlueprintEdgeScroll.MIN_STEP_DP), DisplayUtil.dp2px(getContext(), BlueprintEdgeScroll.MAX_STEP_DP));
    }

    private float edgeScrollStepY() {
        return BlueprintEdgeScroll.step(touchY, getHeight(), DisplayUtil.dp2px(getContext(), BlueprintEdgeScroll.ZONE_DP),
                DisplayUtil.dp2px(getContext(), BlueprintEdgeScroll.MIN_STEP_DP), DisplayUtil.dp2px(getContext(), BlueprintEdgeScroll.MAX_STEP_DP));
    }

    // 每帧推进一次：先推画布，再按当前拖动状态把结果落到卡片/框选上，下一帧到来前重新排队
    private void edgeScrollTick() {
        edgeScrollScheduled = false;
        if (!isEdgeScrollState(touchState)) return;

        float stepX = edgeScrollStepX();
        float stepY = edgeScrollStepY();
        if (stepX == 0 && stepY == 0) return;

        // 这里不走相机临时态：拖动中的命中检测与卡片坐标都要按新偏移立即生效，
        // 子 View 的批量重排交给下一帧的 scheduleCameraUpdate
        offsetX += stepX;
        offsetY += stepY;
        switch (touchState) {
            case TOUCH_DRAG_CARD -> moveSelectedCardsByPointer(touchX, touchY);
            case TOUCH_DRAG_PIN, TOUCH_DRAG_LINK -> updateDragOnPin(touchX, touchY);
            case TOUCH_SELECT_AREA -> updateSelectArea(touchX, touchY);
            default -> {
            }
        }
        scheduleCameraUpdate();

        edgeScrollScheduled = true;
        postDelayed(edgeScrollRunnable, BlueprintEdgeScroll.INTERVAL_MS);
    }

    // 框选：起点固定在按下位置，终点跟随指针（内容坐标）；批量改选中只刷新一次工具栏
    private void updateSelectArea(float x, float y) {
        batchSelecting = true;
        cleanSelectedCards();
        selectArea.set(realStartX, realStartY, x - offsetX, y - offsetY);
        selectArea.sort();
        cards.values().forEach(card -> {
            getCardArea(card, hotCardArea);
            if (hotCardArea.intersect(selectArea)) addSelectedCard(card);
        });
        batchSelecting = false;
        refreshEditView();
    }

    // 选中卡片按网格跟随指针：位移取整写进动作坐标，普通拖动与边缘滚动共用
    private void moveSelectedCardsByPointer(float x, float y) {
        // 指尖在屏幕坐标里的位置：内容坐标 × 缩放 + 偏移，与卡片位置的坐标系一致。
        // 换算交给 CardDragMath.Tracker：它按「屏幕格距 = 内容网格 × 缩放」折算整格与余量，
        // 拿未缩放的内容网格折算会让卡片以 scale 倍速跟手（默认 0.75 → 慢四分之一，越拖越落后）
        float targetX = x - offsetX;
        float targetY = y - offsetY;
        dragTracker.update(targetX, targetY, gridSize, scale);
        int dx = dragTracker.getDx();
        int dy = dragTracker.getDy();
        if (dx != 0 || dy != 0) {
            selectedCards.forEach(card -> {
                Action action = card.getAction();
                if (action.isLocked()) return;
                Point pos = action.getPos();
                if (dx != 0) pos.x += dx;
                if (dy != 0) pos.y += dy;
            });
        }

        // 视觉位置 = 整格位置 + 不足一格的余量（屏幕像素）：卡片贴着指尖连续走，
        // 不再「等满一格才跳一次」；数据坐标仍是整格，撤销/落盘只看整格
        dragRestX = dragTracker.getRestX();
        dragRestY = dragTracker.getRestY();
        // 锁定的卡不参与位移：余量也不能叠上去，否则它会在格上左右微晃
        selectedCards.forEach(card -> {
            if (card == null || card.getAction() == null || card.getAction().isLocked()) return;
            updateCardPos(card, dragRestX, dragRestY);
        });
    }

    // 拖动结束时把不足一格的视觉余量归零：数据位置已经是整格，卡片落回格心
    private void settleCardDragOffset() {
        if (dragRestX == 0f && dragRestY == 0f) return;
        dragRestX = 0f;
        dragRestY = 0f;
        for (ActionCard card : selectedCards) {
            if (card == null || card.getAction() == null || card.getAction().getPos() == null) continue;
            updateCardPos(card);
        }
    }

    // 拖动针脚时刷新落点针脚：命中可连线的针脚才高亮，换目标时给一次触感
    private void updateDragOnPin(float x, float y) {
        lastX = x;
        lastY = y;
        PinView tmpDragOnPin = dragOnPin;
        dragOnPin = null;
        ActionCard card = getActionCard(x - offsetX, y - offsetY, true);
        if (card != null) {
            PinView currPosPinView = card.getLinkAblePinView(x - card.getX(), y - card.getY());
            if (currPosPinView != null && isTouchLinkablePin(touchState, currPosPinView.getPin())) {
                dragOnPin = currPosPinView;
            }
        }
        if (dragOnPin != null && dragOnPin != tmpDragOnPin) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }
    }

    public boolean isTouchLinkablePin(TouchState touchState, Pin pin) {
        if (!pin.linkAble(task)) return false;

        if (touchState == TouchState.TOUCH_DRAG_PIN) {
            if (touchedPin == null) return false;
            Pin touchPin = touchedPin.getPin();
            return pin.linkAble(task) && pin.linkAble(touchPin);
        } else if (touchState == TouchState.TOUCH_DRAG_LINK) {
            if (selectedLinks.isEmpty()) return false;
            boolean flag = true;
            for (Map.Entry<String, String> entry : selectedLinks.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue();
                ActionCard actionCard = cards.get(value);
                if (actionCard == null) continue;
                PinView pinView = actionCard.getPinView(key);
                if (pinView == null) continue;
                if (!pinView.getPin().linkAble(pin)) {
                    flag = false;
                    break;
                }
            }
            return flag;
        }
        return false;
    }

    public Pin getTouchLinkblePin(TouchState touchState, Action action) {
        for (Pin pin : action.getPins()) {
            if (isTouchLinkablePin(touchState, pin)) {
                return pin;
            }
        }
        return null;
    }

    private void tryLinkTouchPin(Action action) {
        tryLinkTouchPin(touchState, action);
    }

    public void tryLinkTouchPin(TouchState touchState, Action action) {
        Pin linkblePin = getTouchLinkblePin(touchState, action);
        if (linkblePin == null) return;

        Pin p = touchedPin.getPin();

        if (touchState == TouchState.TOUCH_DRAG_PIN) {
            linkblePin.mutualAddLink(task, p);
        } else if (touchState == TouchState.TOUCH_DRAG_LINK) {
            linkblePin.addLinks(task, selectedLinks);
        }
    }

    private void showActionSelector() {
        TouchState touchState = this.touchState;
        float lastX = this.lastX;
        float lastY = this.lastY;

        Pin pin = touchedPin.getPin();
        if (touchState == TouchState.TOUCH_DRAG_PIN) {
            pin = new Pin(pin.getValue(), 0, pin.isOut());
        } else {
            pin = new Pin(pin.getValue(), 0, !pin.isOut());
        }

        actionDialog = new SelectActionByPinDialog(getContext(), task, pin, action -> {
            ActionCard card = addCard(action);
            if (card != null) {
                // 同步类动作 addCard 可能换成副本，后续连线/定位必须用真正入卡的对象
                Action added = card.getAction();
                // 新卡与连线是两步：先记加卡，再单独记连线
                List<Pin> involved = new ArrayList<>(added.getPins());
                if (touchedPin != null) involved.add(touchedPin.getPin());
                Map<String, Map<String, String>> before = captureLinks(involved);
                tryLinkTouchPin(touchState, added);
                recordLinkChange(before, involved, "连线");
                added.setPos((int) ((lastX - offsetX) / getScaleGridSize()), (int) ((lastY - offsetY) / getScaleGridSize()));
                updateCardPos(card);
            }
            if (actionDialog != null) actionDialog.dismiss();
        });
        actionDialog.show();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        // 尺寸就绪后重算首批上限：setTask 时可能还没有宽高，按 0 个可见卡算会把窗口压到最小
        if (virtualize && !loader.isReady()) loader.setLimit(computeWindowLimit());
        loader.onLayoutReady();                 // 首次拿到尺寸后启动
        if (changed) {
            updateCardsPos();
        }
        // 注意：不要在这里调 refreshMaterializedWindow()。它内部 addView/removeView 会触发
        // requestLayout，从 onLayout 里调会形成「布局→物化/回收→再布局」死循环。
        // 视口窗口只在「加载就绪」与「平移/缩放结束」时刷新。
    }

    // 导出区域与还原用的现场
    private float captureScale, captureOffsetX, captureOffsetY;

    public static class CaptureContext {
        public float left, top;
        public int width, height;
    }

    // 所有连线的绘制包围盒（含曲线弯出去的部分），没有连线时返回 null
    private RectF calculateLinkBounds() {
        RectF total = null;
        RectF temp = new RectF();
        for (ActionCard card : cards.values()) {
            Action action = card.getAction();
            if (action == null) continue;

            for (Pin pin : action.getPins()) {
                PinView startView = card.getPinView(pin.getId());
                if (startView == null) continue;

                for (Map.Entry<String, String> link : pin.getLinks().entrySet()) {
                    ActionCard targetCard = cards.get(link.getValue());
                    if (targetCard == null) continue;

                    PinView endView = targetCard.getPinView(link.getKey());
                    if (endView == null) continue;

                    Path path = calculateLinkPath(startView, endView);
                    path.computeBounds(temp, true);
                    if (total == null) total = new RectF(temp);
                    else total.union(temp);
                }
            }
        }
        return total;
    }

    /**
     * 准备导出：切到原始比例并算出整张图的区域。
     * 会改动卡片位置，必须在 UI 线程调用；之后用 {@link #drawCaptureBand} 在后台逐带绘制。
     */
    public CaptureContext prepareTaskCapture() {
        cleanSelectedCards();
        // 导出要整张图的真实卡片：先退出 LOD（不然只有代理，导出会得到空图）
        exitLodMode();
        materializeAll();                      // 虚拟化：截图/导出需整张图，先把全部卡片物化
        // 导出在后台线程逐带绘制，连线列表必须在这里（UI 线程）定稿
        linkScene.rebuild(cards);
        capturing = true;                      // 整张图导出：连线不做视口裁剪

        captureScale = scale;
        captureOffsetX = offsetX;
        captureOffsetY = offsetY;

        // 还原为未缩放大小，按真实尺寸导出
        scale = 1;
        offsetX = 0;
        offsetY = 0;
        updateCardsPosForce();

        // 计算所有卡片的绘制区域，并并上连线的真实包围盒：
        // 连线是贝塞尔曲线，会弯出卡片范围，只按卡片包围盒留边仍会被裁
        RectF area = calculateCardsArea(cards.values());
        RectF linkBounds = calculateLinkBounds();
        if (linkBounds != null) area.union(linkBounds);
        float padding = gridSize * 2;
        area.inset(-padding, -padding);

        // 这里不能把区域左上角再写进 offset：卡片坐标本身就在内容坐标系里，
        // 对齐交给 drawCaptureBand 的 translate，否则内容会整体偏一段、边缘被裁
        offsetX = 0;
        offsetY = 0;
        updateCardsPosForce();

        CaptureContext context = new CaptureContext();
        context.left = area.left;
        context.top = area.top;
        context.width = Math.max(1, (int) Math.ceil(area.width()));
        context.height = Math.max(1, (int) Math.ceil(area.height()));
        return context;
    }

    // 导出结束后恢复原来的缩放与偏移，必须在 UI 线程调用
    public void restoreTaskCapture() {
        capturing = false;
        scale = captureScale;
        offsetX = captureOffsetX;
        offsetY = captureOffsetY;
        updateCardsPos();
        // 导出期间为了整张图把全部卡片都物化了：收尾按视口窗口收回，避免截图后一窗上千张卡留在树上
        lastRefreshVp.setEmpty();
        refreshMaterializedWindow();
    }

    // 绘制其中一条横带
    public void drawCaptureBand(Canvas canvas, CaptureContext context, int bandTop) {
        canvas.drawColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorSurface));
        canvas.translate(-context.left, -(context.top + bandTop));
        dispatchDraw(canvas);
    }

    /**
     * 绘制背景网格：按 10 格一组分「细线 / 粗线 / 中心线」三档批量绘制，
     * 缩得过小时步长按 10 倍降级（LOD），避免每帧成千上万次 drawLine。
     *
     * @param canvas   画布
     * @param startX   内容原点在屏幕上的 X（相机 offset，含临时态平移）
     * @param startY   内容原点在屏幕上的 Y
     * @param gridSize 缩放后的网格步长
     */
    private void drawBackground(Canvas canvas, float startX, float startY, float gridSize) {
        int width = canvas.getWidth();
        int height = canvas.getHeight();
        if (gridSize <= 0 || width <= 0 || height <= 0) return;

        float minStep = DisplayUtil.dp2px(getContext(), BlueprintGrid.MIN_STEP_DP);
        int lod = BlueprintGrid.lodLevel(gridSize, minStep);
        float step = BlueprintGrid.step(gridSize, minStep);

        // 竖线数 + 横线数，各留一格余量；三档共用容量上限，不够时扩容复用
        int columns = (int) Math.ceil(width / step) + 3;
        int rows = (int) Math.ceil(height / step) + 3;
        int capacity = (columns + rows + 8) * 4;    // 上下各多留一格，避免边界多出一两条线时越界
        gridThinLines = ensureLines(gridThinLines, capacity);
        gridBigLines = ensureLines(gridBigLines, capacity);
        gridCenterLines = ensureLines(gridCenterLines, 16);

        int thinCount = 0, bigCount = 0, centerCount = 0;
        // 网格线锚定内容原点：屏幕位置 = 原点 + n * 步长，n == 0 是中心线，n % 10 == 0 是粗线
        int colMin = (int) Math.floor((0f - startX) / step) - 1;
        int colMax = (int) Math.ceil((width - startX) / step) + 1;
        for (int n = colMin; n <= colMax; n++) {
            float x = startX + n * step;
            if (n == 0) {
                gridCenterLines[centerCount++] = x;
                gridCenterLines[centerCount++] = 0;
                gridCenterLines[centerCount++] = x;
                gridCenterLines[centerCount++] = height;
            } else if (n % BlueprintGrid.BIG_EVERY == 0) {
                gridBigLines[bigCount++] = x;
                gridBigLines[bigCount++] = 0;
                gridBigLines[bigCount++] = x;
                gridBigLines[bigCount++] = height;
            } else {
                gridThinLines[thinCount++] = x;
                gridThinLines[thinCount++] = 0;
                gridThinLines[thinCount++] = x;
                gridThinLines[thinCount++] = height;
            }
        }

        int rowMin = (int) Math.floor((0f - startY) / step) - 1;
        int rowMax = (int) Math.ceil((height - startY) / step) + 1;
        for (int n = rowMin; n <= rowMax; n++) {
            float y = startY + n * step;
            if (n == 0) {
                gridCenterLines[centerCount++] = 0;
                gridCenterLines[centerCount++] = y;
                gridCenterLines[centerCount++] = width;
                gridCenterLines[centerCount++] = y;
            } else if (n % BlueprintGrid.BIG_EVERY == 0) {
                gridBigLines[bigCount++] = 0;
                gridBigLines[bigCount++] = y;
                gridBigLines[bigCount++] = width;
                gridBigLines[bigCount++] = y;
            } else {
                gridThinLines[thinCount++] = 0;
                gridThinLines[thinCount++] = y;
                gridThinLines[thinCount++] = width;
                gridThinLines[thinCount++] = y;
            }
        }

        // 三档各一次 drawLines：细线随 LOD 级数渐隐，粗线与中心线保持原样
        gridPaint.setStrokeWidth(BlueprintGrid.THIN_STROKE);
        gridPaint.setAlpha(BlueprintGrid.thinAlpha(lod));
        canvas.drawLines(gridThinLines, 0, thinCount, gridPaint);

        gridPaint.setStrokeWidth(BlueprintGrid.BIG_STROKE);
        gridPaint.setAlpha(BlueprintGrid.BASE_ALPHA);
        canvas.drawLines(gridBigLines, 0, bigCount, gridPaint);

        gridPaint.setStrokeWidth(BlueprintGrid.CENTER_STROKE);
        canvas.drawLines(gridCenterLines, 0, centerCount, gridPaint);

        // 还原默认状态，别给后面的绘制留脏状态
        gridPaint.setStrokeWidth(1);
    }

    // 网格缓冲区按需扩容：容量翻倍增长，避免每帧重新分配
    private static float[] ensureLines(float[] lines, int required) {
        if (lines.length >= required) return lines;
        int size = Math.max(required, lines.length * 2);
        return new float[size];
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        Trace.beginSection("scene.draw");                   // Step 0 打点：画布绘制
        // 两个网格步长：屏幕单位（背景/框选虚线用）与内容单位（连线路径与线宽用，不乘缩放）
        float scaledGrid = getScaleGridSize();
        float contentGrid = gridSize;
        drawBackground(canvas, offsetX, offsetY, scaledGrid);

        // 画布的临时平移量：子 View 停在基准坐标，手势/动画期间只让这个量在变
        float panDx = cameraTransient ? offsetX - cameraBaseOffsetX : 0;
        float panDy = cameraTransient ? offsetY - cameraBaseOffsetY : 0;

        // LOD：低缩放/多卡同屏时没有真实卡片，网格背景之后直接画代理卡与近似连线，
        // 只把「点开过」的少数卡片（子 View）叠在上面（它们同样停在基准坐标，需要叠加画布平移）
        if (lodMode && !capturing) {
            drawLodScene(canvas);
            canvas.save();
            if (panDx != 0 || panDy != 0) canvas.translate(panDx, panDy);
            super.dispatchDraw(canvas);
            canvas.restore();
            drawPressedState(canvas);
            Trace.endSection();
            return;
        }

        // 连线用内容坐标：content → screen = content × scale + offset（临时平移已经在 offset 里）
        if (capturing) {
            linkViewport.set(-CAPTURE_VIEWPORT, -CAPTURE_VIEWPORT, CAPTURE_VIEWPORT, CAPTURE_VIEWPORT);
        } else {
            float left = LinkGeometry.toContent(0, offsetX, 0, scale);
            float top = LinkGeometry.toContent(0, offsetY, 0, scale);
            float right = LinkGeometry.toContent(getWidth(), offsetX, 0, scale);
            float bottom = LinkGeometry.toContent(getHeight(), offsetY, 0, scale);
            linkViewport.set(left, top, right, bottom);
            // 线宽/圆角会溢出路径包围盒，留一格（内容单位）余量
            linkViewport.inset(-contentGrid, -contentGrid);
        }
        // 临时态只平移画布、不重排子 View：平移后进入可见区的卡必须在这里重新点亮，
        // 否则它还是 needDraw=false（空显示列表），滑到哪里都只剩连线
        if (!capturing) revealCardsInViewport(panDx, panDy);

        // 背景按屏幕坐标画完；连线按「当前 offset」的内容坐标画，子 View 按「临时态起点 + 画布平移量」画。
        // 注意：连线不能画在临时态平移里——那层平移是给停在起点的子 View 补的，
        // 连线自己已经用当前 offset 摆位，叠加两次会让滑动期间连线相对卡片多走一段（松手才对齐）。
        // 连线圆角用内容单位（= 网格），缩放只改画布矩阵，建一次就够
        if (linkCornerEffect == null) {
            linkCornerEffect = new CornerPathEffect(contentGrid * CardLayoutHelper.CORNER_GRID_COUNT / 2f);
        }
        // 连线场景：内容坐标 + 索引 + 同色合并；成员一变就重建（每帧不再遍历卡片/针脚/连线）
        ensureLinkScene();
        canvas.save();
        canvas.translate(offsetX, offsetY);
        canvas.scale(scale, scale);
        linkScene.draw(canvas, linkPaint, contentGrid, linkViewport, selectedCards,
                linkCornerEffect, selectedLinkFilter, capturing);
        canvas.restore();

        // 临时态期间子 View 一个都不动，只有这个 translate 在变，父层不需要重录子卡 display list
        canvas.save();
        if (panDx != 0 || panDy != 0) canvas.translate(panDx, panDy);

        // 拖动针脚，要么连线，要么挪线（端点来自屏幕坐标，单独在屏幕坐标下画）
        if (touchedPin != null && (touchState == TouchState.TOUCH_DRAG_PIN || touchState == TouchState.TOUCH_DRAG_LINK)) {
            if (dragCornerGridSize != scaledGrid) {
                dragCornerGridSize = scaledGrid;
                dragCornerEffect = new CornerPathEffect(scaledGrid * CardLayoutHelper.CORNER_GRID_COUNT / 2f);
            }
            linkPaint.setPathEffect(dragCornerEffect);
            linkPaint.setColor(colorPrimaryInverse);
            // 临时线画在屏幕坐标里，线宽也得显式给：linkPaint 是共用的，没现成连线时
            // LinkScene 会提前返回、把线宽留在默认的 0（发丝线），拖出来的线会细得看不见
            linkPaint.setStrokeWidth(scaledGrid / 4f);

            if (dragOnPin != null) {
                Pin pin = dragOnPin.getPin();
                if (touchedPin.getPin().isSameClass(pin)) {
                    linkPaint.setShader(null);
                    linkPaint.setColor(touchedPin.getPinColor());
                } else {
                    // 拖拽中的临时线每帧端点都在变，不走缓存
                    PointF startPoint = touchedPin.getSlotPosInLayout(scale, linkStartTmp);
                    PointF endPoint = dragOnPin.getSlotPosInLayout(scale, linkEndTmp);
                    int c1 = touchedPin.getPinColor(), c2 = dragOnPin.getPinColor();
                    linkPaint.setShader(new LinearGradient(startPoint.x, startPoint.y, endPoint.x, endPoint.y, c1, c2, Shader.TileMode.CLAMP));
                    linkPaint.setColor(Color.WHITE);
                }
            }

            if (touchState == TouchState.TOUCH_DRAG_PIN) {
                canvas.drawPath(calculateLinkPath(touchedPin), linkPaint);
            } else {
                for (Map.Entry<String, String> entry : selectedLinks.entrySet()) {
                    String key = entry.getKey();
                    String value = entry.getValue();
                    ActionCard actionCard = cards.get(value);
                    if (actionCard == null) continue;
                    PinView pinView = actionCard.getPinView(key);
                    if (pinView == null) continue;

                    canvas.drawPath(calculateLinkPath(pinView), linkPaint);
                }
            }
            linkPaint.setShader(null);
            linkPaint.setColorFilter(null);
        }

        super.dispatchDraw(canvas);
        canvas.restore();

        // 按下态高亮：画在卡片之上、框选虚框之下
        drawPressedState(canvas);

        // 框选
        if (touchState == TouchState.TOUCH_SELECT_AREA || !selectedCards.isEmpty()) {
            // 虚线 PathEffect 只随缩放（网格步长）变化，绘制路径里不再每帧 new
            if (selectEffectGridSize != scaledGrid) {
                selectEffectGridSize = scaledGrid;
                selectDashEffect = new DashPathEffect(new float[]{scaledGrid, scaledGrid}, 0);
                selectCornerEffect = new CornerPathEffect(scaledGrid * CardLayoutHelper.CORNER_GRID_COUNT / 2f);
                selectPathEffect = new ComposePathEffect(selectCornerEffect, selectDashEffect);
            }
            linkPaint.setPathEffect(selectPathEffect);
            linkPaint.setColor(colorPrimaryVariant);
            // 虚框画在屏幕坐标里，线宽必须显式给：linkPaint 是共用的，画完连线时它停在「内容网格/4」，
            // 而任务里一条连线都没有时 LinkScene 会提前返回、线宽留在默认的 0，
            // 结果同一份代码在不同任务里画出来的虚框一会儿粗一会儿是发丝线
            linkPaint.setStrokeWidth(scaledGrid / 4f);
            if (touchState == TouchState.TOUCH_SELECT_AREA) {
                selectLinkArea.set(selectArea);
            } else {
                selectLinkArea.set(calculateCardsArea(selectedCards));
                selectLinkArea.left -= scaledGrid;
                selectLinkArea.top -= scaledGrid;
                selectLinkArea.right += scaledGrid;
                selectLinkArea.bottom += scaledGrid;
            }
            // 框选线的区域来自内容坐标（action.pos * 网格），offset 本身就是内容原点在屏幕上的位置；
            // 临时态期间卡片由 dispatchDraw 的 translate 平移，这段平移已经包含在 offset 里，
            // 再叠 panDx/panDy 会让虚框比卡片多走一段（滑动时虚框与卡片逐渐分离）
            selectLinkArea.offset(offsetX, offsetY);
            canvas.drawRect(selectLinkArea, linkPaint);
        }
        Trace.endSection();
    }

    private Path calculateLinkPath(PinView start, PinView end) {
        PointF startPoint = start.getSlotPosInLayout(scale);
        PointF endPoint = end.getSlotPosInLayout(scale);
        return CardLayoutHelper.calculateLinkPath(getScaleGridSize(), startPoint, endPoint, start.getPin().isVertical());
    }

    // 连线场景按需重建：卡片增删或连线变化才会标脏，纯平移/缩放不动它
    private void ensureLinkScene() {
        if (capturing) return;              // 导出在后台线程绘制，重建必须留在 UI 线程
        if (linkScene.isDirty()) linkScene.rebuild(cards);
    }

    /** 连线关系变了（连上/断开）：标脏，下一帧重建成新列表 */
    public void markLinkSceneDirty() {
        linkScene.markDirty();
        markLodDirty();
        invalidate();
    }

    // 按下态高亮：只覆盖当前按住的卡片与针脚热区，抬手/开始拖动立即清除
    private void drawPressedState(Canvas canvas) {
        if (pressedCard == null || pressedCard.getParent() != this) return;
        Action action = pressedCard.getAction();
        Point pos = action == null ? null : action.getPos();
        if (pos == null) return;

        float g = getScaleGridSize();
        float left = pos.x * g + offsetX;
        float top = pos.y * g + offsetY;
        pressedCardArea.set(left, top, left + pressedCard.getWidth() * scale, top + pressedCard.getHeight() * scale);
        float radius = pressedCard.getRadius() * scale;
        canvas.drawRoundRect(pressedCardArea, radius, radius, pressedCardPaint);

        if (pressedPin == null || pressedPin.getCard() != pressedCard) return;
        pressedCard.getPinHitArea(pressedPin, pressedPinArea);
        pressedPinArea.offset(left, top);
        canvas.drawRoundRect(pressedPinArea, radius, radius, pressedPinPaint);
    }

    // 清除按下态；状态没变就不重绘
    private void clearPressedState() {
        if (pressedCard == null && pressedPin == null) return;
        pressedCard = null;
        pressedPin = null;
        invalidate();
    }

    // 平移期间关阴影是性能取舍（投影合成是 RenderThread 的固定成本），但这个开关本身会让
    // 整屏在抬手那一帧发生一次「阴影集体出现」的变化，被看成闪。置 false 即阴影常驻，便于对比
    private static final boolean SHADOW_OFF_DURING_PAN = true;

    // 平移期间关闭可见卡片的硬件阴影，松手恢复；离屏卡本来就是透明且不绘制，直接跳过
    private void setCardsShadowEnabled(boolean enabled) {
        for (ActionCard card : cards.values()) {
            if (card == null || !card.isNeedDraw()) continue;
            card.setShadowEnabled(enabled);
        }
    }

    private Path calculateLinkPath(PinView pinView) {
        PointF pos = pinView.getSlotPosInLayout(scale);
        if (pinView.getPin().isOut()) {
            return CardLayoutHelper.calculateLinkPath(getScaleGridSize(), pos, new PointF(lastX, lastY), pinView.getPin().isVertical());
        } else {
            return CardLayoutHelper.calculateLinkPath(getScaleGridSize(), new PointF(lastX, lastY), pos, pinView.getPin().isVertical());
        }
    }

    public void checkCards() {
        if (!Looper.getMainLooper().isCurrentThread()) return;
        if (checkCardsPending) return;                 // 合并连续请求，错误 Toast 只弹一次
        checkCardsPending = true;
        post(() -> {
            checkCardsPending = false;
            runCheckCards();
        });
    }

    // 只校验可见卡片：离屏卡要么还没物化，要么马上要被回收，校验它们纯属白花时间
    private void runCheckCards() {
        Trace.beginSection("scene.check");
        int count = 0;
        for (ActionCard card : cards.values()) {
            if (card == null || !card.isNeedDraw()) continue;
            if (!card.check()) count++;
        }
        Trace.endSection();
        showCheckErrorTips(count);
    }

    // 卡片进入视口后补一次校验：按批合并到下一帧之后，避免快速平移时逐卡校验
    private void scheduleCheckCard(ActionCard card) {
        checkPendingCards.add(card);
        if (checkPendingScheduled) return;
        checkPendingScheduled = true;
        postDelayed(() -> {
            checkPendingScheduled = false;
            int count = 0;
            for (ActionCard pending : checkPendingCards) {
                if (pending == null || pending.getParent() != this || !pending.isNeedDraw()) continue;
                if (!pending.check()) count++;
            }
            checkPendingCards.clear();
            showCheckErrorTips(count);
        }, 300);
    }

    private void showCheckErrorTips(int errorCount) {
        if (errorCount <= 0) return;
        Toast.makeText(getContext(), getContext().getString(R.string.card_check_error_tips, errorCount), Toast.LENGTH_SHORT).show();
    }

    public void syncCards() {
        if (!Looper.getMainLooper().isCurrentThread()) return;
        if (syncCardsPending) return;                  // 连续 save 只跑一次
        syncCardsPending = true;
        post(() -> {
            syncCardsPending = false;
            runSyncCards();
        });
    }

    private void runSyncCards() {
        for (ActionCard card : cards.values()) {
            Action action = card.getAction();
            if (action instanceof SyncAction syncAction) {
                syncAction.sync(task);
                card.refreshCardInfo();
            }
        }
    }

    public void initCacheBoxArea(View areaView, ViewGroup cacheBox) {
        this.cacheBox = cacheBox;

        int[] viewLocation = new int[2];
        int[] layoutLocation = new int[2];

        areaView.getLocationInWindow(viewLocation);
        getLocationInWindow(layoutLocation);

        int x = viewLocation[0] - layoutLocation[0];
        int y = viewLocation[1] - layoutLocation[1];
        cacheBoxArea = new RectF(x, y, x + areaView.getWidth(), y + areaView.getHeight());
    }

    private CachedPin findCachedPin(float x, float y) {
        for (CachedPin cachedPin : cachedPins) {
            View slotDragBox = cachedPin.getPinView().getSlotDragBox();
            int[] pinLocation = new int[2];
            slotDragBox.getLocationInWindow(pinLocation);
            if (new RectF(pinLocation[0], pinLocation[1], pinLocation[0] + slotDragBox.getWidth(), pinLocation[1] + slotDragBox.getHeight()).contains(x, y)) {
                return cachedPin;
            }
        }
        return null;
    }

    private void addCachePin() {
        if (cachedPins.size() >= 4) return;

        PinCachedView pinView = new PinCachedView(getContext(), touchedPin.getPin());
        DisplayUtil.setViewHeight(pinView, (int) DisplayUtil.dp2px(getContext(), 102));
        CachedPin cachedPin = new CachedPin(pinView, touchedPin, selectedLinks);
        cachedPins.add(cachedPin);

        cacheBox.addView(pinView);
    }

    private void removeCachePin(CachedPin cachedPin) {
        cachedPins.remove(cachedPin);
        cacheBox.removeView(cachedPin.getPinView());
    }

    private void clearCachePins() {
        for (CachedPin cachedPin : cachedPins) {
            cacheBox.removeView(cachedPin.getPinView());
        }
        cachedPins.clear();
    }

    public Task getTask() {
        return task;
    }

    public float getScale() {
        return scale;
    }

    public void setEditable(boolean editable) {
        this.editable = editable;
    }

    public boolean isEditable() {
        return editable;
    }

    public void setUndoManager(BlueprintUndoManager undoManager) {
        this.undoManager = undoManager;
    }

    // 撤销/重做后统一刷新：模型已改，视图走现有 TaskSaver 监听链，再主动落盘
    public boolean undo() {
        if (!editable || undoManager == null) return false;
        PinView.commitActiveValueEdit();   // 先把手上的值编辑落成命令，避免撤销后 task.save 又记一条
        boolean done = undoManager.undo();
        if (done) afterHistoryChange();
        return done;
    }

    public boolean redo() {
        if (!editable || undoManager == null) return false;
        PinView.commitActiveValueEdit();
        boolean done = undoManager.redo();
        if (done) afterHistoryChange();
        return done;
    }

    private void afterHistoryChange() {
        if (task == null) return;
        updateCardsPos();
        invalidate();
        checkCards();
        task.save();
    }

    // ===== 撤销记录点 =====

    public void recordPinValue(Pin pin, PinBase before, PinBase after) {
        if (undoManager == null || task == null) return;
        undoManager.record(new PinValueCommand(task, pin, before, after));
    }

    public void recordPinAdded(Action action, int index, Pin pin) {
        if (undoManager == null || task == null) return;
        undoManager.record(PinAddRemoveCommand.added(task, action, index, pin));
    }

    public void recordPinsAdded(Action action, int startIndex, List<Pin> pins) {
        if (undoManager == null || task == null || pins.isEmpty()) return;
        undoManager.record(PinAddRemoveCommand.addedBatch(task, action, startIndex, pins));
    }

    // 删除可能连带移除成对/相邻针脚：按删除前顺序找出所有被移除的针脚一起记录
    public void recordPinsRemoved(Action action, List<Pin> beforePins, Map<String, Map<String, String>> links) {
        if (undoManager == null || task == null) return;
        Set<String> remain = new HashSet<>();
        for (Pin pin : action.getPins()) remain.add(pin.getId());
        List<PinAddRemoveCommand.RemovedPin> removed = new ArrayList<>();
        for (int i = 0; i < beforePins.size(); i++) {
            Pin pin = beforePins.get(i);
            if (pin == null || remain.contains(pin.getId())) continue;
            removed.add(new PinAddRemoveCommand.RemovedPin(i, pin, links.get(pin.getId())));
        }
        if (removed.isEmpty()) return;
        undoManager.record(PinAddRemoveCommand.removed(task, action, removed));
    }

    public void recordPinReorder(Action action, List<Pin> before, List<Pin> after) {
        if (undoManager == null || task == null) return;
        undoManager.record(new PinReorderCommand(this, task, action, before, after));
    }

    public void recordActionLock(List<Action> actions, List<Boolean> beforeValues) {
        if (undoManager == null || task == null || actions == null || actions.isEmpty()) return;
        List<Action> valid = new ArrayList<>();
        List<Object> before = new ArrayList<>();
        List<Object> after = new ArrayList<>();
        for (int i = 0; i < actions.size(); i++) {
            Action action = actions.get(i);
            if (action == null) continue;
            boolean beforeValue = i < beforeValues.size() && Boolean.TRUE.equals(beforeValues.get(i));
            if (beforeValue == action.isLocked()) continue;
            valid.add(action);
            before.add(beforeValue);
            after.add(action.isLocked());
        }
        if (valid.isEmpty()) return;
        undoManager.record(new PropertyCommand(this, task, PropertyCommand.Field.LOCKED, valid, before, after));
    }

    public void recordActionExpand(Action action, Action.ExpandType before) {
        if (undoManager == null || task == null || action == null || before == action.getExpandType()) return;
        undoManager.record(new PropertyCommand(this, task, PropertyCommand.Field.EXPAND_TYPE,
                List.of(action), List.of(before), List.of(action.getExpandType())));
    }

    public void recordActionDescription(Action action, String before) {
        if (undoManager == null || task == null || action == null) return;
        if (Objects.equals(before, action.getDescription())) return;
        undoManager.record(new PropertyCommand(this, task, PropertyCommand.Field.DESCRIPTION,
                List.of(action), java.util.Collections.singletonList(before),
                java.util.Collections.singletonList(action.getDescription())));
    }

    public void recordShowTextSize(ShowTextAction action, Point before) {
        if (undoManager == null || task == null || action == null || before == null) return;
        Point after = action.getSize();
        if (after == null || before.equals(after)) return;
        undoManager.record(new PropertyCommand(this, task, PropertyCommand.Field.SHOW_TEXT_SIZE,
                List.of(action), List.of(new Point(before)), List.of(new Point(after))));
    }

    // 全部动作坐标快照（自动排列用）
    public Map<String, Point> capturePositions() {
        Map<String, Point> positions = new LinkedHashMap<>();
        if (task == null) return positions;
        for (Action action : task.getActions()) {
            if (action == null || action.getPos() == null) continue;
            positions.put(action.getId(), new Point(action.getPos()));
        }
        return positions;
    }

    public void recordArrange(Map<String, Point> before) {
        if (undoManager == null || task == null || before == null) return;
        Map<String, Point> after = capturePositions();
        if (before.equals(after)) return;
        undoManager.record(new ArrangeCommand(this, task, before, after));
    }

    // 撤销加卡：模型与视图一起移除；命令内部复用，不重建对象
    public void removeActionForUndo(Action action) {
        if (action == null || task == null) return;
        String id = action.getId();
        if (task.getAction(id) == action) {
            action.getPins().forEach(pin -> pin.clearLinks(task));
            task.removeAction(id);
        }
        allActions.removeIf(a -> a != null && id.equals(a.getId()));
        actionById.remove(id);
        removeQueuedAction(id);
        cardPool.remove(id);
        ActionCard card = cards.remove(id);
        if (card != null) {
            selectedCards.remove(card);
            removeView(card);
            card.setAlpha(1f);
        }
        linkScene.markDirty();
        pruneSavedGroupsOnCardRemoved(id);
        if (card != null) refreshEditView();
    }

    // 重做加卡：必须加回命令记录的原对象（后续连线/属性命令都按这个对象的 id 引用），
    // 同时保留唯一卡与同步检查
    public ActionCard redoAddAction(Action action) {
        if (action == null || task == null) return null;
        if (task.getAction(action.getId()) != null) return null;
        if (action.hasFlag(Action.SINGLE_IN_TASK) && !task.getActions(action.getClass()).isEmpty()) {
            Toast.makeText(getContext(), R.string.blueprint_undo_single_conflict, Toast.LENGTH_SHORT).show();
            return null;
        }
        if (action instanceof SyncAction syncAction) syncAction.sync(task);
        task.addAction(action);
        if (!allActions.contains(action)) allActions.add(action);
        actionById.put(action.getId(), action);
        linkScene.markDirty();
        if (virtualize && !isActionInViewport(action)) return null;
        ActionCard card = newCard(action);
        cards.put(action.getId(), card);
        addView(card);
        updateCardPos(card);
        return card;
    }

    // 撤销删卡：先按原对象加回任务，视口内再建视图；唯一卡冲突时跳过
    public boolean restoreAction(Action action) {
        if (action == null || task == null) return false;
        if (task.getAction(action.getId()) != null) return false;
        if (action.hasFlag(Action.SINGLE_IN_TASK) && !task.getActions(action.getClass()).isEmpty()) {
            Toast.makeText(getContext(), R.string.blueprint_undo_single_conflict, Toast.LENGTH_SHORT).show();
            return false;
        }
        task.addAction(action);
        if (!allActions.contains(action)) allActions.add(action);
        actionById.put(action.getId(), action);
        linkScene.markDirty();
        if (!virtualize || isActionInViewport(action)) {
            ActionCard card = factory.create(getContext(), task, action);
            cards.put(action.getId(), card);
            addView(card);
            updateCardPos(card);
            // 撤销恢复不走淡入：动画与后续 updateCardsPos 的 alpha 管理竞争会出现长时间透明的卡
            card.setAlpha(1f);
        }
        return true;
    }

    // 针脚顺序变化后整卡重建视图：各动态针脚卡片的适配器顺序由 action.pins 驱动
    public void rebuildCardView(Action action) {
        if (action == null || task == null) return;
        String id = action.getId();
        ActionCard old = cards.remove(id);
        boolean selected = old != null && selectedCards.remove(old);
        if (old != null) {
            old.animate().cancel();
            removeView(old);
        }
        // 虚拟化下未物化的卡片不用处理，进入视口时会按新顺序重建
        if (old == null && virtualize) return;
        ActionCard card = factory.create(getContext(), task, action);
        cards.put(id, card);
        addView(card);
        updateCardPos(card);
        linkScene.markDirty();
        if (selected) {
            card.setSelected(true);
            selectedCards.add(card);
        }
        if (card instanceof ShowTextActionCard && indexOfChild(card) != getChildCount() - 1) {
            card.bringToFront();
        }
        if (selected) refreshEditView();
        invalidate();
    }

    private boolean isActionInViewport(Action action) {
        if (getWidth() <= 0 || getHeight() <= 0) return true;
        Point pos = action.getPos();
        if (pos == null) return true;
        float g = getScaleGridSize();
        RectF area = new RectF(pos.x * g, pos.y * g, pos.x * g + 3 * g, pos.y * g + 2 * g);
        RectF viewport = new RectF(-offsetX, -offsetY, getWidth() - offsetX, getHeight() - offsetY);
        return RectF.intersects(viewport, area);
    }

    public boolean isLoaded() {
        return loader.isReady() || restored;
    }

    public void whenLoaded(Runnable r) {
        if (restored) r.run();
        else loader.whenLoaded(r);
    }

    public void focusCardWhenReady(String actionId) {
        if (restored) {
            focusCard(actionId);
            return;
        }
        loader.prioritize(actionId);                        // 目标卡插队
        loader.whenLoaded(() -> focusCard(actionId));       // 就绪后定位，取代 postDelayed(100)
    }

    public List<Action> getSelectedActions() {
        List<Action> actions = new ArrayList<>();
        for (ActionCard card : selectedCards) {
            actions.add(card.getAction());
        }
        return actions;
    }

    public List<Action> getSelectedActionsCopy() {
        Map<String, Action> actionMap = new HashMap<>();
        Map<String, Action> copiedActionMap = new HashMap<>();

        for (ActionCard card : selectedCards) {
            Action action = card.getAction();
            actionMap.put(action.getId(), action);
            Action copiedAction = action.newCopy();
            copiedActionMap.put(copiedAction.getUid(), copiedAction);
        }

        for (ActionCard card : selectedCards) {
            Action action = card.getAction();
            Action copiedAction = copiedActionMap.get(action.getUid());
            if (copiedAction == null) continue;
            for (Pin pin : action.getPins()) {
                if (!pin.isLinked()) continue;
                Pin copiedPin = copiedAction.getPinByUid(pin.getUid());
                if (copiedPin == null) continue;
                for (Map.Entry<String, String> entry : pin.getLinks().entrySet()) {
                    String pinId = entry.getKey();
                    String actionId = entry.getValue();
                    Action linkedAction = actionMap.get(actionId);
                    if (linkedAction == null) continue;
                    Pin linkedPin = linkedAction.getPinById(pinId);
                    if (linkedPin == null) continue;
                    Action linkedCopiedAction = copiedActionMap.get(linkedAction.getUid());
                    if (linkedCopiedAction == null) continue;
                    Pin linkedCopiedPin = linkedCopiedAction.getPinByUid(linkedPin.getUid());
                    if (linkedCopiedPin == null) continue;
                    copiedPin.directAddLink(linkedCopiedPin);
                    linkedCopiedPin.directAddLink(copiedPin);
                }
            }
        }

        List<Action> actions = new ArrayList<>();
        for (Action action : copiedActionMap.values()) {
            action.setUid(UUID.randomUUID().toString());
            actions.add(action);
        }
        return actions;
    }

    @Override
    public void onCreate(Task task) {

    }

    @Override
    public void onUpdate(Task task) {
        syncCards();
        checkCards();
    }

    @Override
    public void onRemove(Task task) {
        checkCards();
    }

    @Override
    public void onCreate(Variable var) {

    }

    @Override
    public void onUpdate(Variable var) {
        syncCards();
    }

    @Override
    public void onRemove(Variable var) {
        checkCards();
    }

    private static class TaskEditLayoutInfo {
        private static final float DEFAULT_OFFSET = DisplayUtil.dp2px(MainApplication.getInstance(), 5 * GRID_DP_SIZE);
        private float scale = 0.75f;
        private float offsetX = DEFAULT_OFFSET;
        private float offsetY = DEFAULT_OFFSET;

        public float getScale() {
            return scale;
        }

        public void setScale(float scale) {
            this.scale = scale;
        }

        public float getOffsetX() {
            return offsetX;
        }

        public void setOffsetX(float offsetX) {
            this.offsetX = offsetX;
        }

        public float getOffsetY() {
            return offsetY;
        }

        public void setOffsetY(float offsetY) {
            this.offsetY = offsetY;
        }
    }

    private static class CachedPin {
        private final PinCachedView pinView;
        private final PinView touchedPin;
        private final Map<String, String> selectedLinks = new HashMap<>();

        public CachedPin(PinCachedView pinView, PinView touchedPin, Map<String, String> selectedLinks) {
            this.pinView = pinView;
            this.touchedPin = touchedPin;
            if (selectedLinks != null) this.selectedLinks.putAll(selectedLinks);
        }

        public PinCachedView getPinView() {
            return pinView;
        }

        public PinView getTouchedPin() {
            return touchedPin;
        }

        public Map<String, String> getSelectedLinks() {
            return selectedLinks;
        }

        public boolean isDragPin() {
            return selectedLinks.isEmpty();
        }
    }
}
