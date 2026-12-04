package top.bogey.touch_tool.ui.blueprint.pin;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PointF;
import android.graphics.RectF;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;

import com.google.android.material.button.MaterialButton;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.Map;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.PinListener;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.special_pin.AlwaysShowPin;
import top.bogey.touch_tool.bean.pin.special_pin.NotShowPin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.BlueprintView;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.card.IDynamicPinCard;
import top.bogey.touch_tool.ui.blueprint.pin_slot.PinSlotView;
import top.bogey.touch_tool.ui.blueprint.pin_widget.PinWidget;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.GsonUtil;

public abstract class PinView extends FrameLayout implements PinListener {
    private static PinObject copyValue;

    // 反射构造器缓存：slot 按类、widget 按 PinInfo 缓存，避免每次 getConstructor 查找
    private static final Map<Class<? extends PinSlotView>, Constructor<? extends PinSlotView>> slotConstructorCache = new HashMap<>();
    private static final Map<PinInfo, Constructor<? extends PinWidget<? extends PinBase>>> widgetConstructorCache = new HashMap<>();

    protected final ActionCard card;
    protected final Pin pin;
    protected final boolean custom;

    protected PinSlotView slotView;

    // widget 实例缓存：值类型/值对象变化才重建，避免连线/改标题时反复 newInstance
    private PinWidget<? extends PinBase> widget;
    private PinInfo widgetInfo;
    private PinBase widgetValue;

    // 一次用户编辑的值快照：触摸按下时抓旧值，失焦/换针脚/值替换时提交成一条撤销命令
    private PinBase editBeforeValue;
    private boolean editingValue = false;
    private static PinView editingPinView;

    // 把值写入针脚剪贴板，其他同类针脚即可粘贴
    public static void copyPinValue(PinObject pinObject) {
        if (pinObject == null) return;
        PinBase copy = pinObject.copy();
        if (copy instanceof PinObject object) {
            copyValue = object;
            BlueprintView.tryRefreshPinView();
        }
    }

    // 查看当前剪贴板针脚值（不消费）
    public static PinObject peekCopyValue() {
        return copyValue;
    }

    // 取出剪贴板针脚值并清空
    public static PinObject consumeCopyValue() {
        PinObject object = copyValue;
        copyValue = null;
        return object;
    }

    public PinView(@NonNull Context context, ActionCard card, Pin pin, boolean custom) {
        super(context);
        this.card = card;
        this.pin = pin;
        this.custom = custom;

        pin.addListener(this);
    }

    protected void init() {
        invalidateSlotBase();           // 槽位控件重建后坐标缓存作废
        ViewGroup slotBox = getSlotBox();
        if (slotBox != null) {
            slotBox.removeAllViews();
            PinInfo info = PinInfo.getPinInfo(pin.getValue());
            try {
                Constructor<? extends PinSlotView> constructor = slotConstructorCache.get(info.getSlot());
                if (constructor == null) {
                    constructor = info.getSlot().getConstructor(Context.class, Pin.class);
                    slotConstructorCache.put(info.getSlot(), constructor);
                }
                slotView = constructor.newInstance(getContext(), pin);
                slotBox.addView(slotView);
            } catch (IllegalAccessException | InstantiationException | NoSuchMethodException | InvocationTargetException e) {
                AppLog.e(e);
            }
        }

        Button removeButton = getRemoveButton();
        if (removeButton != null) {
            removeButton.setVisibility(pin.isDynamic() ? VISIBLE : GONE);
            removeButton.setOnClickListener(v -> card.removePin(pin));
        }

        // 拖动柄只出现在可拖动排序的卡片里，且只给动态添加的针脚做提示
        Button dragButton = getDragButton();
        if (dragButton != null) {
            boolean dragAble = card instanceof IDynamicPinCard && pin.isDynamic();
            dragButton.setVisibility(dragAble ? VISIBLE : GONE);
        }

        Button copyButton = getCopyAndPasteButton();
        if (copyButton != null) {
            copyButton.setOnClickListener(v -> {
                if (copyValue == null || !pin.isSameClass(copyValue)) {
                    copyValue = (PinObject) pin.getValue().copy();
                    BlueprintView.tryRefreshPinView();
                } else {
                    beginValueEdit();
                    pin.getValue().sync(copyValue);
                    copyValue = null;
                    // 同步是就地改值、不换值对象，控件缓存不会重建，必须强制重建才能显示新值
                    rebuildWidget();
                    commitValueEdit();
                    BlueprintView.tryRefreshPinView();
                }
            });
        }

        refreshPin();
    }

    // ===== 一次值编辑的边界 =====

    // 开始一次值编辑：换到另一个针脚时先把上一个提交掉
    public void beginValueEdit() {
        if (editingPinView != null && editingPinView != this) {
            editingPinView.commitValueEdit();
        }
        if (editingValue) return;
        PinBase value = pin.getValue();
        editBeforeValue = value == null ? null : value.copy();
        editingValue = true;
        editingPinView = this;
    }

    // 提交本次值编辑；值没变化不记命令
    public void commitValueEdit() {
        if (!editingValue) return;
        PinBase value = pin.getValue();
        PinBase after = value == null ? null : value.copy();
        if (!sameValue(editBeforeValue, after)) {
            recordValueChange(editBeforeValue, after);
        }
        editingValue = false;
        editBeforeValue = null;
        if (editingPinView == this) editingPinView = null;
    }

    // 画布/其它卡片点下时提交残留的值编辑
    public static void commitActiveValueEdit() {
        if (editingPinView != null) editingPinView.commitValueEdit();
    }

    private void recordValueChange(PinBase before, PinBase after) {
        if (card != null) card.recordPinValue(pin, before, after);
    }

    private boolean sameValue(PinBase left, PinBase right) {
        if (left == right) return true;
        if (left == null || right == null) return false;
        try {
            return GsonUtil.toJson(left).equals(GsonUtil.toJson(right));
        } catch (Exception e) {
            return false;
        }
    }

    // 文本框失焦/回车时提交；开关、选择等一步式控件由 onValueUpdated 提交
    private void attachValueCommitListeners(View view) {
        if (view instanceof EditText editText) {
            editText.setOnFocusChangeListener((v, hasFocus) -> {
                if (!hasFocus) commitValueEdit();
            });
            editText.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId != EditorInfo.IME_NULL
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    commitValueEdit();
                }
                return false;
            });
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                attachValueCommitListeners(group.getChildAt(i));
            }
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        // 只在点中值区域时抓旧值：点针脚槽是拖连线，别为此深拷贝图片/长列表
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN && isTouchInWidgetBox(event)) {
            beginValueEdit();
        }
        return super.onInterceptTouchEvent(event);
    }

    private boolean isTouchInWidgetBox(MotionEvent event) {
        ViewGroup box = getWidgetBox();
        if (box == null || box.getVisibility() != VISIBLE || box.getWidth() <= 0 || box.getHeight() <= 0) {
            return false;
        }
        PointF pos = DisplayUtil.getLocationRelativeToView(box, this);
        RectF area = new RectF(pos.x, pos.y, pos.x + box.getWidth(), pos.y + box.getHeight());
        return area.contains(event.getX(), event.getY());
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // 抑制一下recycleView的滚动，让针脚连线能够生效
        if (card instanceof IDynamicPinCard dynamicPinCard) {
            float x = event.getX();
            float y = event.getY();
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                PointF pointF = DisplayUtil.getLocationRelativeToView(this, card);
                if (card.getLinkAblePinView((x + pointF.x) * card.getScaleX(), (y + pointF.y) * card.getScaleY()) == this) {
                    dynamicPinCard.suppressLayout();
                }
            }
        }
        return super.onTouchEvent(event);
    }

    public abstract Button getRemoveButton();

    // 可拖动排序的针脚布局提供拖动柄，其余返回 null
    public Button getDragButton() {
        return null;
    }

    public abstract ViewGroup getSlotBox();

    public abstract TextView getTitleView();

    public abstract ViewGroup getWidgetBox();

    public abstract Button getCopyAndPasteButton();

    public void refreshPin() {
        invalidateSlotBase();           // 值控件可能换了尺寸，槽位坐标重新取一次
        if (slotView != null) slotView.setLinked(pin.isLinked());

        TextView textView = getTitleView();
        if (textView != null) {
            textView.setVisibility(VISIBLE);
            textView.setText(pin.getTitle());
            if (pin.getTitle() == null || pin.getTitle().isEmpty()) {
                if (pin.isVertical()) {
                    textView.setText(R.string.pin_execute);
                } else {
                    textView.setVisibility(GONE);
                }
            }
        }

        refreshCopyButton();

        ViewGroup widgetBox = getWidgetBox();
        if (widgetBox != null) {
            PinInfo info = PinInfo.getPinInfo(pin.getValue());
            if (info == null || info.getWidget() == null) {
                widgetBox.removeAllViews();
                widget = null;
                widgetInfo = null;
                widgetValue = null;
            } else if (widgetInfo != info || widget == null || widgetValue != pin.getValue()) {
                // 仅当 PinInfo（值类型）或值对象变化、或首次才重建
                widgetBox.removeAllViews();
                try {
                    Constructor<? extends PinWidget<? extends PinBase>> constructor = widgetConstructorCache.get(info);
                    if (constructor == null) {
                        constructor = info.getWidget().getConstructor(Context.class, ActionCard.class, PinView.class, info.getClazz(), boolean.class);
                        widgetConstructorCache.put(info, constructor);
                    }
                    widget = constructor.newInstance(getContext(), card, this, pin.getValue(), custom);
                    widgetInfo = info;
                    widgetValue = pin.getValue();
                    widgetBox.addView(widget);
                    attachValueCommitListeners(widget);
                } catch (Exception e) {
                    AppLog.e(e);
                }
            }
            // 否则复用 widget，不重建；slot 的 setLinked 已在上面单独处理
        }
    }

    // 就地改值（如粘贴）后强制重建值控件：控件缓存按值对象身份复用，不换对象就不会重建
    private void rebuildWidget() {
        widget = null;
        widgetInfo = null;
        widgetValue = null;
        refreshPin();
    }

    public void refreshCopyButton() {
        MaterialButton button = (MaterialButton) getCopyAndPasteButton();
        if (button == null) return;

        boolean visible = (pin.getValue() instanceof PinObject) && (!pin.isLinked());
        button.setVisibility(visible ? View.VISIBLE : View.GONE);

        if (copyValue == null || !pin.isSameClass(copyValue)) {
            button.setIconResource(R.drawable.icon_copy);
        } else {
            button.setIconResource(R.drawable.icon_content_paste);
        }
    }

    // 旋转/屏幕尺寸变化后刷新值控件：坐标针脚要按新屏幕重新解析像素
    public void refreshWidgetValue() {
        if (widget != null) widget.refreshValue();
    }

    public void expand(Action.ExpandType expandType) {
        if (pin instanceof AlwaysShowPin) return;
        if (pin instanceof NotShowPin) {
            setVisibility(GONE);
            return;
        }

        if (pin.showAble(card.getTask())) {
            // 全显示
            if (expandType == Action.ExpandType.FULL) {
                setVisibility(VISIBLE);
            } else {
                // 连接不为空，必须显示
                if (pin.getLinks().isEmpty()) {
                    // 半开的显示非隐藏针脚
                    if (expandType == Action.ExpandType.HALF) {
                        if (pin.isHide()) setVisibility(GONE);
                        else setVisibility(VISIBLE);
                    } else setVisibility(GONE);
                } else {
                    setVisibility(VISIBLE);
                }
            }
        } else {
            setVisibility(GONE);
        }
    }

    // 槽位相对卡片的「布局坐标」缓存：父链回溯 + 宽高换算只在布局变化后做一次，
    // 平移/缩放每帧只做乘法（此前每条连线每帧要 2~4 次 getLocationRelativeToView）
    private float slotBaseX, slotBaseY;
    private boolean slotBaseValid = false;

    public void invalidateSlotBase() {
        slotBaseValid = false;
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        // 卡片内换行、改宽、重排都会走到这里，坐标缓存随之失效
        slotBaseValid = false;
    }

    public PointF getSlotPosInLayout(float scale) {
        return getSlotPosInLayout(scale, new PointF());
    }

    // 复用调用方传入的 PointF，画布每帧批量算端点时不再逐条 new
    public PointF getSlotPosInLayout(float scale, PointF out) {
        if (!slotBaseValid) computeSlotBase();
        out.set(slotBaseX * scale + card.getX(), slotBaseY * scale + card.getY());
        return out;
    }

    private void computeSlotBase() {
        View view = getSlotBox();
        if (view == null) {
            slotBaseX = 0;
            slotBaseY = 0;
            slotBaseValid = true;
            return;
        }
        PointF pos = DisplayUtil.getLocationRelativeToView(view, card);
        float x = pos.x;
        float y = pos.y;
        if (pin.isVertical()) {
            x += view.getWidth() / 2f;
            if (pin.isOut()) y += view.getHeight();
        } else {
            y += view.getHeight() / 2f;
            if (pin.isOut()) x += view.getWidth();
        }
        slotBaseX = x;
        slotBaseY = y;
        slotBaseValid = true;
    }

    public ActionCard getCard() {
        return card;
    }

    public Pin getPin() {
        return pin;
    }

    @ColorInt
    public int getPinColor() {
        if (slotView != null) return slotView.getPinColor();
        return Color.GRAY;
    }

    @Override
    public void onLinkedTo(Task task, Pin origin, Pin to) {
        post(this::refreshPin);
    }

    @Override
    public void onUnLinkedFrom(Task task, Pin origin, Pin from) {
        post(this::refreshPin);
    }

    @Override
    public void onValueReplaced(Task task, Pin origin, PinBase value) {
        // 对话框/变量选择等整值替换：一次操作记一条
        if (editingValue) {
            PinBase after = value == null ? null : value.copy();
            if (!sameValue(editBeforeValue, after)) {
                recordValueChange(editBeforeValue, after);
            }
            editingValue = false;
            editBeforeValue = null;
            if (editingPinView == this) editingPinView = null;
        }
        post(this::init);
    }

    @Override
    public void onValueUpdated(Task task, Pin origin, PinBase value) {
        // 内联控件逐字符改值：连续编辑由 BlueprintUndoManager 合并成一条
        if (!editingValue) return;
        PinBase after = pin.getValue() == null ? null : pin.getValue().copy();
        if (sameValue(editBeforeValue, after)) return;
        recordValueChange(editBeforeValue, after);
        editBeforeValue = after;
    }

    @Override
    public void onTitleChanged(Pin origin, String title) {
        post(this::refreshPin);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // 针脚视图会被列表回收后重新挂回来，重新挂载时要把监听补上
        pin.addListener(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        commitValueEdit();
        pin.removeListener(this);
        super.onDetachedFromWindow();
    }
}
