package top.bogey.touch_tool.ui.blueprint.pin_widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.text.Editable;
import android.view.LayoutInflater;
import android.widget.ArrayAdapter;
import android.widget.ListView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.ListPopupWindow;

import com.google.android.material.shape.MaterialShapeDrawable;

import java.util.ArrayList;
import java.util.Arrays;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.databinding.PinWidgetSelectBinding;
import top.bogey.touch_tool.databinding.PinWidgetSelectOptionsBinding;
import top.bogey.touch_tool.ui.blueprint.BlueprintCardColors;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.card.InputConfigActionFloatCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

@SuppressLint("ViewConstructor")
public class PinWidgetSelect extends PinWidget<PinSingleSelect> {
    private final PinWidgetSelectBinding binding;
    private ArrayAdapter<String> adapter;

    public PinWidgetSelect(@NonNull Context context, ActionCard card, PinView pinView, PinSingleSelect pinBase, boolean custom) {
        super(context, card, pinView, pinBase, custom);
        binding = PinWidgetSelectBinding.inflate(LayoutInflater.from(context), this, true);
        init();
    }

    @Override
    protected void initBase() {
        binding.spinner.setOnClickListener(v -> {
            if (adapter == null) {
                adapter = new ArrayAdapter<>(getContext(), R.layout.popup_pin_select_item, new ArrayList<>(pinBase.getOptions()));
            }
            ListPopupWindow popup = new ListPopupWindow(getContext());
            popup.setAdapter(adapter);
            popup.setAnchorView(binding.spinner);
            popup.setModal(true);
            popup.setBackgroundDrawable(popupBackground());
            popup.setContentWidth(DisplayUtil.measureArrayAdapterContentWidth(getContext(), adapter));
            popup.setOnItemClickListener((parent, view, position, id) -> {
                pinBase.setValue(adapter.getItem(position));
                binding.spinner.setText(pinBase.getValue());
                pinView.getPin().notifyValueUpdated(card.getTask());
                // 下拉值可能决定其它针脚的显隐（如「传感器类型=翻转」才显示「翻转方向」），
                // 必须让卡片重新按 showAble 求值一遍，否则切了类型那几个针脚依旧是隐藏的
                card.onPinChanged(pinView.getPin());
                popup.dismiss();
            });
            popup.show();
            // 列表按当前针脚值恢复选中态，滚动复用时由 ListView 同步每行的 checked。
            ListView list = popup.getListView();
            if (list != null) {
                list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
                int index = adapter.getPosition(pinBase.getValue());
                if (index >= 0) list.setItemChecked(index, true);
            }

            if (card instanceof InputConfigActionFloatCard) {
                post(() -> DisplayUtil.setListPopupWindowAutoHeight(popup));
            }
        });
        binding.spinner.setText(pinBase.getValue());
    }

    // 使用不透明卡面，避免菜单叠在卡片文字上时透出下层内容。
    private MaterialShapeDrawable popupBackground() {
        BlueprintCardColors colors = BlueprintCardColors.resolve(getContext());
        MaterialShapeDrawable background = new MaterialShapeDrawable();
        background.setFillColor(ColorStateList.valueOf(colors.surface()));
        background.setStroke(DisplayUtil.dp2px(getContext(), 1), colors.stroke());
        background.setCornerSize(DisplayUtil.dp2px(getContext(), 12));
        int padding = (int) DisplayUtil.dp2px(getContext(), 6);
        background.setPadding(padding, padding, padding, padding);
        return background;
    }

    @Override
    protected void initCustom() {
        // 只有编辑自定义选项的场景需要文本输入框。
        PinWidgetSelectOptionsBinding options = PinWidgetSelectOptionsBinding.bind(binding.editOptionsStub.inflate());
        options.editText.setText(pinBase.getOptionsString());
        options.editText.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                if (s == null || s.length() == 0) {
                    pinBase.setOptions(new ArrayList<>());
                    pinBase.setValue(null);
                } else {
                    String value = s.toString();
                    String[] split = value.split("[,，]");
                    pinBase.setOptions(new ArrayList<>(Arrays.asList(split)));
                }
                if (adapter != null) {
                    adapter.clear();
                    adapter.addAll(pinBase.getOptions());
                }
                binding.spinner.setText(pinBase.getValue());
            }
        });
    }
}
