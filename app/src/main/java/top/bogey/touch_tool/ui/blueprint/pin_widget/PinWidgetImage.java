package top.bogey.touch_tool.ui.blueprint.pin_widget;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.view.LayoutInflater;
import android.widget.Toast;

import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.imageview.ShapeableImageView;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.image.FindImageBatchAction;
import top.bogey.touch_tool.bean.action.image.ImageMatchPins;
import top.bogey.touch_tool.bean.action.list.MakeListAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.PinWidgetImageBinding;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.undo.PinValuesCommand;
import top.bogey.touch_tool.ui.blueprint.picker.ImagePickerPreview;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.selecter.select_icon.SelectIconDialog;
import top.bogey.touch_tool.ui.custom.ChoiceMenu;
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
        CardLayoutView layout = card.getParent() instanceof CardLayoutView parent ? parent : null;
        if (action instanceof ImageMatchPins.Owner owner && owner.imageOptions().isTemplate(pin)) {
            PinView.commitActiveValueEdit();
            ImagePickerPreview.forTemplate(getContext(), pinBase.getImage(), owner.imageOptions(), values -> {
                if (task.getAction(action.getId()) != action || action.isLocked()) return;
                applyValues(task, layout, values);
            }).show();
            return;
        }
        if (action instanceof MakeListAction list && list.getPinById(pin.getId()) == pin
                && openBatchPicker(task, layout, list, pin)) return;
        if (new PickerTestPins(card, pinView).openOcrImage()) return;
        new ImagePickerPreview(getContext(), image -> {
            pinBase.setImage(image);
            pin.notifyValueUpdated(task);
            binding.image.setImageBitmap(image);
        }, pinBase.getImage()).show();
    }

    // 每次打开都重查连线。同一列表可供多张卡使用，按画布位置列出可编辑的目标卡。
    private boolean openBatchPicker(Task task, CardLayoutView layout, MakeListAction list, Pin item) {
        Pin output = list.getListPin();
        List<FindImageBatchAction> batches = new ArrayList<>();
        for (String id : output.getLinks().values()) {
            if (task.getAction(id) instanceof FindImageBatchAction batch
                    && !batch.isLocked() && batch.usesTargetsFrom(output)) batches.add(batch);
        }
        if (batches.isEmpty()) return false;
        PinView.commitActiveValueEdit();
        if (batches.size() == 1) {
            showBatchPreview(task, layout, list, item, batches.get(0));
        } else {
            batches.sort(Comparator.comparingInt((FindImageBatchAction batch) -> batch.getPos().y)
                    .thenComparingInt(batch -> batch.getPos().x).thenComparing(FindImageBatchAction::getId));
            List<String> names = new ArrayList<>();
            for (var batch : batches) {
                names.add(getContext().getString(R.string.vision_batch_preview_card,
                        batch.getValidDescription(), batch.getPos().x, batch.getPos().y));
            }
            ChoiceMenu.show(binding.pickButton, names, -1,
                    index -> showBatchPreview(task, layout, list, item, batches.get(index)));
        }
        return true;
    }

    // 以针脚对象定位图片，重排不影响保存。断线、删卡或锁定后不再写入任何一端。
    private void showBatchPreview(Task task, CardLayoutView layout, MakeListAction list, Pin item, FindImageBatchAction batch) {
        Context context = getContext();
        PinImage original = pinBase;
        if (item.getValue() != original) return;
        ImagePickerPreview.forListItem(context, item, batch, values -> {
            if (task.getAction(list.getId()) != list || task.getAction(batch.getId()) != batch
                    || list.getPinById(item.getId()) != item || item.getValue() != original
                    || list.isLocked() || batch.isLocked() || !batch.usesTargetsFrom(list.getListPin())
                    || (layout != null && layout.getTask() != task)) {
                Toast.makeText(context, R.string.vision_batch_preview_changed, Toast.LENGTH_SHORT).show();
                return;
            }
            applyValues(task, layout, values);
        }).show();
    }

    // 图片和参数共用一次保存与撤销，未挂到画布的卡片直接通知针脚。
    private static void applyValues(Task task, CardLayoutView layout, Map<Pin, PinBase> values) {
        if (layout == null) new PinValuesCommand(task, values).redo();
        else if (layout.getTask() == task) layout.applyPinValues(values);
    }

    @Override
    protected void initCustom() {

    }
}
