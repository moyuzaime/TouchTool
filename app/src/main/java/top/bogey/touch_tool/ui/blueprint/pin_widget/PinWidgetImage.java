package top.bogey.touch_tool.ui.blueprint.pin_widget;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.view.LayoutInflater;

import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.imageview.ShapeableImageView;

import java.io.IOException;
import java.io.InputStream;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.image.ImageMatchPins;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.databinding.PinWidgetImageBinding;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.undo.PinValuesCommand;
import top.bogey.touch_tool.ui.blueprint.picker.ImagePickerPreview;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.selecter.select_icon.SelectIconDialog;
import top.bogey.touch_tool.utils.DisplayUtil;

@SuppressLint("ViewConstructor")
public class PinWidgetImage extends PinWidget<PinImage> {
    private final PinWidgetImageBinding binding;

    public PinWidgetImage(@NonNull Context context, ActionCard card, PinView pinView, PinImage pinBase, boolean custom) {
        super(context, card, pinView, pinBase, custom);
        binding = PinWidgetImageBinding.inflate(LayoutInflater.from(context), this, true);
        init();
    }

    @Override
    protected void initBase() {
        binding.image.setImageBitmap(pinBase.getImage());
        binding.image.setOnClickListener(v -> {
            Bitmap bitmap = pinBase.getImage();
            if (bitmap == null) return;

            ShapeableImageView view = new ShapeableImageView(getContext());
            view.setImageBitmap(bitmap);

            new MaterialAlertDialogBuilder(getContext())
                    .setPositiveButton(R.string.enter, null)
                    .setNegativeButton(R.string.clear, (dialog, which) -> {
                        pinBase.setImage(null);
                        pinView.getPin().notifyValueUpdated(card.getTask());
                        binding.image.setImageBitmap(null);
                    })
                    .setView(view)
                    .show();

            int margin = (int) DisplayUtil.dp2px(getContext(), 16);
            DisplayUtil.setViewMargin(view, margin, margin, margin, margin);
        });

        switch (pinBase.getSubType()) {
            case NORMAL -> binding.pickButton.setOnClickListener(v -> openPicker());
            case WITH_ICON -> binding.pickButton.setOnClickListener(v -> new SelectIconDialog(getContext(), result -> {
                pinBase.setImage(result);
                pinView.getPin().notifyValueUpdated(card.getTask());
                binding.image.setImageBitmap(result);
            }).show());
            case FILE_CONTENT -> binding.pickButton.setOnClickListener(v -> {
                MainActivity activity = MainApplication.getInstance().getActivity();
                activity.launcherPickMedia((code, intent) -> {
                    if (code == Activity.RESULT_OK) {
                        Bitmap bitmap = null;
                        Uri uri = intent.getData();
                        if (uri != null) {
                            try (InputStream inputStream = activity.getContentResolver().openInputStream(uri)) {
                                bitmap = BitmapFactory.decodeStream(inputStream);
                            } catch (IOException ignored) {
                            }
                        }
                        pinBase.setImage(bitmap);
                        pinView.getPin().notifyValueUpdated(card.getTask());
                        binding.image.setImageBitmap(bitmap);
                    }
                }, ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE);
            });
        }
    }

    // 在打开时捕获来源，悬浮窗关闭时卡片可能已被画布回收。
    private void openPicker() {
        var action = card.getAction();
        var task = card.getTask();
        var pin = pinView.getPin();
        if (action instanceof ImageMatchPins.Owner owner && owner.imageOptions().isTemplate(pin)) {
            CardLayoutView layout = card.getParent() instanceof CardLayoutView parent ? parent : null;
            PinView.commitActiveValueEdit();
            ImagePickerPreview.forTemplate(getContext(), pinBase.getImage(), owner.imageOptions(), values -> {
                if (task.getAction(action.getId()) != action || action.isLocked()) return;
                if (layout != null) {
                    if (layout.getTask() == task) layout.applyPinValues(action, values);
                } else {
                    new PinValuesCommand(task, action, values).redo();
                }
            }).show();
            return;
        }
        new ImagePickerPreview(getContext(), image -> {
            pinBase.setImage(image);
            pin.notifyValueUpdated(task);
            binding.image.setImageBitmap(image);
        }, pinBase.getImage(), null).show();
    }

    @Override
    protected void initCustom() {

    }
}
