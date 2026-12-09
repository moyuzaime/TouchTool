package top.bogey.touch_tool.ui.blueprint.pin_widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.PopupWindow;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelectDropdown;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.databinding.PinWidgetMultiSelectDropdownBinding;
import top.bogey.touch_tool.databinding.PopupPinMultiSelectDropdownBinding;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

@SuppressLint("ViewConstructor")
public class PinWidgetMultiSelectDropdown extends PinWidget<PinMultiSelectDropdown> {
    private static final int POPUP_WIDTH_DP = 240;
    private static final int POPUP_MAX_HEIGHT_DP = 400;
    private static final int POPUP_ITEM_HEIGHT_DP = 48;
    private static final int POPUP_MAX_ROWS = 5;

    private final PinWidgetMultiSelectDropdownBinding binding;
    private PopupWindow popup;
    private PopupPinMultiSelectDropdownBinding popupBinding;
    private PinWidgetMultiSelectDropdownAdapter adapter;
    private int popupWidth;

    public PinWidgetMultiSelectDropdown(@NonNull Context context, ActionCard card, PinView pinView, PinMultiSelectDropdown pinBase, boolean custom) {
        super(context, card, pinView, pinBase, custom);
        binding = PinWidgetMultiSelectDropdownBinding.inflate(LayoutInflater.from(context), this, true);
        init();
    }

    @Override
    protected void initBase() {
        binding.field.setOnClickListener(v -> showPopup());
        refreshFieldText();
    }

    @Override
    protected void initCustom() {
    }

    @Override
    public void refreshValue() {
        refreshFieldText();
    }

    @Override
    protected void onDetachedFromWindow() {
        dismissPopup();
        super.onDetachedFromWindow();
    }

    // 卡片上的回显：未选择表示不过滤，显示「全部」
    private void refreshFieldText() {
        List<PinMultiSelect.MultiSelectObject> selected = getSelectedObjects();
        if (selected.isEmpty()) {
            binding.field.setText(R.string.multi_select_all);
            return;
        }
        StringBuilder builder = new StringBuilder();
        for (PinMultiSelect.MultiSelectObject object : selected) {
            if (builder.length() > 0) builder.append('、');
            builder.append(object.title());
        }
        binding.field.setText(builder);
    }

    private List<PinMultiSelect.MultiSelectObject> getSelectedObjects() {
        List<PinMultiSelect.MultiSelectObject> result = new ArrayList<>();
        for (PinMultiSelect.MultiSelectObject object : pinBase.getSelectObjects()) {
            for (PinObject value : pinBase) {
                if (sameValue(object.value(), value)) {
                    result.add(object);
                    break;
                }
            }
        }
        return result;
    }

    private static boolean sameValue(Object selectValue, PinObject value) {
        if (value instanceof PinString pinString) return selectValue.equals(pinString.getValue());
        if (value instanceof PinNumber<?> pinNumber) return selectValue.equals(pinNumber.getValue());
        return false;
    }

    private void showPopup() {
        if (popup != null) {
            dismissPopup();
            return;
        }

        Context context = getContext();
        popupWidth = Math.min(
                (int) DisplayUtil.dp2px(context, POPUP_WIDTH_DP),
                context.getResources().getDisplayMetrics().widthPixels - (int) DisplayUtil.dp2px(context, 32));
        popupBinding = PopupPinMultiSelectDropdownBinding.inflate(LayoutInflater.from(context));
        popupBinding.selectionBox.setLayoutManager(new LinearLayoutManager(context));
        adapter = new PinWidgetMultiSelectDropdownAdapter(pinBase, this::onSelectionChanged);
        popupBinding.selectionBox.setAdapter(adapter);
        popupBinding.searchEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                if (adapter == null) return;
                adapter.filter(s == null ? "" : s.toString());
                refreshPopupChrome();
            }
        });
        popupBinding.clearButton.setOnClickListener(v -> {
            if (adapter != null) adapter.clearSelection();
        });

        popup = new PopupWindow(popupBinding.getRoot(), popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.setElevation(DisplayUtil.dp2px(context, 6));
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NEEDED);
        popup.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        popup.setOnDismissListener(() -> {
            pinView.commitValueEdit();
            popup = null;
            popupBinding = null;
            adapter = null;
        });

        refreshPopupChrome();
        popup.showAsDropDown(binding.field, 0, (int) DisplayUtil.dp2px(context, 4));
    }

    private void dismissPopup() {
        if (popup == null) return;
        popup.dismiss();
        popup = null;
        popupBinding = null;
        adapter = null;
    }

    private void onSelectionChanged() {
        if (adapter == null) return;
        List<PinMultiSelect.MultiSelectObject> selected = adapter.getSelectedObjects();
        pinBase.clear();
        for (PinMultiSelect.MultiSelectObject object : selected) {
            Object value = object.value();
            if (value instanceof String string) {
                pinBase.add(new PinString(string));
            } else if (value instanceof Integer integer) {
                pinBase.add(new PinInteger(integer));
            }
        }
        refreshFieldText();
        pinView.getPin().notifyValueUpdated(card.getTask());
        refreshPopupChrome();
    }

    // 搜索/勾选后面板高度随可见选项数变化，清空按钮只在有选中项时出现
    private void refreshPopupChrome() {
        if (popupBinding == null || adapter == null) return;
        int count = adapter.getItemCount();
        boolean empty = count == 0;
        popupBinding.emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        popupBinding.selectionBox.setVisibility(empty ? View.GONE : View.VISIBLE);
        int listHeight = Math.min(count, POPUP_MAX_ROWS) * (int) DisplayUtil.dp2px(getContext(), POPUP_ITEM_HEIGHT_DP);
        ViewGroup.LayoutParams params = popupBinding.selectionBox.getLayoutParams();
        if (params.height != listHeight) {
            params.height = listHeight;
            popupBinding.selectionBox.setLayoutParams(params);
        }
        popupBinding.clearButton.setVisibility(adapter.hasSelection() ? View.VISIBLE : View.GONE);
        measureAndUpdatePopupHeight();
    }

    private void measureAndUpdatePopupHeight() {
        if (popup == null || popupBinding == null) return;
        View root = popupBinding.getRoot();
        root.measure(View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = Math.min(root.getMeasuredHeight(), (int) DisplayUtil.dp2px(getContext(), POPUP_MAX_HEIGHT_DP));
        if (popup.isShowing()) {
            popup.update(popupWidth, height);
        } else {
            popup.setHeight(height);
        }
    }
}
