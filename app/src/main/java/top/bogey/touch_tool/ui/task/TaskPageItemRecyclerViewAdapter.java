package top.bogey.touch_tool.ui.task;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.navigation.NavController;
import androidx.navigation.Navigation;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.base.Identity;
import top.bogey.touch_tool.bean.save.TagSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaveListener;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.ViewTaskPageItemActionBinding;
import top.bogey.touch_tool.databinding.ViewTaskPageItemBinding;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.ui.custom.dialog.EditTaskDialog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.ShortcutUtil;
import top.bogey.touch_tool.utils.ui.IDragAbleRecycleViewAdapter;

public class TaskPageItemRecyclerViewAdapter extends RecyclerView.Adapter<TaskPageItemRecyclerViewAdapter.ViewHolder> implements TaskSaveListener, IDragAbleRecycleViewAdapter {
    private final TaskView taskView;
    private ItemTouchHelper helper;

    private String tag;
    private List<Task> tasks = new ArrayList<>();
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
        holder.refresh(tasks.get(position));
        // 预取即将可见的任务，点进蓝图时缓存大概率命中
        for (int i = 1; i <= 3 && position + i < tasks.size(); i++) {
            TaskSaver.getInstance().prefetch(tasks.get(position + i).getId());
        }
    }

    @Override
    public int getItemCount() {
        return tasks.size();
    }

    @Override
    public void onCreate(Task task) {
        if (TaskSaver.matchTag(tag, task.getTags())) {
            tasks.add(task);
            AppUtil.runOnUiThread(() -> notifyItemInserted(tasks.size() - 1));
        }
    }

    @Override
    public void onUpdate(Task task) {
        int index = tasks.indexOf(task);
        if (index != -1) {
            if (TaskSaver.matchTag(tag, task.getTags())) {
                tasks.set(index, task);
                AppUtil.runOnUiThread(() -> notifyItemChanged(index));
            } else {
                onRemove(task);
            }
        } else {
            onCreate(task);
        }
    }

    @Override
    public void onRemove(Task task) {
        int index = tasks.indexOf(task);
        if (index != -1) {
            tasks.remove(index);
            AppUtil.runOnUiThread(() -> notifyItemRemoved(index));
        }
    }

    public void setTasks(@NonNull String tag, List<Task> tasks) {
        this.tag = tag;
        List<String> order = TagSaver.getInstance().getTaskOrder(tag);
        if (order != null) {
            List<Task> orderTasks = new ArrayList<>();
            for (String id : order) {
                for (Task task : tasks) {
                    if (id.equals(task.getId())) {
                        orderTasks.add(task);
                        tasks.remove(task);
                        break;
                    }
                }
            }
            tasks.addAll(0, orderTasks);
        } else {
            AppUtil.chineseSort(tasks, Identity::getTitle);
        }
        this.tasks = tasks;
        notifyDataSetChanged();
    }

    // 增量加载：先进入加载中（清空本页并显示进度），解析完一条补一条，最后结束加载状态
    public void beginLoad(@NonNull String tag) {
        this.tag = tag;
        this.tasks = new ArrayList<>();
        this.loading = true;
        notifyDataSetChanged();
        notifyLoadState();
    }

    // 本页解析结束：此时还空才是真的没有任务，空分类提示由这时显示
    public void endLoad() {
        if (!loading) return;
        loading = false;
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

    public void append(@NonNull String tag, Task task) {
        if (!Objects.equals(this.tag, tag) || task == null) return;
        int index = indexOfTask(task.getId());
        if (index >= 0) {
            tasks.set(index, task);
            notifyItemChanged(index);
            return;
        }
        tasks.add(task);
        notifyItemInserted(tasks.size() - 1);
    }

    /**
     * 解析完一条就插到它的最终位置：id 列表已经定好顺序，先解析完的小任务先出现，
     * 上千张卡的大任务后到时就插回它该在的位置（列表不用等它）。
     */
    public void insert(@NonNull String tag, Task task, List<String> order) {
        if (!Objects.equals(this.tag, tag) || task == null) return;
        int existing = indexOfTask(task.getId());
        if (existing >= 0) {
            tasks.set(existing, task);
            notifyItemChanged(existing);
            return;
        }
        int index = tasks.size();
        int myOrder = order == null ? -1 : order.indexOf(task.getId());
        if (myOrder >= 0) {
            index = 0;
            for (int i = 0; i < tasks.size(); i++) {
                int other = order.indexOf(tasks.get(i).getId());
                if (other >= 0 && other < myOrder) index = i + 1;
            }
        }
        tasks.add(index, task);
        notifyItemInserted(index);
    }

    private int indexOfTask(String taskId) {
        for (int i = 0; i < tasks.size(); i++) {
            Task task = tasks.get(i);
            if (task != null && taskId.equals(task.getId())) return i;
        }
        return -1;
    }

    public void setHelper(ItemTouchHelper helper) {
        this.helper = helper;
    }

    @Override
    public void swap(int from, int to) {
        tasks.add(to, tasks.remove(from));
        List<String> order = new ArrayList<>();
        for (Task task : tasks) {
            order.add(task.getId());
        }
        TagSaver.getInstance().setTaskOrder(tag, order);
        notifyItemMoved(from, to);
    }

    @Override
    public boolean isLongPressDragEnabled() {
        return false;
    }

    public class ViewHolder extends RecyclerView.ViewHolder {
        private final ViewTaskPageItemBinding binding;
        private final Context context;

        public ViewHolder(@NonNull ViewTaskPageItemBinding binding) {
            super(binding.getRoot());

            this.binding = binding;
            context = binding.getRoot().getContext();

            binding.getRoot().setOnClickListener(v -> {
                int position = getBindingAdapterPosition();
                Task task = tasks.get(position);

                if (taskView.selecting) {
                    if (!taskView.selected.remove(task.getId())) {
                        taskView.selected.add(task.getId());
                    }
                    notifyItemChanged(position);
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
                int position = getBindingAdapterPosition();
                Task task = tasks.get(position);

                if (!taskView.selecting) {
                    taskView.showBottomBar();
                    taskView.selected.add(task.getId());
                    binding.getRoot().setChecked(true);
                }
                helper.startDrag(this);
                return true;
            });

            binding.editButton.setOnClickListener(v -> {
                int position = getBindingAdapterPosition();
                Task task = tasks.get(position);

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
                int position = getBindingAdapterPosition();
                Task task = tasks.get(position);
                if (task.isEnable() == isChecked) return;
                task.setEnable(isChecked);
                task.save();
            });
        }

        public void refresh(Task task) {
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
            binding.enableSwitchBox.setVisibility(startActions.isEmpty() ? View.GONE : View.VISIBLE);

            ActionCheckResult result = new ActionCheckResult();
            task.check(result);
            if (result.hasError()) {
                binding.errorText.setText(result.getError().msg());
                binding.errorText.setVisibility(View.VISIBLE);
            } else {
                binding.errorText.setVisibility(View.GONE);
            }

            binding.getRoot().setChecked(taskView.selected.contains(task.getId()));
        }
    }
}
