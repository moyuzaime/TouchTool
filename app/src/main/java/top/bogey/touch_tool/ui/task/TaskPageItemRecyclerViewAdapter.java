package top.bogey.touch_tool.ui.task;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.save.TagSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaveListener;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.save.task.TaskSummary;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.ViewTaskPageItemActionBinding;
import top.bogey.touch_tool.databinding.ViewTaskPageItemBinding;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.custom.dialog.EditTaskDialog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.ShortcutUtil;
import top.bogey.touch_tool.utils.ui.IDragAbleRecycleViewAdapter;

/**
 * 任务列表某一页的条目适配器。
 *
 * <p>切分组时先按展示顺序把所有位置一次性占好（标题/描述/日期/开始动作取 {@link TaskSummary}，
 * 不需要解析任务），解析完一条就在原位置回填内容，条目顺序从头到尾不变：
 * 后解析的大任务不会再挤到前面把整列顶下去，首屏也不会有一堆插入动画叠在一起。
 */
public class TaskPageItemRecyclerViewAdapter extends RecyclerView.Adapter<TaskPageItemRecyclerViewAdapter.ViewHolder> implements TaskSaveListener, IDragAbleRecycleViewAdapter {
    // 一个列表位：task 为空表示还在解析，用 summary 先占住位置
    private static final class Slot {
        final String id;
        final TaskSummary summary;
        Task task;

        Slot(String id, TaskSummary summary, Task task) {
            this.id = id;
            this.summary = summary;
            this.task = task;
        }
    }

    private final TaskView taskView;
    private ItemTouchHelper helper;

    private String tag;
    private final List<Slot> slots = new ArrayList<>();
    // id -> 槽位下标：回填/更新/删除都是 O(1)，不再每次线性查找
    private final Map<String, Integer> slotIndex = new HashMap<>();
    // id -> 展示顺序：只用来给「加载期间新建的任务」定位插入点
    private final Map<String, Integer> orderIndex = new HashMap<>();
    // 本页是否还在解析任务：加载中不显示「该分类没有任务」，改显示进度
    private boolean loading = false;
    private Runnable stateListener;

    public TaskPageItemRecyclerViewAdapter(TaskView taskView) {
        this.taskView = taskView;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ViewTaskPageItemBinding binding = ViewTaskPageItemBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
        return new ViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Slot slot = slots.get(position);
        holder.refresh(slot);
        // 本页还在解析时，所有任务都已经在排队了，再预取只会把线程池挤满（提交被拒后回填就永远到不了）；
        // 解析完之后热缓存里已有这些任务，预取也只是命中缓存，留着给滚动时被淘汰的任务用
        if (loading) return;
        for (int i = 1; i <= 3 && position + i < slots.size(); i++) {
            Slot next = slots.get(position + i);
            if (next.task == null) continue;
            TaskSaver.getInstance().prefetch(next.id);
        }
    }

    @Override
    public int getItemCount() {
        return slots.size();
    }

    @Override
    public void onCreate(Task task) {
        AppUtil.runOnUiThread(() -> insert(task));
    }

    @Override
    public void onUpdate(Task task) {
        AppUtil.runOnUiThread(() -> {
            Integer index = slotIndex.get(task.getId());
            if (index == null || index < 0 || index >= slots.size()) {
                insert(task);
                return;
            }
            if (TaskSaver.matchTag(tag, task.getTags())) {
                slots.get(index).task = task;
                notifyItemChanged(index);
            } else {
                removeAt(index);
            }
        });
    }

    @Override
    public void onRemove(Task task) {
        AppUtil.runOnUiThread(() -> {
            Integer index = slotIndex.get(task.getId());
            if (index != null) removeAt(index);
        });
    }

    /**
     * 开一页：按展示顺序一次性占好全部位置，之后只回填内容，列表不再增删移动。
     *
     * @param ids       展示顺序（与列表最终顺序一致）
     * @param summaries 与 ids 一一对应的摘要，用于占位渲染，可能为 null（很老的任务还没摘要）
     */
    public void beginLoad(@NonNull String tag, @NonNull List<String> ids, @NonNull List<TaskSummary> summaries) {
        this.tag = tag;
        this.loading = true;
        slots.clear();
        slotIndex.clear();
        orderIndex.clear();
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            if (id == null || slotIndex.containsKey(id)) continue;
            slotIndex.put(id, slots.size());
            orderIndex.put(id, i);
            slots.add(new Slot(id, i < summaries.size() ? summaries.get(i) : null, null));
        }
        notifyDataSetChanged();
        notifyLoadState();
    }

    /**
     * 解析完成：按 id 原位回填，条目位置与顺序保持不变。
     * 不在占位里的任务（加载期间新建/导入）才走插入。
     */
    public void fill(@NonNull String tag, @NonNull Task task) {
        if (!Objects.equals(this.tag, tag)) return;
        Integer index = slotIndex.get(task.getId());
        if (index == null || index < 0 || index >= slots.size()) {
            insert(task);
            return;
        }
        slots.get(index).task = task;
        notifyItemChanged(index);
    }

    /**
     * 把任务插到它该在的位置：orderIndex 里有就二分找落点（O(log n)），没有就追加到末尾。
     * 旧实现每插一条都要在循环里用 order.indexOf 扫一遍，单次 O(n²)、整体 O(n³)，
     * 且跑在主线程上，任务多时会把列表页卡住。
     */
    private void insert(@NonNull Task task) {
        if (tag == null || task == null || !TaskSaver.matchTag(tag, task.getTags())) return;
        Integer existing = slotIndex.get(task.getId());
        if (existing != null && existing >= 0 && existing < slots.size()) {
            slots.get(existing).task = task;
            notifyItemChanged(existing);
            return;
        }
        int index = slots.size();
        Integer myOrder = orderIndex.get(task.getId());
        if (myOrder != null) {
            int low = 0, high = slots.size();
            while (low < high) {
                int mid = (low + high) >>> 1;
                Integer midOrder = orderIndex.get(slots.get(mid).id);
                if (midOrder != null && midOrder < myOrder) low = mid + 1;
                else high = mid;
            }
            index = low;
        }
        slots.add(index, new Slot(task.getId(), null, task));
        reindex(index);
        notifyItemInserted(index);
    }

    /**
     * 解析结束：正常情况下所有占位都已回填，解析失败的（任务被删/读不出来）摘掉，
     * 避免留下永远转圈的骨架卡；空分类提示由 ViewHolder 统一处理。
     */
    public void endLoad() {
        if (!loading) return;
        loading = false;
        boolean dropped = false;
        for (int i = slots.size() - 1; i >= 0; i--) {
            if (slots.get(i).task == null) {
                slots.remove(i);
                dropped = true;
            }
        }
        if (dropped) {
            rebuildIndex();
            notifyDataSetChanged();
        }
        notifyLoadState();
    }

    public boolean isLoading() {
        return loading;
    }

    // 页面刚建、数据还没来：先进入加载中，避免列表空白；随后由 beginLoad 正式接管
    public void setLoading(boolean loading) {
        this.loading = loading;
    }

    // 加载状态变化回调（空状态/进度显隐由 ViewHolder 统一处理）
    public void setStateListener(Runnable stateListener) {
        this.stateListener = stateListener;
    }

    private void notifyLoadState() {
        if (stateListener != null) stateListener.run();
    }

    public void setHelper(ItemTouchHelper helper) {
        this.helper = helper;
    }

    @Override
    public void swap(int from, int to) {
        if (from < 0 || to < 0 || from >= slots.size() || to >= slots.size() || from == to) return;
        slots.add(to, slots.remove(from));
        rebuildIndex();
        List<String> order = new ArrayList<>();
        for (Slot slot : slots) {
            order.add(slot.id);
        }
        TagSaver.getInstance().setTaskOrder(tag, order);
        notifyItemMoved(from, to);
    }

    @Override
    public boolean isLongPressDragEnabled() {
        return false;
    }

    // 删除一个槽位后，后面的下标整体前移，重建映射
    private void removeAt(int index) {
        slotIndex.remove(slots.get(index).id);
        slots.remove(index);
        reindex(index);
        notifyItemRemoved(index);
    }

    private void reindex(int from) {
        for (int i = Math.max(0, from); i < slots.size(); i++) {
            slotIndex.put(slots.get(i).id, i);
        }
    }

    private void rebuildIndex() {
        slotIndex.clear();
        for (int i = 0; i < slots.size(); i++) {
            slotIndex.put(slots.get(i).id, i);
        }
    }

    // 与 TagManager.getTagString 一致的逗号拼接（占位阶段还没有 Task 对象可用）
    private static String tagText(List<String> tags) {
        if (tags == null || tags.isEmpty()) return "";
        StringBuilder builder = new StringBuilder();
        for (String tag : tags) {
            if (builder.length() > 0) builder.append(',');
            builder.append(tag);
        }
        return builder.toString();
    }

    public class ViewHolder extends RecyclerView.ViewHolder {
        private final ViewTaskPageItemBinding binding;
        private final Context context;

        public ViewHolder(@NonNull ViewTaskPageItemBinding binding) {
            super(binding.getRoot());

            this.binding = binding;
            context = binding.getRoot().getContext();

            binding.getRoot().setOnClickListener(v -> {
                Slot slot = slotAt(getBindingAdapterPosition());
                // 还在解析的占位卡先不响应，避免拿到空任务
                if (slot == null || slot.task == null) return;
                Task task = slot.task;

                if (taskView.selecting) {
                    if (!taskView.selected.remove(task.getId())) {
                        taskView.selected.add(task.getId());
                    }
                    notifyItemChanged(getBindingAdapterPosition());
                } else {
                    if (AppUtil.isRelease(context)) {
                        MainAccessibilityService service = MainApplication.getInstance().getService();
                        if (service == null || !service.isEnabled()) {
                            Toast.makeText(context, R.string.app_setting_enable_desc, Toast.LENGTH_SHORT).show();
                            return;
                        }
                    }

                    // 进入蓝图不会触发 TaskView.onPause，先手动记住当前分组，
                    // 蓝图返回后视图重建时才恢复得回来
                    taskView.saveSelectedTag();
                    MainActivity.openBlueprint(task.getId());
                }
            });

            binding.getRoot().setOnLongClickListener(v -> {
                Slot slot = slotAt(getBindingAdapterPosition());
                if (slot == null || slot.task == null) return true;
                Task task = slot.task;

                if (!taskView.selecting) {
                    taskView.showBottomBar();
                    taskView.selected.add(task.getId());
                    binding.getRoot().setChecked(true);
                }
                helper.startDrag(this);
                return true;
            });

            binding.editButton.setOnClickListener(v -> {
                Slot slot = slotAt(getBindingAdapterPosition());
                if (slot == null || slot.task == null) return;
                Task task = slot.task;

                EditTaskDialog dialog = new EditTaskDialog(context, task);
                dialog.setTitle(context.getString(R.string.task_update));
                dialog.setCallback(result -> {
                    if (result) {
                        task.save();
                        // 桌面上已固定的快捷方式跟着改名
                        ShortcutUtil.updateLabel(context, task);
                    }
                });
                dialog.show();
            });

            binding.enableSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                Slot slot = slotAt(getBindingAdapterPosition());
                // 占位卡没有任务对象，开关在绑定占位时是禁用的，这里只做兜底
                if (slot == null || slot.task == null) return;
                Task task = slot.task;
                if (task.isEnable() == isChecked) return;
                task.setEnable(isChecked);
                task.save();
            });
        }

        private Slot slotAt(int position) {
            if (position < 0 || position >= slots.size()) return null;
            return slots.get(position);
        }

        public void refresh(@NonNull Slot slot) {
            if (slot.task == null) {
                bindPlaceholder(slot);
            } else {
                bindTask(slot.task);
            }
            binding.getRoot().setChecked(taskView.selected.contains(slot.id));
        }

        // 占位：先用摘要把卡片画出来（解析完成后原位换真实内容，卡片高度不会大跳）
        private void bindPlaceholder(@NonNull Slot slot) {
            TaskSummary summary = slot.summary;
            String title = summary == null || summary.getTitle() == null ? "" : summary.getTitle();
            binding.taskName.setText(title);

            String desc = summary == null ? null : summary.getDescription();
            binding.taskDesc.setVisibility(desc == null || desc.isEmpty() ? View.GONE : View.VISIBLE);
            binding.taskDesc.setText(desc);

            binding.actionsBox.removeAllViews();
            List<TaskSummary.StartInfo> starts = summary == null ? new ArrayList<>() : summary.getStarts();
            for (TaskSummary.StartInfo start : starts) {
                ViewTaskPageItemActionBinding actionBinding = ViewTaskPageItemActionBinding.inflate(LayoutInflater.from(context), binding.actionsBox, true);
                // 动作描述要解析任务后才拿得到，先占一行高度
                actionBinding.taskDesc.setText(R.string.task_loading);
                actionBinding.enableSwitch.setChecked(start.isEnable());
                actionBinding.enableSwitch.setEnabled(false);
            }

            binding.timeText.setText(AppUtil.formatDate(context, summary == null ? 0 : summary.getCreateTime(), true));

            String tagString = tagText(summary == null ? null : summary.getTags());
            binding.taskTag.setText(tagString);
            binding.taskTag.setVisibility(tagString.isEmpty() ? View.INVISIBLE : View.VISIBLE);

            boolean enable = summary != null && summary.isEnable();
            if (binding.enableSwitch.isChecked() != enable) binding.enableSwitch.setChecked(enable);
            binding.enableSwitch.setEnabled(false);
            binding.enableSwitchBox.setVisibility(starts.isEmpty() ? View.GONE : View.VISIBLE);
            binding.errorText.setVisibility(View.GONE);
        }

        // 解析完成后的真实卡片
        private void bindTask(@NonNull Task task) {
            binding.taskName.setText(task.getTitle());
            binding.taskDesc.setVisibility((task.getDescription() == null || task.getDescription().isEmpty()) ? View.GONE : View.VISIBLE);
            binding.taskDesc.setText(task.getDescription());

            binding.actionsBox.removeAllViews();
            List<Action> startActions = task.getActions(StartAction.class);
            for (Action action : startActions) {
                StartAction startAction = (StartAction) action;
                ViewTaskPageItemActionBinding actionBinding = ViewTaskPageItemActionBinding.inflate(LayoutInflater.from(context), binding.actionsBox, true);
                actionBinding.taskDesc.setText(startAction.getFullDescription());
                actionBinding.enableSwitch.setChecked(startAction.isEnable());
                actionBinding.enableSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    if (isChecked == startAction.isEnable()) return;
                    startAction.setEnable(isChecked);
                    task.save();
                });
            }

            binding.timeText.setText(AppUtil.formatDate(context, task.getCreateTime(), true));

            String tagString = task.getTagString();
            binding.taskTag.setText(tagString);
            binding.taskTag.setVisibility(tagString.isEmpty() ? View.INVISIBLE : View.VISIBLE);

            if (binding.enableSwitch.isChecked() != task.isEnable()) binding.enableSwitch.setChecked(task.isEnable());
            binding.enableSwitch.setEnabled(true);
            binding.enableSwitchBox.setVisibility(startActions.isEmpty() ? View.GONE : View.VISIBLE);

            ActionCheckResult result = new ActionCheckResult();
            task.check(result);
            if (result.hasError()) {
                binding.errorText.setText(result.getError().msg());
                binding.errorText.setVisibility(View.VISIBLE);
            } else {
                binding.errorText.setVisibility(View.GONE);
            }
        }
    }
}
