package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.text.Editable;
import android.view.LayoutInflater;
import android.view.MotionEvent;

import androidx.annotation.NonNull;

import com.google.android.material.button.MaterialButton;

import java.util.function.BiConsumer;
import java.util.function.Supplier;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathString;
import top.bogey.touch_tool.databinding.FloatPickerNodePreviewBinding;
import top.bogey.touch_tool.ui.custom.float_view.NodeInfoFloatView;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.callback.StringResultCallback;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

@SuppressLint("ViewConstructor")
public class NodePickerPreview extends BasePicker<String> {
    private final PickerPanel panel = new PickerPanel(this);
    private final FloatPickerNodePreviewBinding binding;
    private final PinNodePathString nodePath;
    private boolean test;
    private PickerScreenTest screen;
    private boolean regex;
    private int revision;
    private boolean checking;
    private final Runnable editTest = this::checkDraft;
    private NodeMatches matches;
    private int selected;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());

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
            if (screen != null) binding.pathEdit.setText(nodePath.getValue());
            if (test) post(() -> binding.matchButton.performClick());
        }, regex ? null : nodePath.getValue()).show());
        binding.copyButton.setOnClickListener(v -> AppUtil.copyToClipboard(context, nodePath.getValue()));
    }

    @Override
    public void dismiss() {
        cancelEdit();
        if (screen != null) screen.close();
        super.dismiss();
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelEdit();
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
        preview.editable = true;
        var b = preview.binding;
        preview.screen = new PickerScreenTest(preview.panel, b.status, b.matchedImage);
        b.exactSwitch.setVisibility(regex ? GONE : VISIBLE);
        b.exactSwitch.setChecked(exact);
        b.pathBox.setHint(regex ? "正则路径 · 每行一层" : "控件身份 · 每行一层");
        b.pathEdit.setText(path);
        b.pathEdit.addTextChangedListener(new TextChangedListener() {
            @Override public void afterTextChanged(Editable value) {
                preview.nodePath.setValue(value.toString());
                b.pathText.setText(preview.nodePath.getSimpleValue(10, true));
                preview.changed();
            }
        });
        b.pathEdit.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && (v.canScrollVertically(-1) || v.canScrollVertically(1)))
                v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        b.exactSwitch.setOnCheckedChangeListener((button, checked) -> preview.changed());
        b.nodeInfo.setOnClickListener(v -> {
            if (preview.matches != null && !preview.matches.hits().isEmpty())
                NodeInfoFloatView.showInfo(preview.matches.hits().get(preview.selected), ignored -> {});
        });
        b.nextHit.setOnClickListener(v -> {
            b.matchedImage.setImageDrawable(null);
            preview.selected = (preview.selected + 1) % preview.matches.hits().size();
            preview.panel.live.markNodes(preview.matches, preview.selected);
            preview.summary();
        });
        preview.panel.enableCollapse(b.testBox, R.drawable.icon_widgets, preview::liveProbe);
        b.switchButton.setVisibility(VISIBLE);
        b.switchButton.setOnClickListener(v -> {
            preview.test = !preview.test;
            b.title.setText(preview.test ? (regex ? R.string.picker_regex_test : R.string.picker_node_test) : R.string.picker_node_title);
            b.contentBox.setVisibility(preview.test ? GONE : VISIBLE);
            b.testBox.setVisibility(preview.test ? VISIBLE : GONE);
            if (preview.test) b.matchButton.performClick();
            else {
                preview.cancelEdit();
                preview.screen.close();
                b.nodeDetails.setVisibility(GONE);
            }
        });
        b.matchButton.setOnClickListener(v -> preview.match(false));
        b.touchButton.setOnClickListener(v -> preview.match(true));
        b.saveButton.setOnClickListener(v -> {
            save.accept(preview.nodePath.getValue(), b.exactSwitch.isChecked());
            preview.dismiss();
        });
        return preview;
    }

    // 主线程固定草稿，再从后台读取控件，编辑实验不执行手势。
    private Supplier<NodeMatches> query() {
        String path = nodePath.getValue();
        boolean exact = binding.exactSwitch.isChecked();
        return () -> NodeMatches.find(path, regex, exact);
    }

    private void cancelEdit() {
        revision++;
        removeCallbacks(editTest);
    }

    private void changed() {
        cancelEdit();
        screen.clear();
        binding.nodeDetails.setVisibility(GONE);
        matches = null;
        if (test) postDelayed(editTest, 180);
    }

    // 输入时合并连续修改，过期结果不能盖住较新的输入。
    private void checkDraft() {
        if (!binding.testBox.isShown()) return;
        if (checking) {
            postDelayed(editTest, 80);
            return;
        }
        int id = revision;
        var request = query();
        checking = true;
        try {
            ThreadUtil.getExecutorService().execute(() -> {
                NodeMatches result;
                try {
                    result = request.get();
                } catch (RuntimeException e) {
                    result = NodeMatches.failure("读取控件失败");
                }
                NodeMatches done = result;
                main.post(() -> {
                    checking = false;
                    if (revision == id && binding.testBox.isShown()) present(done);
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            checking = false;
            present(NodeMatches.failure("识别繁忙，请重试"));
        }
    }

    private PickerLiveTest.Probe liveProbe() {
        cancelEdit();
        binding.matchedImage.setImageDrawable(null);
        return PickerLiveTest.Probe.node(query());
    }

    // 选中项跨刷新保留，修改匹配条件后重新选择。
    private NodeInfo current() {
        return matches == null || matches.hits().isEmpty() ? null : matches.hits().get(selected);
    }

    // 同一轮匹配同时驱动红框、计数与属性。收起时通过颜色和图标区分三种状态。
    void present(NodeMatches result) {
        selected = Math.max(0, result.indexOf(current()));
        matches = result;
        panel.live.markNodes(result, selected);
        boolean hit = !result.hits().isEmpty();
        int bg = result.error() ? com.google.android.material.R.attr.colorErrorContainer
                : hit ? com.google.android.material.R.attr.colorTertiary : com.google.android.material.R.attr.colorSurfaceVariant;
        int fg = result.error() ? com.google.android.material.R.attr.colorOnErrorContainer
                : hit ? com.google.android.material.R.attr.colorOnTertiary : com.google.android.material.R.attr.colorOnSurfaceVariant;
        MaterialButton button = findViewById(R.id.restorePickerButton);
        String status = result.message() + (result.hits().size() > 1 ? " · 红框为当前项，蓝框为其他项" : "");
        if (!status.contentEquals(binding.status.getText())) {
            binding.status.setText(status);
            button.setBackgroundTintList(ColorStateList.valueOf(DisplayUtil.getAttrColor(getContext(), bg)));
            button.setIconTint(ColorStateList.valueOf(DisplayUtil.getAttrColor(getContext(), fg)));
            button.setIconResource(result.error() ? R.drawable.icon_info : hit ? R.drawable.icon_check_circle : R.drawable.icon_search);
            button.setContentDescription("展开控件测试 · " + result.message());
        }
        binding.nodeDetails.setVisibility(hit ? VISIBLE : GONE);
        if (hit) summary();
    }

    private void summary() {
        NodeInfo n = matches.hits().get(selected);
        int count = matches.hits().size();
        binding.nextHit.setVisibility(count > 1 ? VISIBLE : GONE);
        String label = count > 1 ? "属性 " + (selected + 1) + "/" + count : "查看属性";
        if (!label.contentEquals(binding.nodeInfo.getText())) binding.nodeInfo.setText(label);
        String text = "文本  " + value(n.text) + "\n描述  " + value(n.desc) + "\n" + value(n.clazz)
                + "\nID  " + value(n.id) + "\n" + "中心 (" + n.area.centerX() + ", " + n.area.centerY() + ")" + (n.clickable ? "  可点击" : "  不可点击");
        if (!text.contentEquals(binding.nodeSummary.getText())) binding.nodeSummary.setText(text);
    }

    private static String value(String s) {
        return s == null || s.isEmpty() ? "—" : s;
    }

    // 试点始终重新读取控件树，只操作当前项。
    private void match(boolean touch) {
        cancelEdit();
        binding.nodeDetails.setVisibility(GONE);
        screen.runNodes(touch, current(), query(), result -> {
            CharSequence feedback = binding.status.getText();
            present(result);
            if (touch && !result.hits().isEmpty()) binding.status.append(" · " + feedback);
        });
    }
}
