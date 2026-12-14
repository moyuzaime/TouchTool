package top.bogey.touch_tool.ui.blueprint.selecter.multi_select;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.PopupWindow;

import androidx.recyclerview.widget.LinearLayoutManager;

import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.databinding.PopupPinMultiSelectDropdownBinding;
import top.bogey.touch_tool.ui.blueprint.BlueprintCardColors;
import top.bogey.touch_tool.ui.blueprint.pin_widget.PinWidgetMultiSelectDropdownAdapter;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

// 贴着针脚弹出的多选浮层（图二样式）：搜索 + 勾选列表，勾选立即回写；
// 普通多选和「多选下拉」共用，不再走居中大弹窗。
public final class MultiSelectPopup {
    private static final int POPUP_WIDTH_DP = 240;
    private static final int POPUP_MAX_HEIGHT_DP = 400;
    private static final int POPUP_ITEM_HEIGHT_DP = 48;
    private static final int POPUP_MAX_ROWS = 5;

    private final Context context;
    private final PinMultiSelect pinBase;
    private final View anchor;
    private final Runnable onChanged;
    private final Runnable onDismiss;
    private PopupWindow popup;
    private PopupPinMultiSelectDropdownBinding binding;
    private PinWidgetMultiSelectDropdownAdapter adapter;
    private int popupWidth;

    private MultiSelectPopup(Context context, PinMultiSelect pinBase, View anchor,
                             Runnable onChanged, Runnable onDismiss) {
        this.context = context;
        this.pinBase = pinBase;
        this.anchor = anchor;
        this.onChanged = onChanged;
        this.onDismiss = onDismiss;
    }

    public static void show(Context context, PinMultiSelect pinBase, View anchor,
                            Runnable onChanged, Runnable onDismiss) {
        if (context == null || pinBase == null || anchor == null) return;
        new MultiSelectPopup(context, pinBase, anchor, onChanged, onDismiss).show();
    }

    public static void show(Context context, PinMultiSelect pinBase, View anchor, Runnable onChanged) {
        show(context, pinBase, anchor, onChanged, null);
    }

    private void show() {
        popupWidth = Math.min(
                (int) DisplayUtil.dp2px(context, POPUP_WIDTH_DP),
                context.getResources().getDisplayMetrics().widthPixels - (int) DisplayUtil.dp2px(context, 32));
        binding = PopupPinMultiSelectDropdownBinding.inflate(LayoutInflater.from(context));
        BlueprintCardColors colors = BlueprintCardColors.resolve(context);
        binding.getRoot().setCardBackgroundColor(colors.surface());
        binding.getRoot().setStrokeColor(colors.stroke());
        binding.selectionBox.setLayoutManager(new LinearLayoutManager(context));
        adapter = new PinWidgetMultiSelectDropdownAdapter(pinBase, this::onSelectionChanged);
        binding.selectionBox.setAdapter(adapter);
        binding.searchEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                if (adapter == null) return;
                adapter.filter(s == null ? "" : s.toString());
                refreshChrome();
            }
        });
        binding.clearButton.setOnClickListener(v -> {
            if (adapter != null) adapter.clearSelection();
        });

        popup = new PopupWindow(binding.getRoot(), popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.setElevation(DisplayUtil.dp2px(context, 6));
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NEEDED);
        popup.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        popup.setOnDismissListener(() -> {
            popup = null;
            binding = null;
            adapter = null;
            if (onDismiss != null) onDismiss.run();
        });

        refreshChrome();
        popup.showAsDropDown(anchor, 0, (int) DisplayUtil.dp2px(context, 4));
    }

    private void onSelectionChanged() {
        if (adapter == null) return;
        List<PinMultiSelect.MultiSelectObject> selected = adapter.getSelectedObjects();
        pinBase.clear();
        for (PinMultiSelect.MultiSelectObject object : selected) {
            Object value = object.value();
            if (value instanceof String string) {
                pinBase.add(new top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString(string));
            } else if (value instanceof Integer integer) {
                pinBase.add(new top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger(integer));
            }
        }
        if (onChanged != null) onChanged.run();
        // 勾选过程中不重新测量/刷新浮层高度：在触摸回调里 update PopupWindow 会被系统当成失焦并收起
        if (binding != null) {
            binding.clearButton.setVisibility(adapter.hasSelection() ? View.VISIBLE : View.GONE);
        }
    }

    private void refreshChrome() {
        if (binding == null || adapter == null) return;
        int count = adapter.getItemCount();
        boolean empty = count == 0;
        binding.emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.selectionBox.setVisibility(empty ? View.GONE : View.VISIBLE);
        int listHeight = Math.min(count, POPUP_MAX_ROWS)
                * (int) DisplayUtil.dp2px(context, POPUP_ITEM_HEIGHT_DP);
        ViewGroup.LayoutParams params = binding.selectionBox.getLayoutParams();
        if (params.height != listHeight) {
            params.height = listHeight;
            binding.selectionBox.setLayoutParams(params);
        }
        binding.clearButton.setVisibility(adapter.hasSelection() ? View.VISIBLE : View.GONE);
        measureAndUpdateHeight();
    }

    private void measureAndUpdateHeight() {
        if (popup == null || binding == null) return;
        View root = binding.getRoot();
        root.measure(View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = Math.min(root.getMeasuredHeight(),
                (int) DisplayUtil.dp2px(context, POPUP_MAX_HEIGHT_DP));
        if (popup.isShowing()) {
            popup.update(popupWidth, height);
        } else {
            popup.setHeight(height);
        }
    }
}
