package top.bogey.touch_tool.ui.blueprint.pin_widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.Editable;
import android.view.LayoutInflater;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.ListPopupWindow;

import java.util.ArrayList;
import java.util.Arrays;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.databinding.PinWidgetSelectBinding;
import top.bogey.touch_tool.databinding.PinWidgetSelectOptionsBinding;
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
                adapter = new ArrayAdapter<>(getContext(), R.layout.widget_textview_item, new ArrayList<>(pinBase.getOptions()));
            }
            ListPopupWindow popup = new ListPopupWindow(getContext());
            popup.setAdapter(adapter);
            popup.setAnchorView(binding.spinner);
            popup.setModal(true);
            popup.setWidth(DisplayUtil.measureArrayAdapterContentWidth(getContext(), adapter));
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

            if (card instanceof InputConfigActionFloatCard) {
                post(() -> DisplayUtil.setListPopupWindowAutoHeight(popup));
            }
        });
        binding.spinner.setText(pinBase.getValue());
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
