package top.bogey.touch_tool.ui.blueprint.canvas;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinType;
import top.bogey.touch_tool.bean.pin.special_pin.AlwaysShowPin;
import top.bogey.touch_tool.bean.pin.special_pin.NotShowPin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.BlueprintGrid;
import top.bogey.touch_tool.ui.blueprint.CardLayoutHelper;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionByPinDialog;
import top.bogey.touch_tool.utils.DisplayUtil;

/**
 * 蓝图 Canvas 画布：按「点击助手M」APK 的方式自绘卡片、针脚与连线。
 * <p>
 * 加载：进入时一次性建好全部卡片的布局盒（{@link CanvasCard}/{@link CanvasPinRow}），
 * 绘制时只画与视口相交的卡片，连线逐条做包围盒裁剪；几何/连线路径按坐标版本缓存，
 * 模型变化后 {@link #refresh()} 统一失效重建。
 * <p>
 * 交互：单指拖动空白平移、双指缩放、拖动卡片、拖针脚连线、长按菜单、长按空白框选。
 */
public class BlueprintCanvasView extends View {
    public interface UiListener {
        // 经典编辑器（值编辑、任务代码等仍走原页面）
        void onClassicEdit();

        void onRunTask();
    }

    // 与卡片布局保持一致的基准尺寸（dp）
    private static final float PAD = 8f;
    private static final float ROW_H = 36f;
    private static final float SLOT_SIZE = 18f;
    private static final float TITLE_H = 26f;
    private static final float DESC_H = 24f;
    private static final float STRIP_H = 40f;
    private static final float CARD_MIN_W = 144f;
    private static final float CARD_MAX_W = 720f;
    private static final float CARD_RADIUS = 12f;
    private static final float COL_MIN_W = 96f;
    private static final float ICON_SIZE = 22f;

    private static final float MIN_SCALE = 0.2f;
    private static final float MAX_SCALE = 2f;
    private static final long LONG_PRESS_MS = 380L;
    private static final long PAN_CAPTURE_DELAY = 120L;
    private static final float TOUCH_SLOP_DP = 4f;
    private static final float PIN_HIT_DP = 14f;
    private static final float LINK_CORNER_GRID = 1f;
    private static final int LINK_CACHE_LIMIT = 1024;

    private static final int TOUCH_NONE = 0;
    private static final int TOUCH_PAN = 1;
    private static final int TOUCH_CARD = 2;
    private static final int TOUCH_PIN = 3;
    private static final int TOUCH_SELECT = 4;

    private final float gridSize;
    private final float density;

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint descPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pinPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selectPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF tmpRect = new RectF();
    private final RectF viewport = new RectF();
    private final Path tmpPath = new Path();
    private final PointF tmpStart = new PointF();
    private final PointF tmpEnd = new PointF();

    private float[] gridThin = new float[0];
    private float[] gridBig = new float[0];
    private float[] gridCenter = new float[0];

    private final Map<String, CanvasCard> cardCache = new HashMap<>();
    private final Map<String, CanvasPinRow> rowCache = new HashMap<>();
    private final Map<String, Object[]> linkCache = new HashMap<>();
    private final Map<Integer, Drawable> iconCache = new HashMap<>();
    private final Map<String, String> ellipsizeCache = new HashMap<>();
    private final android.text.TextPaint ellipsizePaint = new android.text.TextPaint();
    private final List<CanvasCard> ordered = new ArrayList<>();

    private final Set<String> selected = new LinkedHashSet<>();
    private final ScaleGestureDetector scaleDetector;
    private final CanvasUndoManager undoManager;
    private Runnable historyListener;

    private Task task;
    private boolean editable = true;
    private UiListener listener;

    private float offsetX, offsetY;
    private float scale = 0.75f;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Bitmap panBitmap;
    private final Paint panPaint = new Paint();
    private float panOffsetX, panOffsetY, panScale = 1f;
    private int touchState = TOUCH_NONE;
    private float downX, downY, lastX, lastY;
    private boolean moved;
    private boolean longPressFired;
    private CanvasCard pressedCard;
    private CanvasPinRow pressedRow;
    private String dragCardId;
    private Pin dragPin;
    private CanvasPinRow dragTargetRow;
    private final Map<String, Point> dragStartPositions = new HashMap<>();
    private int appliedCellsX, appliedCellsY;

    // 针脚长按排序
    private boolean pressedSlot;
    private boolean reordering;
    private Pin reorderPin;
    private List<String> reorderBeforeIds;
    private boolean marquee;
    private final RectF marqueeRect = new RectF();

    private final Runnable longPressRunnable = new Runnable() {
        @Override
        public void run() {
            if (moved) return;
            longPressFired = true;
            if (pressedSlot && pressedRow != null) {
                showPinMenu(pressedRow);
            } else if (pressedRow != null && pressedCard != null) {
                startReorder(pressedCard, pressedRow);
            } else if (pressedCard != null) {
                showCardMenu(pressedCard);
            } else {
                marquee = true;
                marqueeRect.setEmpty();
            }
        }
    };

    public BlueprintCanvasView(Context context) {
        this(context, null);
    }

    public BlueprintCanvasView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        gridSize = dp(12f);
        setWillNotDraw(false);
        setFocusable(true);

        initPaints();

        undoManager = new CanvasUndoManager(this::notifyHistoryChanged);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(@NonNull ScaleGestureDetector detector) {
                applyScale(scale * detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, getResources().getDisplayMetrics());
    }

    private void initPaints() {
        panPaint.setFilterBitmap(false);
        panPaint.setAntiAlias(false);
        gridPaint.setStrokeWidth(0.5f);
        gridPaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOutlineVariant));
        gridPaint.setAlpha(80);

        cardPaint.setStyle(Paint.Style.FILL);
        titlePaint.setTextSize(sp(16f));
        titlePaint.setTypeface(Typeface.DEFAULT_BOLD);
        descPaint.setTextSize(sp(12f));
        pinPaint.setTextSize(sp(12f));
        valuePaint.setTextSize(sp(12f));

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(1f);

        selectPaint.setStyle(Paint.Style.STROKE);
        selectPaint.setStrokeWidth(dp(2f));
        selectPaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorPrimaryVariant));

        focusPaint.setStyle(Paint.Style.STROKE);
        focusPaint.setStrokeWidth(dp(1.5f));
        focusPaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorPrimaryVariant));

        linkPaint.setStyle(Paint.Style.STROKE);
        linkPaint.setStrokeCap(Paint.Cap.ROUND);
        linkPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    // ===== 对外 API =====

    public void setTask(Task task) {
        this.task = task;
        this.scale = 1f;
        // 顶部工具条是覆盖在画布上的，初始留出空间避免第一张卡被压住
        offsetX = dp(8f);
        offsetY = dp(56f);
        selected.clear();
        undoManager.clear();
        invalidatePanCache();
        refresh();
    }

    public Task getTask() {
        return task;
    }

    // 工具栏「加卡」：放在当前视口中心，并记一条可撤销的添加命令
    public void addActionAtViewCenter(Action action) {
        if (task == null || action == null) return;
        float cx = (getWidth() / 2f - offsetX) / scale;
        float cy = (getHeight() / 2f - offsetY) / scale;
        action.setPos(Math.round(cx / gridSize), Math.round(cy / gridSize));
        if (action.hasFlag(Action.SINGLE_IN_TASK) && !task.getActions(action.getClass()).isEmpty()) {
            Toast.makeText(getContext(), R.string.custom_action_single_error, Toast.LENGTH_SHORT).show();
            return;
        }
        task.addAction(action);
        undoManager.record(new CanvasUndoManager.ActionCommand(task, action, true, this::refresh));
        task.save();
        refresh();
    }

    public void setEditable(boolean editable) {
        this.editable = editable;
    }

    public void setUiListener(UiListener listener) {
        this.listener = listener;
    }

    public float getScaleValue() {
        return scale;
    }

    public void setScaleValue(float value) {
        applyScale(value, getWidth() / 2f, getHeight() / 2f);
    }

    public int getSelectedCount() {
        return selected.size();
    }

    public void setHistoryListener(Runnable listener) {
        historyListener = listener;
        notifyHistoryChanged();
    }

    private void notifyHistoryChanged() {
        if (historyListener != null) historyListener.run();
    }

    public boolean canUndo() {
        return undoManager.canUndo();
    }

    // 任务代码整树替换后历史失效
    public void clearHistory() {
        undoManager.clear();
    }

    public boolean canRedo() {
        return undoManager.canRedo();
    }

    public String undoLabel() {
        return undoManager.undoLabel();
    }

    public String redoLabel() {
        return undoManager.redoLabel();
    }

    public boolean undo() {
        if (!undoManager.undo()) return false;
        cleanupSelection();
        return true;
    }

    public boolean redo() {
        if (!undoManager.redo()) return false;
        cleanupSelection();
        return true;
    }

    private void cleanupSelection() {
        selected.removeIf(id -> task == null || task.getAction(id) == null);
        invalidate();
    }

    public List<Action> getSelectedActions() {
        List<Action> actions = new ArrayList<>();
        for (String id : selected) {
            Action action = task == null ? null : task.getAction(id);
            if (action != null) actions.add(action);
        }
        return actions;
    }

    /**
     * 模型变化后的统一失效：几何、行、连线路径全部重建（对齐 APK 的 z1()）。
     */
    public void refresh() {
        cardCache.clear();
        rowCache.clear();
        linkCache.clear();
        ellipsizeCache.clear();
        invalidatePanCache();
        ordered.clear();
        if (task != null) {
            for (Action action : task.getActions()) {
                CanvasCard card = buildCard(action);
                cardCache.put(action.getId(), card);
                ordered.add(card);
            }
        }
        invalidate();
    }

    private CanvasCard getCard(Action action) {
        CanvasCard card = cardCache.get(action.getId());
        if (card == null && task != null) {
            card = buildCard(action);
            cardCache.put(action.getId(), card);
            ordered.add(card);
        }
        return card;
    }

    // ===== 布局：把一张卡算成局部坐标的盒子 =====

    private CanvasCard buildCard(Action action) {
        CanvasCard card = new CanvasCard(action);
        card.titleText = action.getTitle();
        card.descText = action.getDescription();
        ActionInfo info = ActionInfo.getActionInfo(action.getType());
        if (info != null && info.getIcon() != 0) {
            card.icon = getContext().getDrawable(info.getIcon());
        }

        List<Pin> verticalIn = new ArrayList<>();
        List<Pin> verticalOut = new ArrayList<>();
        List<Pin> horizontalIn = new ArrayList<>();
        List<Pin> horizontalOut = new ArrayList<>();
        for (Pin pin : action.getPins()) {
            if (!visiblePin(pin, action)) continue;
            if (pin.isVertical()) {
                (pin.isOut() ? verticalOut : verticalIn).add(pin);
            } else {
                (pin.isOut() ? horizontalOut : horizontalIn).add(pin);
            }
        }

        float buttonArea = dp(26f) * 4f + dp(4f);
        float titleWidth = 0f;
        if (!TextUtils.isEmpty(card.titleText)) {
            titleWidth = titlePaint.measureText(card.titleText) + dp(ICON_SIZE) + dp(PAD) + buttonArea;
        } else {
            titleWidth = buttonArea + dp(PAD);
        }
        float descWidth = TextUtils.isEmpty(card.descText) ? 0f : descPaint.measureText(card.descText);

        float leftColumn = 0f;
        for (Pin pin : horizontalIn) {
            leftColumn = Math.max(leftColumn, measureRow(pin));
        }
        float rightColumn = 0f;
        for (Pin pin : horizontalOut) {
            rightColumn = Math.max(rightColumn, measureRow(pin));
        }
        leftColumn = Math.max(leftColumn, dp(COL_MIN_W));
        rightColumn = Math.max(rightColumn, dp(COL_MIN_W));

        int verticalCount = Math.max(verticalIn.size(), verticalOut.size());
        float stripWidth = verticalCount > 0 ? verticalCount * dp(56f) : 0f;

        float natural = Math.max(dp(CARD_MIN_W),
                Math.max(titleWidth, Math.max(descWidth, dp(PAD) * 2f + leftColumn + rightColumn)));
        natural = Math.max(natural, stripWidth);
        float width = Math.min(natural, dp(CARD_MAX_W));
        width = (float) (Math.ceil(width / gridSize) * gridSize);
        card.width = width;

        float y = dp(PAD);
        if (!verticalIn.isEmpty()) {
            layoutStrip(card, verticalIn, true, y);
            card.hasTopStrip = true;
            y += dp(STRIP_H);
        }
        if (!TextUtils.isEmpty(card.titleText)) {
            card.title.set(dp(PAD), y, width - dp(PAD), y + dp(TITLE_H));
            y += dp(TITLE_H);
        }
        if (!TextUtils.isEmpty(card.descText)) {
            card.desc.set(dp(PAD), y, width - dp(PAD), y + dp(DESC_H));
            y += dp(DESC_H);
        }
        int rowCount = Math.max(horizontalIn.size(), horizontalOut.size());
        float leftX = dp(PAD);
        float rightX = width - dp(PAD) - rightColumn;
        for (int i = 0; i < rowCount; i++) {
            if (i < horizontalIn.size()) {
                layoutRow(card, horizontalIn.get(i), leftX, y, leftColumn, false);
            }
            if (i < horizontalOut.size()) {
                layoutRow(card, horizontalOut.get(i), rightX, y, rightColumn, true);
            }
            y += dp(ROW_H);
        }
        if (!verticalOut.isEmpty()) {
            layoutStrip(card, verticalOut, false, y);
            y += dp(STRIP_H);
        }
        card.height = (float) (Math.ceil((y + dp(PAD)) / gridSize) * gridSize);

        layoutCardButtons(card);

        for (Pin pin : horizontalIn) registerRow(card, pin);
        for (Pin pin : horizontalOut) registerRow(card, pin);
        for (Pin pin : verticalIn) registerRow(card, pin);
        for (Pin pin : verticalOut) registerRow(card, pin);
        return card;
    }

    // 水平针脚：整行左侧/右侧放槽，标签 + 值依次排开
    private void layoutRow(CanvasCard card, Pin pin, float x, float y, float columnWidth, boolean out) {
        CanvasPinRow row = new CanvasPinRow(pin);
        row.vertical = false;
        row.color = pinColor(pin);
        row.row.set(x, y, x + columnWidth, y + dp(ROW_H));

        float slotLeft = out ? x + columnWidth - dp(SLOT_SIZE) : x;
        float centerY = y + dp(ROW_H) / 2f;
        row.slot.set(slotLeft, centerY - dp(SLOT_SIZE) / 2f, slotLeft + dp(SLOT_SIZE), centerY + dp(SLOT_SIZE) / 2f);
        row.dotX = row.slot.centerX();
        row.dotY = row.slot.centerY();

        float textLeft = out ? x : x + dp(SLOT_SIZE) + dp(4f);
        float textRight = out ? x + columnWidth - dp(SLOT_SIZE) - dp(4f) : x + columnWidth;
        String label = pinTitle(pin);
        float labelWidth = pinPaint.measureText(label);
        if (out) {
            row.title.set(textRight - labelWidth, y, textRight, y + dp(ROW_H));
            row.value.set(x, y, Math.max(x, textRight - labelWidth - dp(4f)), y + dp(ROW_H));
        } else {
            row.title.set(textLeft, y, textLeft + labelWidth, y + dp(ROW_H));
            row.value.set(Math.min(x + columnWidth, textLeft + labelWidth + dp(4f)), y, x + columnWidth, y + dp(ROW_H));
        }
        card.rows.add(row);
    }

    // 竖直针脚：顶部/底部一条，槽在卡片边缘，标签在条内
    private void layoutStrip(CanvasCard card, List<Pin> pins, boolean top, float y) {
        float cell = card.width / Math.max(1, pins.size());
        for (int i = 0; i < pins.size(); i++) {
            Pin pin = pins.get(i);
            CanvasPinRow row = new CanvasPinRow(pin);
            row.vertical = true;
            row.color = pinColor(pin);
            float left = i * cell;
            row.row.set(left, y, left + cell, y + dp(STRIP_H));

            float centerX = left + cell / 2f;
            float slotTop = top ? y : y + dp(STRIP_H) - dp(SLOT_SIZE);
            row.slot.set(centerX - dp(SLOT_SIZE) / 2f, slotTop, centerX + dp(SLOT_SIZE) / 2f, slotTop + dp(SLOT_SIZE));
            row.dotX = centerX;
            row.dotY = top ? y : y + dp(STRIP_H);

            float textTop = top ? row.slot.bottom + dp(2f) : y + dp(2f);
            row.title.set(left, textTop, left + cell, textTop + dp(16f));
            row.value.setEmpty();
            card.rows.add(row);
        }
    }

    private void registerRow(CanvasCard card, Pin pin) {
        for (CanvasPinRow row : card.rows) {
            if (row.pin == pin) {
                rowCache.put(pin.getId(), row);
                CanvasHit hit = new CanvasHit(CanvasHit.KIND_PIN, pin);
                hit.rect.set(row.slot);
                hit.rect.inset(-dp(PIN_HIT_DP), -dp(PIN_HIT_DP));
                card.hits.add(hit);
                if (!row.vertical && !row.value.isEmpty()) {
                    CanvasHit valueHit = new CanvasHit(CanvasHit.KIND_VALUE, pin);
                    valueHit.rect.set(row.value);
                    valueHit.rect.inset(-dp(4f), -dp(8f));
                    card.hits.add(valueHit);
                }
                return;
            }
        }
    }

    // 卡片右上角四个控制按钮：删除 / 复制 / 锁定 / 展开（与 APK 一致，画在卡面上而不是菜单里）
    private void layoutCardButtons(CanvasCard card) {
        float size = dp(26f);
        float top = dp(PAD) + (card.hasTopStrip ? dp(STRIP_H) : 0f);
        float right = card.width - dp(PAD);
        int[] kinds = {CanvasHit.KIND_DELETE, CanvasHit.KIND_COPY, CanvasHit.KIND_LOCK, CanvasHit.KIND_EXPAND};
        for (int kind : kinds) {
            CanvasHit hit = new CanvasHit(kind, null);
            hit.rect.set(right - size, top, right, top + size);
            right -= size + dp(2f);
            card.hits.add(hit);
        }
    }

    // 展开态过滤：已连线必显，FULL 全显，HALF 隐藏 hide 针脚，NONE 只留已连线
    private boolean visiblePin(Pin pin, Action action) {
        if (!pin.showAble(task)) return false;
        if (pin instanceof AlwaysShowPin) return true;
        if (pin instanceof NotShowPin) return false;
        if (pin.isLinked()) return true;
        return switch (action.getExpandType()) {
            case FULL -> true;
            case HALF -> !pin.isHide();
            case NONE -> false;
        };
    }

    private float measureRow(Pin pin) {
        float label = pinPaint.measureText(pinTitle(pin));
        float value = pin.isVertical() ? 0f : valuePaint.measureText(valueText(pin));
        return dp(SLOT_SIZE) + dp(4f) + label + Math.min(value, dp(96f)) + dp(8f);
    }

    private int pinColor(Pin pin) {
        PinInfo info = PinInfo.getPinInfo(pin.getValue());
        if (info == null) return Color.GRAY;
        return info.getColor(getContext());
    }

    private String pinTitle(Pin pin) {
        String title = pin.getTitle();
        return TextUtils.isEmpty(title) ? "" : title;
    }

    private String valueText(Pin pin) {
        if (pin.isVertical()) return "";
        PinBase value = pin.getValue();
        if (value == null) return "";
        String text = null;
        try {
            text = value.toString();
        } catch (Exception ignored) {
        }
        if (TextUtils.isEmpty(text) && !(value instanceof PinObject)) {
            PinInfo info = PinInfo.getPinInfo(value);
            if (info != null) text = info.getTitle();
        }
        return text == null ? "" : text;
    }

    // ===== 绘制 =====

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        // 平移/静止时优先贴预热位图，仅补画露出的边条
        if (panBitmap != null && panScale == scale && task != null) {
            float dx = offsetX - panOffsetX;
            float dy = offsetY - panOffsetY;
            canvas.drawBitmap(panBitmap, dx, dy, panPaint);
            if (dx != 0 || dy != 0) drawExposed(canvas, dx, dy);
            drawOverlays(canvas);
            schedulePanCapture();
            return;
        }
        drawScene(canvas);
        drawOverlays(canvas);
        schedulePanCapture();
    }

    private void drawOverlays(Canvas canvas) {
        drawSelection(canvas);
        drawMarquee(canvas);
    }

    private void drawScene(Canvas canvas) {
        drawGrid(canvas);
        if (task == null) return;
        if (ordered.isEmpty() && !cardCache.isEmpty()) {
            ordered.addAll(cardCache.values());
        }
        viewport.set(0, 0, getWidth(), getHeight());

        canvas.save();
        canvas.translate(offsetX, offsetY);
        canvas.scale(scale, scale);

        drawLinks(canvas);
        for (CanvasCard card : ordered) {
            if (!isCardVisible(card)) continue;
            drawCard(canvas, card);
        }
        canvas.restore();
    }

    // 位图只覆盖平移前视口，露出的边条用裁剪重绘补上
    private void drawExposed(Canvas canvas, float dx, float dy) {
        int width = getWidth();
        int height = getHeight();
        if (dx > 0) drawSceneClip(canvas, 0, 0, dx, height);
        else if (dx < 0) drawSceneClip(canvas, width + dx, 0, width, height);
        if (dy > 0) drawSceneClip(canvas, 0, 0, width, dy);
        else if (dy < 0) drawSceneClip(canvas, 0, height + dy, width, height);
    }

    private void drawSceneClip(Canvas canvas, float left, float top, float right, float bottom) {
        if (right <= left || bottom <= top) return;
        canvas.save();
        canvas.clipRect(left, top, right, bottom);
        drawScene(canvas);
        canvas.restore();
    }

    private void invalidatePanCache() {
        if (panBitmap != null && !panBitmap.isRecycled()) {
            panBitmap.recycle();
        }
        panBitmap = null;
    }

    private void schedulePanCapture() {
        handler.removeCallbacks(panCaptureRunnable);
        if (task == null || getWidth() == 0 || getHeight() == 0) return;
        handler.postDelayed(panCaptureRunnable, PAN_CAPTURE_DELAY);
    }

    private final Runnable panCaptureRunnable = new Runnable() {
        @Override
        public void run() {
            if (task == null || getWidth() == 0 || getHeight() == 0) return;
            try {
                if (panBitmap == null || panBitmap.getWidth() != getWidth() || panBitmap.getHeight() != getHeight()) {
                    invalidatePanCache();
                    panBitmap = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.ARGB_8888);
                }
                Canvas cacheCanvas = new Canvas(panBitmap);
                cacheCanvas.drawColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorSurface));
                drawScene(cacheCanvas);
                panOffsetX = offsetX;
                panOffsetY = offsetY;
                panScale = scale;
            } catch (OutOfMemoryError error) {
                invalidatePanCache();
            }
        }
    };

    private void drawGrid(Canvas canvas) {
        float step = gridSize * scale;
        if (!(step > 0f)) return;
        float minStep = dp(4f);
        while (step < minStep) step *= 10f;

        long colFrom = (long) Math.floor((0 - offsetX) / step) - 1;
        long colTo = (long) Math.ceil((getWidth() - offsetX) / step) + 1;
        long rowFrom = (long) Math.floor((0 - offsetY) / step) - 1;
        long rowTo = (long) Math.ceil((getHeight() - offsetY) / step) + 1;
        int rowCount = (int) (rowTo - rowFrom + 1);
        int colCount = (int) (colTo - colFrom + 1);
        int capacity = BlueprintGrid.capacity(rowCount, colCount);
        if (gridThin.length < capacity) {
            gridThin = new float[capacity];
            gridBig = new float[capacity];
            gridCenter = new float[capacity];
        }
        int thin = 0, big = 0, center = 0;
        for (long n = rowFrom; n <= rowTo; n++) {
            float y = offsetY + n * step;
            switch (BlueprintGrid.bucket(n)) {
                case BlueprintGrid.BUCKET_CENTER ->
                        center = putLine(gridCenter, center, -step, y, getWidth() + step, y);
                case BlueprintGrid.BUCKET_BIG ->
                        big = putLine(gridBig, big, -step, y, getWidth() + step, y);
                default -> thin = putLine(gridThin, thin, -step, y, getWidth() + step, y);
            }
        }
        for (long n = colFrom; n <= colTo; n++) {
            float x = offsetX + n * step;
            switch (BlueprintGrid.bucket(n)) {
                case BlueprintGrid.BUCKET_CENTER ->
                        center = putLine(gridCenter, center, x, -step, x, getHeight() + step);
                case BlueprintGrid.BUCKET_BIG ->
                        big = putLine(gridBig, big, x, -step, x, getHeight() + step);
                default -> thin = putLine(gridThin, thin, x, -step, x, getHeight() + step);
            }
        }
        if (thin > 0) {
            gridPaint.setStrokeWidth(1f);
            gridPaint.setAlpha(60);
            canvas.drawLines(gridThin, 0, thin, gridPaint);
        }
        if (big > 0) {
            gridPaint.setStrokeWidth(1.5f);
            gridPaint.setAlpha(90);
            canvas.drawLines(gridBig, 0, big, gridPaint);
        }
        if (center > 0) {
            gridPaint.setStrokeWidth(2f);
            gridPaint.setAlpha(120);
            canvas.drawLines(gridCenter, 0, center, gridPaint);
        }
        gridPaint.setAlpha(80);
    }

    private int putLine(float[] array, int offset, float x1, float y1, float x2, float y2) {
        array[offset] = x1;
        array[offset + 1] = y1;
        array[offset + 2] = x2;
        array[offset + 3] = y2;
        return offset + 4;
    }

    private float originX(CanvasCard card) {
        Point pos = card.action.getPos();
        return (pos == null ? 0 : pos.x) * gridSize;
    }

    private float originY(CanvasCard card) {
        Point pos = card.action.getPos();
        return (pos == null ? 0 : pos.y) * gridSize;
    }

    private boolean isCardVisible(CanvasCard card) {
        float left = originX(card);
        float top = originY(card);
        tmpRect.set(left, top, left + card.width, top + card.height);
        viewport.set((0 - offsetX) / scale, (0 - offsetY) / scale,
                (getWidth() - offsetX) / scale, (getHeight() - offsetY) / scale);
        return RectF.intersects(viewport, tmpRect);
    }

    private void drawLinks(Canvas canvas) {
        linkPaint.setStrokeWidth(gridSize / 4f);
        for (CanvasCard card : ordered) {
            for (CanvasPinRow row : card.rows) {
                Pin pin = row.pin;
                if (!pin.isOut() || pin.getLinks() == null || pin.getLinks().isEmpty()) continue;
                float sx = originX(card) + row.dotX;
                float sy = originY(card) + row.dotY;
                tmpStart.set(sx, sy);
                for (Map.Entry<String, String> entry : pin.getLinks().entrySet()) {
                    CanvasCard targetCard = findCard(entry.getValue());
                    CanvasPinRow targetRow = rowCache.get(entry.getKey());
                    if (targetCard == null || targetRow == null) continue;
                    float ex = originX(targetCard) + targetRow.dotX;
                    float ey = originY(targetCard) + targetRow.dotY;
                    tmpEnd.set(ex, ey);
                    if (!isLinkVisible(sx, sy, ex, ey)) continue;
                    Path path = cachedPath(row, entry.getKey(), gridSize, tmpStart, tmpEnd);
                    boolean sameClass = targetRow.pin.isSameClass(pin);
                    if (sameClass) {
                        linkPaint.setShader(null);
                        linkPaint.setColor(row.color);
                    } else {
                        // 异类针脚用两色渐变，和经典画布观感一致
                        linkPaint.setShader(new android.graphics.LinearGradient(sx, sy, ex, ey,
                                row.color, targetRow.color, android.graphics.Shader.TileMode.CLAMP));
                    }
                    canvas.drawPath(path, linkPaint);
                }
            }
        }
    }

    private CanvasCard findCard(String actionId) {
        CanvasCard card = cardCache.get(actionId);
        if (card != null) return card;
        for (CanvasCard value : ordered) {
            if (value.action.getId().equals(actionId)) return value;
        }
        return null;
    }

    private boolean isLinkVisible(float sx, float sy, float ex, float ey) {
        float pad = gridSize * 2f;
        tmpRect.set(Math.min(sx, ex) - pad, Math.min(sy, ey) - pad,
                Math.max(sx, ex) + pad, Math.max(sy, ey) + pad);
        return RectF.intersects(viewport, tmpRect);
    }

    // 端点坐标没变就复用路径（对齐 APK 的 row.linkPaths 校验）
    private Path cachedPath(CanvasPinRow row, String key, float grid, PointF start, PointF end) {
        Object[] cache = row.linkPaths.get(key);
        if (cache != null
                && ((Float) cache[1]) == start.x && ((Float) cache[2]) == start.y
                && ((Float) cache[3]) == end.x && ((Float) cache[4]) == end.y) {
            return (Path) cache[0];
        }
        Path path = CardLayoutHelper.calculateLinkPath(grid, start, end, row.pin.isVertical());
        row.linkPaths.put(key, new Object[]{path, start.x, start.y, end.x, end.y});
        if (row.linkPaths.size() > LINK_CACHE_LIMIT) row.linkPaths.clear();
        return path;
    }

    private void drawCard(Canvas canvas, CanvasCard card) {
        float left = originX(card);
        float top = originY(card);
        tmpRect.set(left, top, left + card.width, top + card.height);

        boolean isSelected = selected.contains(card.action.getId());
        cardPaint.setColor(DisplayUtil.getAttrColor(getContext(),
                isSelected ? com.google.android.material.R.attr.colorSecondaryContainer
                        : com.google.android.material.R.attr.colorSurfaceVariant));
        canvas.drawRoundRect(tmpRect, dp(CARD_RADIUS), dp(CARD_RADIUS), cardPaint);
        strokePaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorPrimaryVariant));
        strokePaint.setAlpha(140);
        canvas.drawRoundRect(tmpRect, dp(CARD_RADIUS), dp(CARD_RADIUS), strokePaint);

        canvas.save();
        canvas.clipRect(tmpRect);
        if (card.icon != null) {
            float iconLeft = left + dp(PAD);
            card.icon.setBounds((int) iconLeft, (int) (top + dp(PAD)), (int) (iconLeft + dp(ICON_SIZE)),
                    (int) (top + dp(PAD) + dp(ICON_SIZE)));
            card.icon.draw(canvas);
        }
        if (!TextUtils.isEmpty(card.titleText)) {
            titlePaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOnSurface));
            float textX = left + dp(PAD) + (card.icon == null ? 0 : dp(ICON_SIZE) + dp(4f));
            float textY = top + card.title.centerY() + titlePaint.getTextSize() * 0.35f;
            canvas.drawText(ellipsize(card.titleText, titlePaint, card.title.width() - dp(ICON_SIZE)), textX, textY, titlePaint);
        }
        if (!TextUtils.isEmpty(card.descText)) {
            cardPaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorPrimaryVariant));
            tmpRect.set(left + card.desc.left, top + card.desc.top, left + card.desc.right, top + card.desc.bottom);
            canvas.drawRoundRect(tmpRect, dp(4f), dp(4f), cardPaint);
            descPaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOnPrimary));
            float textX = tmpRect.left + dp(PAD);
            float textY = tmpRect.centerY() + descPaint.getTextSize() * 0.35f;
            canvas.drawText(ellipsize(card.descText, descPaint, tmpRect.width() - dp(PAD) * 2f), textX, textY, descPaint);
        }
        for (CanvasPinRow row : card.rows) {
            drawRow(canvas, card, row, left, top);
        }
        drawCardButtons(canvas, card, left, top);
        canvas.restore();

        if (isSelected) {
            tmpRect.inset(-dp(2f), -dp(2f));
            canvas.drawRoundRect(tmpRect, dp(CARD_RADIUS + 2f), dp(CARD_RADIUS + 2f), selectPaint);
        }
    }

    private void drawRow(Canvas canvas, CanvasCard card, CanvasPinRow row, float left, float top) {
        pinPaint.setColor(row.color);
        pinPaint.setStyle(Paint.Style.FILL);
        float cx = left + row.slot.centerX();
        float cy = top + row.slot.centerY();
        canvas.drawCircle(cx, cy, dp(SLOT_SIZE) / 2f, pinPaint);
        pinPaint.setStyle(Paint.Style.STROKE);
        pinPaint.setStrokeWidth(1f);
        pinPaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOutline));
        canvas.drawCircle(cx, cy, dp(SLOT_SIZE) / 2f, pinPaint);

        pinPaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOnSurface));
        if (row.vertical) {
            String label = pinTitle(row.pin);
            if (!TextUtils.isEmpty(label)) {
                String text = ellipsize(label, pinPaint, row.title.width() - dp(2f));
                float x = left + row.title.centerX() - pinPaint.measureText(text) / 2f;
                canvas.drawText(text, Math.max(left + dp(2f), x),
                        top + row.title.centerY() + pinPaint.getTextSize() * 0.35f, pinPaint);
            }
            return;
        }
        String label = pinTitle(row.pin);
        if (!TextUtils.isEmpty(label)) {
            float x = row.pin.isOut()
                    ? left + row.title.right - pinPaint.measureText(label)
                    : left + row.title.left;
            canvas.drawText(ellipsize(label, pinPaint, row.title.width()),
                    x, top + row.row.centerY() + pinPaint.getTextSize() * 0.35f, pinPaint);
        }
        String value = valueText(row.pin);
        if (!TextUtils.isEmpty(value)) {
            valuePaint.setColor(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOnSurfaceVariant));
            float maxWidth = row.value.width();
            String text = ellipsize(value, valuePaint, maxWidth);
            float x = row.pin.isOut() ? left + row.value.right - valuePaint.measureText(text) : left + row.value.left;
            canvas.drawText(text, x, top + row.row.centerY() + valuePaint.getTextSize() * 0.35f, valuePaint);
        }
    }

    private void drawCardButtons(Canvas canvas, CanvasCard card, float left, float top) {
        for (CanvasHit hit : card.hits) {
            if (hit.kind < CanvasHit.KIND_EXPAND) continue;
            int res = switch (hit.kind) {
                case CanvasHit.KIND_EXPAND -> switch (card.action.getExpandType()) {
                    case NONE -> R.drawable.icon_visibility_off;
                    case HALF -> R.drawable.icon_symptoms;
                    case FULL -> R.drawable.icon_visibility;
                };
                case CanvasHit.KIND_LOCK -> card.action.isLocked() ? R.drawable.icon_lock : R.drawable.icon_lock_open;
                case CanvasHit.KIND_COPY -> R.drawable.icon_copy;
                default -> R.drawable.icon_delete;
            };
            drawIcon(canvas, res, left + hit.rect.left, top + hit.rect.top, hit.rect.width());
        }
    }

    private void drawIcon(Canvas canvas, int res, float left, float top, float size) {
        Drawable drawable = iconCache.get(res);
        if (drawable == null) {
            drawable = getContext().getDrawable(res);
            if (drawable == null) return;
            iconCache.put(res, drawable);
        }
        drawable.setTint(DisplayUtil.getAttrColor(getContext(), com.google.android.material.R.attr.colorOnSurfaceVariant));
        drawable.setBounds((int) left, (int) top, (int) (left + size), (int) (top + size));
        drawable.draw(canvas);
    }

    private String ellipsize(String text, Paint paint, float width) {
        if (width <= 0) return "";
        // 文本测量缓存：滚动/平移时同一段文字不重复做 ellipsize
        String key = ((int) width) + "|" + paint.getTextSize() + "|" + text;
        String cached = ellipsizeCache.get(key);
        if (cached != null) return cached;
        ellipsizePaint.set(paint);
        String result = TextUtils.ellipsize(text, ellipsizePaint, width, TextUtils.TruncateAt.END).toString();
        if (ellipsizeCache.size() > 2048) ellipsizeCache.clear();
        ellipsizeCache.put(key, result);
        return result;
    }

    private void drawSelection(Canvas canvas) {
        if (selected.isEmpty()) return;
        // 选中卡片已由 drawCard 描边，这里只画多选包围框
        if (selected.size() < 2) return;
        RectF union = null;
        for (String id : selected) {
            Action action = task == null ? null : task.getAction(id);
            if (action == null) continue;
            CanvasCard card = getCard(action);
            float left = originX(card) * scale + offsetX;
            float top = originY(card) * scale + offsetY;
            RectF rect = new RectF(left, top, left + card.width * scale, top + card.height * scale);
            if (union == null) union = new RectF(rect);
            else union.union(rect);
        }
        if (union == null) return;
        union.inset(-dp(6f), -dp(6f));
        canvas.drawRect(union, focusPaint);
    }

    private void drawMarquee(Canvas canvas) {
        if (!marquee || marqueeRect.isEmpty()) return;
        focusPaint.setPathEffect(new android.graphics.DashPathEffect(new float[]{dp(8f), dp(8f)}, 0));
        canvas.drawRect(marqueeRect, focusPaint);
        focusPaint.setPathEffect(null);
    }

    // ===== 触摸 =====

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        if (scaleDetector.isInProgress()) {
            handler.removeCallbacks(longPressRunnable);
            touchState = TOUCH_NONE;
            return true;
        }
        float x = event.getX();
        float y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                handler.removeCallbacks(longPressRunnable);
                downX = lastX = x;
                downY = lastY = y;
                moved = false;
                longPressFired = false;
                marquee = false;
                dragPin = null;
                dragTargetRow = null;
                dragCardId = null;
                dragStartPositions.clear();
                appliedCellsX = 0;
                appliedCellsY = 0;

                float cx = toContentX(x);
                float cy = toContentY(y);
                pressedCard = hitCard(cx, cy);
                pressedSlot = false;
                pressedRow = pressedCard == null ? null : rowAt(pressedCard, cx, cy);
                if (pressedRow != null) {
                    pressedSlot = slotHit(pressedCard, pressedRow, cx, cy);
                    if (pressedSlot && pressedRow.pin.isOut()) {
                        dragPin = pressedRow.pin;
                    }
                }
                reordering = false;
                reorderPin = null;
                reorderBeforeIds = null;
                touchState = TOUCH_NONE;
                handler.postDelayed(longPressRunnable, LONG_PRESS_MS);
            }
            case MotionEvent.ACTION_MOVE -> {
                if (reordering) {
                    // 排序中：指针移动只重排针脚，不移动卡片
                    updateReorder(toContentX(x), toContentY(y));
                    lastX = x;
                    lastY = y;
                    invalidate();
                    break;
                }
                // 按在针脚行上时给长按排序留更大容差：小幅抖动不取消长按
                float threshold = (pressedRow != null && !pressedSlot) ? dp(16f) : dp(TOUCH_SLOP_DP);
                if (Math.abs(x - downX) + Math.abs(y - downY) > threshold && !moved) {
                    moved = true;
                    handler.removeCallbacks(longPressRunnable);
                    if (marquee) {
                        touchState = TOUCH_SELECT;
                        marqueeRect.set(Math.min(downX, x), Math.min(downY, y), Math.max(downX, x), Math.max(downY, y));
                    } else if (pressedSlot && pressedRow != null && !longPressFired) {
                        touchState = TOUCH_PIN;
                    } else if (pressedCard != null && !longPressFired) {
                        touchState = TOUCH_CARD;
                        dragCardId = pressedCard.action.getId();
                        if (!selected.contains(dragCardId)) {
                            selected.clear();
                            selected.add(dragCardId);
                        }
                        captureDragPositions();
                    } else {
                        touchState = TOUCH_PAN;
                    }
                }
                switch (touchState) {
                    case TOUCH_PAN -> {
                        offsetX += x - lastX;
                        offsetY += y - lastY;
                    }
                    case TOUCH_CARD -> {
                        dragCardsTo(x, y);
                    }
                    case TOUCH_PIN -> {
                        float cx = toContentX(x);
                        float cy = toContentY(y);
                        dragTargetRow = findLinkTarget(dragPin, cx, cy);
                    }
                    case TOUCH_SELECT -> marqueeRect.set(Math.min(downX, x), Math.min(downY, y),
                            Math.max(downX, x), Math.max(downY, y));
                    default -> {
                    }
                }
                lastX = x;
                lastY = y;
                invalidate();
            }
            case MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPressRunnable);
                if (reordering) {
                    finishReorder();
                } else if (touchState == TOUCH_PIN && dragPin != null) {
                    finishLink(dragPin, dragTargetRow, toContentX(x), toContentY(y));
                } else if (touchState == TOUCH_CARD) {
                    recordMoveIfChanged();
                } else if (touchState == TOUCH_SELECT) {
                    applyMarquee();
                } else if (!moved && !longPressFired) {
                    handleTap(toContentX(x), toContentY(y));
                }
                resetTouch();
            }
            case MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRunnable);
                if (touchState == TOUCH_CARD) {
                    dragStartPositions.clear();
                }
                resetTouch();
            }
            default -> {
            }
        }
        return true;
    }

    private void resetTouch() {
        touchState = TOUCH_NONE;
        pressedRow = null;
        pressedCard = null;
        pressedSlot = false;
        dragPin = null;
        dragTargetRow = null;
        dragCardId = null;
        reordering = false;
        reorderPin = null;
        reorderBeforeIds = null;
        marquee = false;
        marqueeRect.setEmpty();
        invalidate();
    }

    private float toContentX(float x) {
        return (x - offsetX) / scale;
    }

    private float toContentY(float y) {
        return (y - offsetY) / scale;
    }

    private void applyScale(float target, float focusX, float focusY) {
        float newScale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, target));
        if (newScale == scale) return;
        float k = newScale / scale;
        offsetX = focusX - (focusX - offsetX) * k;
        offsetY = focusY - (focusY - offsetY) * k;
        scale = newScale;
        invalidatePanCache();
        invalidate();
    }

    private CanvasCard hitCard(float cx, float cy) {
        for (int i = ordered.size() - 1; i >= 0; i--) {
            CanvasCard card = ordered.get(i);
            float left = originX(card);
            float top = originY(card);
            if (cx >= left && cx <= left + card.width && cy >= top && cy <= top + card.height) {
                return card;
            }
        }
        return null;
    }

    // 指针落在卡片哪个针脚行（行本身，不含按钮）
    private CanvasPinRow rowAt(CanvasCard card, float cx, float cy) {
        float lx = cx - originX(card);
        float ly = cy - originY(card);
        for (CanvasPinRow row : card.rows) {
            if (row.row.contains(lx, ly)) return row;
        }
        return null;
    }

    // 是否按在槽位上（拖连线用）
    private boolean slotHit(CanvasCard card, CanvasPinRow row, float cx, float cy) {
        float lx = cx - originX(card);
        float ly = cy - originY(card);
        tmpRect.set(row.slot);
        tmpRect.inset(-dp(PIN_HIT_DP), -dp(PIN_HIT_DP));
        return tmpRect.contains(lx, ly);
    }

    // 长按针脚行：进入排序；只允许同方位、同进出方向的针脚换位
    private void startReorder(CanvasCard card, CanvasPinRow row) {
        if (task == null || card.action.isLocked()) return;
        reordering = true;
        reorderPin = row.pin;
        reorderBeforeIds = pinIds(card.action);
    }

    private List<String> pinIds(Action action) {
        List<String> ids = new ArrayList<>();
        for (Pin pin : action.getPins()) ids.add(pin.getId());
        return ids;
    }

    private void updateReorder(float cx, float cy) {
        if (reorderPin == null || task == null) return;
        String ownerId = reorderPin.getOwnerId();
        Action action = ownerId == null ? null : task.getAction(ownerId);
        if (action == null) return;
        CanvasCard card = getCard(action);
        CanvasPinRow dragged = null;
        for (CanvasPinRow row : card.rows) {
            if (row.pin == reorderPin) {
                dragged = row;
                break;
            }
        }
        if (dragged == null) return;
        float lx = cx - originX(card);
        float ly = cy - originY(card);
        CanvasPinRow target = null;
        for (CanvasPinRow row : card.rows) {
            if (row == dragged) continue;
            if (row.vertical != dragged.vertical || row.pin.isOut() != reorderPin.isOut()) continue;
            if (row.row.contains(lx, ly)) {
                target = row;
                break;
            }
        }
        if (target == null) return;
        List<Pin> order = new ArrayList<>(action.getPins());
        int from = order.indexOf(reorderPin);
        int to = order.indexOf(target.pin);
        if (from < 0 || to < 0 || from == to) return;
        order.remove(from);
        order.add(to, reorderPin);
        action.reorderPins(order);
        refresh();
    }

    private void finishReorder() {
        reordering = false;
        Pin pin = reorderPin;
        reorderPin = null;
        List<String> before = reorderBeforeIds;
        reorderBeforeIds = null;
        if (pin == null || task == null || before == null) return;
        String ownerId = pin.getOwnerId();
        Action action = ownerId == null ? null : task.getAction(ownerId);
        if (action == null) return;
        List<String> after = pinIds(action);
        if (after.equals(before)) return;
        undoManager.record(new CanvasUndoManager.OrderCommand(task, action, before, after, this::refresh));
        task.save();
        refresh();
    }

    private CanvasPinRow findLinkTarget(Pin source, float cx, float cy) {
        if (source == null) return null;
        float best = dp(28f);
        CanvasPinRow target = null;
        for (CanvasCard card : ordered) {
            float left = originX(card);
            float top = originY(card);
            for (CanvasPinRow row : card.rows) {
                if (row.pin == source) continue;
                if (!row.pin.linkAble(source)) continue;
                float dx = cx - (left + row.dotX);
                float dy = cy - (top + row.dotY);
                float dist = (float) Math.hypot(dx, dy);
                if (dist < best) {
                    best = dist;
                    target = row;
                }
            }
        }
        return target;
    }

    private void finishLink(Pin source, CanvasPinRow target, float cx, float cy) {
        if (task == null) return;
        if (target != null && target.pin.linkAble(source)) {
            target.pin.mutualAddLink(task, source);
            undoManager.record(new CanvasUndoManager.LinkCommand(task, source, target.pin, true, this::refresh));
            task.save();
            refresh();
            return;
        }
        // 空白处松手：按原实现的交互弹动作选择器，新卡自动连线
        Pin seed = new Pin(source.getValue(), 0, !source.isOut());
        new SelectActionByPinDialog(getContext(), task, seed, action -> {
            if (action == null) return;
            if (action.hasFlag(Action.SINGLE_IN_TASK) && !task.getActions(action.getClass()).isEmpty()) {
                Toast.makeText(getContext(), R.string.custom_action_single_error, Toast.LENGTH_SHORT).show();
                return;
            }
            action.setPos((int) (cx / gridSize), (int) (cy / gridSize));
            task.addAction(action);
            Pin linkable = action.findConnectToAblePin(source);
            List<CanvasUndoManager.Command> commands = new ArrayList<>();
            commands.add(new CanvasUndoManager.ActionCommand(task, action, true, this::refresh));
            if (linkable != null) {
                linkable.mutualAddLink(task, source);
                commands.add(new CanvasUndoManager.LinkCommand(task, source, linkable, true, this::refresh));
            }
            undoManager.record(new CanvasUndoManager.CompositeCommand("新建卡片并连线", commands));
            task.save();
            refresh();
        }).show();
    }

    private void captureDragPositions() {
        dragStartPositions.clear();
        for (String id : selected) {
            Action action = task == null ? null : task.getAction(id);
            if (action == null || action.getPos() == null) continue;
            dragStartPositions.put(id, new Point(action.getPos()));
        }
    }

    // 抬手时对比一次坐标，有变化才记一条移动命令
    private void recordMoveIfChanged() {
        if (task == null || dragStartPositions.isEmpty()) return;
        Map<String, Point> after = new HashMap<>();
        for (String id : dragStartPositions.keySet()) {
            Action action = task.getAction(id);
            if (action == null || action.getPos() == null) continue;
            after.put(id, new Point(action.getPos()));
        }
        if (after.isEmpty() || dragStartPositions.equals(after)) return;
        undoManager.record(new CanvasUndoManager.MoveCommand(task,
                CanvasUndoManager.copyPositions(dragStartPositions), after, this::refresh));
        task.save();
    }

    // 按「相对按下的总位移」算格数，避免逐帧增量各自取整后永远为 0
    private void dragCardsTo(float x, float y) {
        if (task == null || dragStartPositions.isEmpty()) return;
        float cell = gridSize * scale;
        if (cell <= 0) return;
        int targetX = Math.round((x - downX) / cell);
        int targetY = Math.round((y - downY) / cell);
        int deltaX = targetX - appliedCellsX;
        int deltaY = targetY - appliedCellsY;
        if (deltaX == 0 && deltaY == 0) return;
        for (Map.Entry<String, Point> entry : dragStartPositions.entrySet()) {
            Action action = task.getAction(entry.getKey());
            if (action == null) continue;
            Point start = entry.getValue();
            action.setPos(start.x + targetX, start.y + targetY);
        }
        appliedCellsX = targetX;
        appliedCellsY = targetY;
        invalidatePanCache();
        invalidate();
    }

    private void applyMarquee() {
        selected.clear();
        if (task != null) {
            RectF content = new RectF(toContentX(marqueeRect.left), toContentY(marqueeRect.top),
                    toContentX(marqueeRect.right), toContentY(marqueeRect.bottom));
            for (CanvasCard card : ordered) {
                float left = originX(card);
                float top = originY(card);
                tmpRect.set(left, top, left + card.width, top + card.height);
                if (RectF.intersects(content, tmpRect)) selected.add(card.action.getId());
            }
        }
        invalidate();
    }

    private void handleTap(float cx, float cy) {
        CanvasCard card = hitCard(cx, cy);
        if (card == null) {
            selected.clear();
            invalidate();
            return;
        }
        CanvasHit hit = hitInCard(card, cx, cy);
        if (hit != null) {
            switch (hit.kind) {
                case CanvasHit.KIND_VALUE -> {
                    editValue(hit.pin);
                    return;
                }
                case CanvasHit.KIND_EXPAND -> {
                    cycleExpand(card.action);
                    return;
                }
                case CanvasHit.KIND_LOCK -> {
                    toggleLock(card.action);
                    return;
                }
                case CanvasHit.KIND_COPY -> {
                    copyCard(card.action);
                    return;
                }
                case CanvasHit.KIND_DELETE -> {
                    deleteCard(card.action);
                    return;
                }
                default -> {
                }
            }
        }
        if (!selected.contains(card.action.getId())) {
            selected.clear();
            selected.add(card.action.getId());
        }
        invalidate();
    }

    private CanvasHit hitInCard(CanvasCard card, float cx, float cy) {
        float lx = cx - originX(card);
        float ly = cy - originY(card);
        for (int i = card.hits.size() - 1; i >= 0; i--) {
            CanvasHit hit = card.hits.get(i);
            if (hit.rect.contains(lx, ly)) return hit;
        }
        return null;
    }

    // 展开三态循环：FULL → HALF → NONE → FULL（与经典卡片眼睛按钮一致）
    private void cycleExpand(Action action) {
        Action.ExpandType before = action.getExpandType();
        Action.ExpandType after = switch (before) {
            case FULL -> Action.ExpandType.HALF;
            case HALF -> Action.ExpandType.NONE;
            case NONE -> Action.ExpandType.FULL;
        };
        action.setExpandType(after);
        if (task != null) {
            undoManager.record(new CanvasUndoManager.FlagCommand(task, action,
                    CanvasUndoManager.FlagCommand.FLAG_EXPAND, before, after, this::refresh));
        }
        saveAndRefresh();
    }

    private void toggleLock(Action action) {
        boolean before = action.isLocked();
        action.setLocked(!before);
        if (task != null) {
            undoManager.record(new CanvasUndoManager.FlagCommand(task, action,
                    CanvasUndoManager.FlagCommand.FLAG_LOCKED, before, !before, this::refresh));
        }
        saveAndRefresh();
    }

    private void copyCard(Action action) {
        if (task == null) return;
        Action copy = action.newCopy();
        Point pos = action.getPos();
        if (pos != null) copy.setPos(pos.x + 2, pos.y + 2);
        task.addAction(copy);
        undoManager.record(new CanvasUndoManager.ActionCommand(task, copy, true, this::refresh));
        task.save();
        refresh();
        Toast.makeText(getContext(), "已复制卡片", Toast.LENGTH_SHORT).show();
    }

    private void deleteCard(Action action) {
        if (task == null) return;
        task.removeAction(action.getId());
        selected.remove(action.getId());
        undoManager.record(new CanvasUndoManager.ActionCommand(task, action, false, this::refresh));
        task.save();
        refresh();
    }

    private void saveAndRefresh() {
        if (task != null) task.save();
        refresh();
    }

    // 值编辑：字符串/数字走同一个输入框（cast 失败回退经典），布尔直接翻转
    private void editValue(Pin pin) {
        PinBase value = pin.getValue();
        if (value == null) return;
        if (value instanceof PinBoolean bool) {
            PinBase before = value.copy();
            bool.setValue(!bool.getValue());
            if (task != null) {
                undoManager.record(new CanvasUndoManager.ValueCommand(task, pin, before, value.copy(), this::refresh));
            }
            notifyValue(pin);
            return;
        }
        PinType type = value.getType();
        if (type != PinType.STRING && type != PinType.NUMBER) {
            Toast.makeText(getContext(), "该类型请在经典编辑器中修改", Toast.LENGTH_SHORT).show();
            return;
        }
        PinBase before = value.copy();
        EditText edit = new EditText(getContext());
        edit.setInputType(type == PinType.NUMBER
                ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED
                : InputType.TYPE_CLASS_TEXT);
        edit.setText(value.toString());
        edit.setSelection(edit.getText().length());
        new MaterialAlertDialogBuilder(getContext())
                .setTitle(pinTitle(pin))
                .setView(edit)
                .setPositiveButton("确定", (dialog, which) -> {
                    if (value instanceof PinObject object && object.cast(edit.getText().toString())) {
                        if (task != null) {
                            undoManager.record(new CanvasUndoManager.ValueCommand(task, pin, before, value.copy(), this::refresh));
                        }
                        notifyValue(pin);
                    } else {
                        Toast.makeText(getContext(), "值不合法，未修改", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void notifyValue(Pin pin) {
        if (task != null) pin.notifyValueUpdated(task);
        saveAndRefresh();
    }

    // ===== 长按菜单（卡片操作先走菜单，值编辑跳经典编辑器） =====

    private void showCardMenu(CanvasCard card) {
        Action action = card.action;
        List<String> items = new ArrayList<>();
        if (action.canExpand()) items.add(action.getExpandType() == Action.ExpandType.FULL ? "收起针脚" : "展开针脚");
        items.add(action.isLocked() ? "解锁" : "锁定");
        items.add("复制卡片");
        items.add("删除卡片");
        items.add("运行任务");
        items.add("经典编辑器");
        new MaterialAlertDialogBuilder(getContext())
                .setTitle(action.getTitle())
                .setItems(items.toArray(new String[0]), (dialog, which) -> {
                    String item = items.get(which);
                    if (item.startsWith("展开") || item.startsWith("收起")) {
                        cycleExpand(action);
                    } else if (item.equals("锁定") || item.equals("解锁")) {
                        toggleLock(action);
                    } else if (item.equals("复制卡片")) {
                        copyCard(action);
                    } else if (item.equals("删除卡片")) {
                        deleteCard(action);
                    } else if (item.equals("运行任务")) {
                        if (listener != null) listener.onRunTask();
                    } else if (item.equals("经典编辑器")) {
                        if (listener != null) listener.onClassicEdit();
                    }
                })
                .show();
    }

    private void showPinMenu(CanvasPinRow row) {
        Pin pin = row.pin;
        List<String> items = new ArrayList<>();
        if (pin.isLinked()) items.add("断开连线");
        items.add("复制针脚值");
        items.add("经典编辑器");
        new MaterialAlertDialogBuilder(getContext())
                .setTitle(pinTitle(pin))
                .setItems(items.toArray(new String[0]), (dialog, which) -> {
                    String item = items.get(which);
                    if (item.equals("断开连线")) {
                        if (task != null && !pin.getLinks().isEmpty()) {
                            Map<String, String> before = new HashMap<>(pin.getLinks());
                            pin.clearLinks(task);
                            undoManager.record(new CanvasUndoManager.LinksCommand(task, pin, before, this::refresh));
                            task.save();
                        }
                        refresh();
                    } else if (item.equals("复制针脚值")) {
                        PinBase value = pin.getValue();
                        if (value instanceof PinObject object) {
                            PinView.copyPinValue(object);
                            Toast.makeText(getContext(), "已复制针脚值", Toast.LENGTH_SHORT).show();
                        }
                    } else if (item.equals("经典编辑器")) {
                        if (listener != null) listener.onClassicEdit();
                    }
                })
                .show();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        handler.removeCallbacks(longPressRunnable);
        handler.removeCallbacks(panCaptureRunnable);
        invalidatePanCache();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        invalidatePanCache();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (task != null && ordered.isEmpty() && !cardCache.isEmpty()) {
            ordered.addAll(cardCache.values());
        }
    }
}
