package top.bogey.touch_tool.ui.custom.float_view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathString;
import top.bogey.touch_tool.databinding.FloatNodeInfoBinding;
import top.bogey.touch_tool.databinding.FloatNodeInfoItemBinding;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.ResourceResolver;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.callback.ResultCallback;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

@SuppressLint("ViewConstructor")
public class NodeInfoFloatView extends FrameLayout implements FloatInterface {
    private ResultCallback<NodeInfo> callback;
    private final FloatNodeInfoBinding binding;
    private final NodeInfoFloatViewAdapter adapter;

    private NodeInfo nodeInfo;

    private int width = 0, height = 0;
    private boolean expanded = true;

    public static void showInfo(NodeInfo nodeInfo, ResultCallback<NodeInfo> callback) {
        KeepAliveFloatView keepView = (KeepAliveFloatView) FloatWindow.getView(KeepAliveFloatView.class.getName());
        if (keepView == null) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            NodeInfoFloatView nodeInfoView = (NodeInfoFloatView) FloatWindow.getView(NodeInfoFloatView.class.getName());
            if (nodeInfoView == null) {
                nodeInfoView = new NodeInfoFloatView(keepView.getThemeContext(), callback);
                nodeInfoView.show();
            }
            nodeInfoView.callback = callback;
            if (!nodeInfoView.expanded) nodeInfoView.binding.expandButton.performClick();
            nodeInfoView.innerShowToast(nodeInfo);
        });
    }

    private NodeInfoFloatView(@NonNull Context context, ResultCallback<NodeInfo> callback) {
        super(context);
        this.callback = callback;
        binding = FloatNodeInfoBinding.inflate(LayoutInflater.from(context), this, true);
        adapter = new NodeInfoFloatViewAdapter();
        binding.recyclerView.setAdapter(adapter);
        binding.recyclerView.setItemAnimator(null);
        binding.recyclerView.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        binding.allFields.setOnClickListener(v -> {
            adapter.all = !adapter.all;
            binding.allFields.setText(adapter.all ? "常用属性" : "全部属性");
            adapter.refreshRows();
            binding.recyclerView.scrollToPosition(0);
        });

        binding.parentButton.setOnClickListener(v -> {
            NodeInfo parent = nodeInfo.getParent();
            if (parent == null) return;
            innerShowToast(parent);
        });
        binding.childButton.setOnClickListener(v -> {
            if (nodeInfo.getChildCount() == 0) return;
            innerShowToast(nodeInfo.getChild(0));
        });
        binding.preButton.setOnClickListener(v -> {
            NodeInfo parent = nodeInfo.getParent();
            if (parent == null || nodeInfo.index <= 1) return;
            innerShowToast(parent.getChild(nodeInfo.index - 2));
        });
        binding.nextButton.setOnClickListener(v -> {
            NodeInfo parent = nodeInfo.getParent();
            if (parent == null || nodeInfo.index == parent.getChildCount()) return;
            innerShowToast(parent.getChild(nodeInfo.index));
        });

        binding.closeButton.setOnClickListener(v -> dismiss());

        binding.expandButton.setOnClickListener(v -> {
            expanded = !expanded;
            if (expanded) {
                binding.contentBox.setVisibility(VISIBLE);
                int margin = (int) DisplayUtil.dp2px(context, 8);
                DisplayUtil.setViewMargin(binding.expandButton, margin, 0, 0, 0);
                ViewGroup.LayoutParams params = binding.getRoot().getLayoutParams();
                params.width = width;
                params.height = height;
                binding.getRoot().setLayoutParams(params);
                binding.expandButton.setIconResource(R.drawable.icon_zoom_in_map);
                binding.expandButton.setContentDescription(getContext().getString(R.string.control_collapse_window));
            } else {
                binding.contentBox.setVisibility(GONE);
                DisplayUtil.setViewMargin(binding.expandButton, 0, 0, 0, 0);
                ViewGroup.LayoutParams params = binding.getRoot().getLayoutParams();
                width = params.width;
                height = params.height;
                params.width = binding.expandButton.getWidth();
                params.height = binding.expandButton.getHeight();
                binding.getRoot().setLayoutParams(params);
                // 收起时显示本功能的图标，方便在桌面上认出是哪个窗口
                binding.expandButton.setIconResource(R.drawable.icon_widgets);
                binding.expandButton.setContentDescription(getContext().getString(R.string.control_expand_window));

            }
            FloatWindow.updateLayoutParam(NodeInfoFloatView.class.getName());
        });
    }

    // 留出可操作的屏幕空间，横屏自动压低列表，标题与层级导航固定。
    @Override
    protected void onMeasure(int w, int h) {
        if (expanded) {
            Rect safe = DisplayUtil.getSafeArea(getContext());
            int maxWidth = Math.min(safe.width(), Math.round(DisplayUtil.dp2px(getContext(), 324)));
            int maxHeight = Math.min(safe.height(), Math.round(DisplayUtil.dp2px(getContext(), 486)));
            w = MeasureSpec.makeMeasureSpec(resolveSize(maxWidth, w), MeasureSpec.EXACTLY);
            h = MeasureSpec.makeMeasureSpec(resolveSize(maxHeight, h), MeasureSpec.EXACTLY);
        }
        super.onMeasure(w, h);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (changed) post(() -> {
            String tag = NodeInfoFloatView.class.getName();
            var helper = FloatWindow.getHelper(tag);
            if (helper == null || FloatWindow.getView(tag) != this ||
                    !(getRootView().getLayoutParams() instanceof WindowManager.LayoutParams params)) return;
            Rect bars = DisplayUtil.getSystemBarInsets(getContext());
            bars.top = Math.max(0, bars.top - DisplayUtil.getStatusBarHeight(getRootView(), params));
            helper.setBorder(bars);
        });
    }

    // 节点层级深度：从当前节点往上数父节点
    private int getNodeDepth(NodeInfo nodeInfo) {
        int depth = 0;
        NodeInfo parent = nodeInfo.getParent();
        while (parent != null) {
            depth++;
            parent = parent.getParent();
        }
        return depth;
    }
    private void innerShowToast(NodeInfo nodeInfo) {
        if (nodeInfo == null) return;
        this.nodeInfo = nodeInfo;
        String label = nodeInfo.text;
        if (label == null || label.isBlank()) label = nodeInfo.desc;
        binding.nodeTitle.setText(label == null || label.isBlank() ? "控件属性" : label);
        binding.nodeLocation.setText("第 " + (getNodeDepth(nodeInfo) + 1) + " 层  ·  中心 (" +
                nodeInfo.area.centerX() + ", " + nodeInfo.area.centerY() + ")");
        NodeInfo parent = nodeInfo.getParent();
        binding.parentButton.setVisibility(parent == null ? INVISIBLE : VISIBLE);
        binding.childButton.setVisibility(nodeInfo.getChildCount() == 0 ? INVISIBLE : VISIBLE);
        binding.preButton.setVisibility(parent == null || nodeInfo.index <= 1 ? INVISIBLE : VISIBLE);
        binding.nextButton.setVisibility(parent == null || nodeInfo.index == parent.getChildCount() ? INVISIBLE : VISIBLE);

        List<NodeInfoContent> contents = new ArrayList<>();
        String[] array = getResources().getStringArray(R.array.node_info_type);
        for (int i = 0; i < array.length; i++) {
            String content = switch (i) {
                case 0 -> nodeInfo.clazz;
                case 1 -> nodeInfo.id != null ? nodeInfo.id : "";
                case 2 -> nodeInfo.toString();
                case 3 -> nodeInfo.text != null ? nodeInfo.text : "";
                case 4 -> nodeInfo.desc != null ? nodeInfo.desc : "";
                case 5 -> String.valueOf(nodeInfo.index);
                case 6 -> String.valueOf(nodeInfo.clickable);
                case 7 -> String.valueOf(nodeInfo.visible);
                case 8 -> getContext().getString(R.string.area_left) + ": " + nodeInfo.area.left + ", "
                        + getContext().getString(R.string.area_top) + ": " + nodeInfo.area.top + ", "
                        + getContext().getString(R.string.area_right) + ": " + nodeInfo.area.right + ", "
                        + getContext().getString(R.string.area_bottom) + ": " + nodeInfo.area.bottom;
                case 9 -> nodeInfo.area.width() + " × " + nodeInfo.area.height();
                case 10 -> parent == null ? "" : parent.toString();
                case 11 -> String.valueOf(nodeInfo.getChildCount() != 0);
                case 12 -> nodeInfo.node != null ? String.valueOf(nodeInfo.node.getPackageName())
                        : nodeInfo.id != null && nodeInfo.id.contains(":") ? nodeInfo.id.substring(0, nodeInfo.id.indexOf(':')) : "";
                case 13 -> String.valueOf(nodeInfo.longClickable);
                case 14 -> nodeInfo.node == null ? "" : String.valueOf(nodeInfo.node.isScrollable());
                case 15 -> String.valueOf(nodeInfo.focusable);
                case 16 -> String.valueOf(nodeInfo.editable);
                case 17 -> String.valueOf(nodeInfo.selected);
                case 18 -> String.valueOf(nodeInfo.checked);
                case 19 -> String.valueOf(nodeInfo.focused);
                case 20 -> String.valueOf(nodeInfo.enabled);
                case 21 -> nodeInfo.node == null || nodeInfo.node.getHintText() == null ? "" : nodeInfo.node.getHintText().toString();
                case 22 -> String.valueOf(getNodeDepth(nodeInfo));
                case 23 -> {
                    if (nodeInfo.node == null) yield "";
                    java.util.List<android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction> actions = nodeInfo.node.getActionList();
                    yield String.valueOf(actions == null ? 0 : actions.size());
                }
                case 24 -> nodeInfo.node == null ? "" : String.valueOf(nodeInfo.node.getWindowId());
                case 25 -> nodeInfo.node == null ? "" : String.valueOf(nodeInfo.node.getInputType());
                case 26 -> {
                    String name = ResourceResolver.resolveName(getContext(), nodeInfo.id);
                    yield name == null ? "" : name;
                }
                case 27 -> {
                    // 来源布局扫描耗时：先回显缓存，未扫描过则放子线程计算后回填
                    String cached = ResourceResolver.getCachedLayout(nodeInfo.clazz, nodeInfo.id);
                    if (cached != null) yield cached;
                    if (nodeInfo.id == null || nodeInfo.id.isEmpty()) yield "";
                    int index = i;
                    NodeInfo target = nodeInfo;
                    ThreadUtil.execute(() -> {
                        String layout = ResourceResolver.findLayout(getContext(), target.clazz, target.id);
                        new Handler(Looper.getMainLooper()).post(() -> {
                            // 扫描期间已切到别的节点，丢弃本次回填
                            if (NodeInfoFloatView.this.nodeInfo != target) return;
                            String value = layout == null ? "" : layout;
                            adapter.updateContent(index, new NodeInfoContent(array[index], value, value));
                        });
                    });
                    yield "";
                }
                default -> "";
            };
            String copyValue = switch (i) {
                case 2 -> {
                    PinNodePathString pathString = new PinNodePathString();
                    pathString.setValue(nodeInfo);
                    yield pathString.getValue();
                }
                case 8 -> nodeInfo.area.toString();
                case 10 -> {
                    if (parent == null) yield "";
                    PinNodePathString pathString = new PinNodePathString();
                    pathString.setValue(parent);
                    yield pathString.getValue();
                }
                default -> content;
            };
            // 布尔状态以中文展示，复制保留原值。文本本身的 true/false 不做替换。
            if (i == 6 || i == 7 || i == 11 || (i >= 13 && i <= 20)) {
                if ("true".equals(content)) content = "是";
                else if ("false".equals(content)) content = "否";
            }
            contents.add(new NodeInfoContent(array[i], content, copyValue));
        }
        adapter.setContents(contents);
        binding.recyclerView.scrollToPosition(0);
        callback.onResult(nodeInfo);
    }

    @Override
    public void show() {
        FloatWindow.with(MainApplication.getInstance().getService())
                .setLayout(this)
                .setTag(NodeInfoFloatView.class.getName())
                .setLocation(EAnchor.CENTER, 0, 0)
                .setSpecial(true)
                .show();
    }

    @Override
    public void dismiss() {
        FloatWindow.dismiss(NodeInfoFloatView.class.getName());
    }

    private static class NodeInfoFloatViewAdapter extends RecyclerView.Adapter<NodeInfoFloatViewViewHolder> {
        private List<NodeInfoContent> contents = new ArrayList<>();
        private final List<NodeInfoContent> rows = new ArrayList<>();
        private boolean all;

        // 保留原始字段下标给异步布局扫描，展示顺序独立处理。
        @SuppressLint("NotifyDataSetChanged")
        private void refreshRows() {
            rows.clear();
            if (all) rows.addAll(contents);
            else for (int index : new int[]{3, 4, 1, 0, 6, 7, 8, 9, 2, 5}) {
                if (index < contents.size()) rows.add(contents.get(index));
            }
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public NodeInfoFloatViewViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new NodeInfoFloatViewViewHolder(FloatNodeInfoItemBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull NodeInfoFloatViewViewHolder holder, int position) {
            holder.refresh(rows.get(position));
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        public void setContents(List<NodeInfoContent> contents) {
            this.contents = contents;
            refreshRows();
        }

        // 后台算出结果后回填单行（如来源布局扫描）
        public void updateContent(int index, NodeInfoContent content) {
            if (index < 0 || index >= contents.size()) return;
            contents.set(index, content);
            if (all) {
                rows.set(index, content);
                notifyItemChanged(index);
            }
        }
    }

    private static class NodeInfoFloatViewViewHolder extends RecyclerView.ViewHolder {
        private final FloatNodeInfoItemBinding binding;
        private NodeInfoContent content;

        public NodeInfoFloatViewViewHolder(@NonNull FloatNodeInfoItemBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            binding.copyButton.setOnClickListener(v -> AppUtil.copyToClipboard(itemView.getContext(), content.copyValue));
        }

        public void refresh(NodeInfoContent content) {
            this.content = content;
            binding.title.setText(content.key);
            String value = content.value;
            boolean empty = value == null || value.isEmpty();
            binding.content.setText(empty ? "—" : value);
            binding.copyButton.setVisibility(empty ? INVISIBLE : VISIBLE);
        }
    }

    private record NodeInfoContent(String key, String value, String copyValue) {
    }
}
