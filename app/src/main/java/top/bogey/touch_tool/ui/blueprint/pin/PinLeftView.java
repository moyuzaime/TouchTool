package top.bogey.touch_tool.ui.blueprint.pin;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.databinding.PinLeftBinding;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.card.IDynamicPinCard;
import android.view.View;
import top.bogey.touch_tool.ui.blueprint.widget.BlueprintIconButton;

@SuppressLint("ViewConstructor")
public class PinLeftView extends PinView {
    private final PinLeftBinding binding;
    private View dragButton;
    private View removeButton;

    public PinLeftView(@NonNull Context context, ActionCard card, Pin pin) {
        super(context, card, pin, false);
        binding = PinLeftBinding.inflate(LayoutInflater.from(context), this, true);
        init();
    }

    @Override
    public void refreshPin() {
        super.refreshPin();
        binding.pinBox.setVisibility(pin.isLinked() ? GONE : VISIBLE);
    }

    @Override
    public ViewGroup getSlotBox() {
        return binding.pinSlotBox;
    }

    @Override
    public TextView getTitleView() {
        return binding.title;
    }

    @Override
    public View getDragButton() {
        if (dragButton == null && pin.isDynamic() && card instanceof IDynamicPinCard) {
            dragButton = binding.dragButtonStub.inflate();
        }
        return dragButton;
    }

    @Override
    public View getRemoveButton() {
        // 固定针脚不需要删除控件。
        if (removeButton == null && pin.isDynamic()) removeButton = binding.removeButtonStub.inflate();
        return removeButton;
    }

    @Override
    public ViewGroup getWidgetBox() {
        return binding.pinBox;
    }

    @Override
    public BlueprintIconButton getCopyAndPasteButton() {
        return binding.cpButton;
    }
}
