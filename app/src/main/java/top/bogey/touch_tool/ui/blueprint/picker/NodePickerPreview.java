package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;

import androidx.annotation.NonNull;

import java.util.function.BiConsumer;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathTextString;
import top.bogey.touch_tool.databinding.FloatPickerNodePreviewBinding;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.callback.StringResultCallback;

@SuppressLint("ViewConstructor")
public class NodePickerPreview extends BasePicker<String> {
    private final PickerPanel panel = new PickerPanel(this);
    private final FloatPickerNodePreviewBinding binding;
    private final PinNodePathString nodePath;
    private boolean test;
    private PickerScreenTest screen;
    private boolean regex;

    public NodePickerPreview(@NonNull Context context, StringResultCallback callback, String path) {
        super(context, callback);
        binding = FloatPickerNodePreviewBinding.inflate(LayoutInflater.from(context), panel, true);
        nodePath = new PinNodePathString(path);
        binding.pathText.setText(nodePath.getSimpleValue(10, true));
        binding.backButton.setOnClickListener(v -> dismiss());
        binding.saveButton.setOnClickListener(v -> {
            if (callback != null) callback.onResult(nodePath.getValue());
            dismiss();
        });
        binding.pickerButton.setOnClickListener(v -> new NodePicker(context, result -> {
            if (result == null) return;
            if (regex) nodePath.setValue(regexPath(result));
            else nodePath.setValue(result);
            binding.pathText.setText(nodePath.getSimpleValue(10, true));
            if (test) post(() -> binding.matchButton.performClick());
        }, regex ? null : nodePath.getValue()).show());
        binding.copyButton.setOnClickListener(v -> AppUtil.copyToClipboard(context, nodePath.getValue()));
    }

    @Override
    public void dismiss() {
        if (screen != null) screen.close();
        super.dismiss();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (screen != null) screen.close();
        super.onDetachedFromWindow();
    }

    // 正则匹配读取 getPath，不含祖先继承的 ID。只转义新选的路径。
    static String regexPath(NodeInfo node) {
        StringBuilder path = new StringBuilder();
        for (int i = 0; node != null && i < Byte.MAX_VALUE; i++, node = node.getParent()) {
            path.insert(0, node.getPath() + "\n");
        }
        return AppUtil.formatRegex(path.toString().trim());
    }

    // 普通路径读取精确身份，正则路径使用与运行时相同的逐层匹配。
    public static NodePickerPreview forTarget(Context context, String path, boolean regex, boolean exact,
                                              BiConsumer<String, Boolean> save) {
        NodePickerPreview preview = new NodePickerPreview(context, null, path);
        preview.regex = regex;
        var b = preview.binding;
        preview.screen = new PickerScreenTest(preview.panel, b.status, b.matchedImage);
        b.exactSwitch.setVisibility(regex ? GONE : VISIBLE);
        b.exactSwitch.setChecked(exact);
        b.exactSwitch.setOnCheckedChangeListener((button, checked) -> preview.screen.clear());
        preview.panel.enableCollapse(b.testBox, R.drawable.icon_widgets, preview::liveProbe);
        b.switchButton.setVisibility(VISIBLE);
        b.switchButton.setOnClickListener(v -> {
            preview.test = !preview.test;
            b.title.setText(preview.test ? (regex ? R.string.picker_regex_test : R.string.picker_node_test) : R.string.picker_node_title);
            b.contentBox.setVisibility(preview.test ? GONE : VISIBLE);
            b.testBox.setVisibility(preview.test ? VISIBLE : GONE);
            if (preview.test) b.matchButton.performClick();
            else preview.screen.close();
        });
        b.matchButton.setOnClickListener(v -> preview.match(false));
        b.touchButton.setOnClickListener(v -> preview.match(true));
        b.saveButton.setOnClickListener(v -> {
            save.accept(preview.nodePath.getValue(), b.exactSwitch.isChecked());
            preview.dismiss();
        });
        return preview;
    }

    // 普通路径和正则均沿用手动测试的匹配顺序，每轮读取新的窗口树。
    private NodeInfo find(String path, boolean exact) {
        if (regex) {
            var nodes = new PinNodePathTextString(path).findNodes(NodeInfo.getWindows());
            return nodes == null || nodes.isEmpty() ? null : nodes.get(0);
        }
        return new PinNodePathString(path).findNode(NodeInfo.getWindows(), exact);
    }

    private PickerLiveTest.Probe liveProbe() {
        String path = nodePath.getValue();
        if (path == null || path.isEmpty()) return null;
        boolean exact = binding.exactSwitch.isChecked();
        return PickerLiveTest.Probe.node(() -> {
            NodeInfo node = find(path, exact);
            return node == null || !node.visible ? null : node.area;
        });
    }

    // 正则可能命中多个节点，预览和试点均使用首项。
    private void match(boolean touch) {
        String path = nodePath.getValue();
        boolean exact = binding.exactSwitch.isChecked();
        screen.run(touch, bitmap -> {
            NodeInfo node = find(path, exact);
            return node == null ? null : screen.mark(bitmap, node.area, node);
        });
    }
}
