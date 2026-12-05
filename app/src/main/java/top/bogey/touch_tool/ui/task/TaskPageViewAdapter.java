package top.bogey.touch_tool.ui.task;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.ViewTaskPageBinding;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.ui.DragViewHolderHelper;

public class TaskPageViewAdapter extends RecyclerView.Adapter<TaskPageViewAdapter.ViewHolder> {

    private final TaskView taskView;
    final List<String> tags = new ArrayList<>();
    private boolean search = false;
    private final Set<TaskPageItemRecyclerViewAdapter> adapters = new HashSet<>();

    public TaskPageViewAdapter(TaskView taskView) {
        this.taskView = taskView;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ViewHolder viewHolder = new ViewHolder(ViewTaskPageBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        TaskSaver.getInstance().addListener(viewHolder.adapter);
        adapters.add(viewHolder.adapter);
        return viewHolder;
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        super.onDetachedFromRecyclerView(recyclerView);
        for (TaskPageItemRecyclerViewAdapter adapter : adapters) {
            if (adapter == null) continue;
            TaskSaver.getInstance().removeListener(adapter);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.refresh(tags.get(position));
    }

    @Override
    public int getItemCount() {
        return tags.size();
    }

    public void setTags(List<String> tags) {
        search = false;
        if (Objects.equals(tags, this.tags)) return;
        int oldSize = this.tags.size();
        int newSize = tags.size();
        this.tags.clear();
        this.tags.addAll(tags);
        notifyItemRangeChanged(0, Math.min(oldSize, newSize));
        if (oldSize < newSize) {
            notifyItemRangeInserted(oldSize, newSize - oldSize);
        } else if (oldSize > newSize) {
            notifyItemRangeRemoved(newSize, oldSize - newSize);
        }
    }

    public void search(String name) {
        search = true;
        int oldSize = this.tags.size();
        int newSize = 1;
        tags.clear();
        tags.add(name);
        notifyItemRangeChanged(0, Math.min(oldSize, newSize));
        if (oldSize < newSize) {
            notifyItemRangeInserted(oldSize, newSize - oldSize);
        } else if (oldSize > newSize) {
            notifyItemRangeRemoved(newSize, oldSize - newSize);
        }
    }

    public class ViewHolder extends RecyclerView.ViewHolder {
        private final TaskPageItemRecyclerViewAdapter adapter;
        private final ViewTaskPageBinding binding;
        private final View root;
        private String currentTag;
        private boolean searching;

        public ViewHolder(@NonNull ViewTaskPageBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            root = binding.getRoot();

            adapter = new TaskPageItemRecyclerViewAdapter(taskView);
            binding.tasksBox.setAdapter(adapter);
            DragViewHolderHelper helper = new DragViewHolderHelper(DragViewHolderHelper.HORIZONTAL | DragViewHolderHelper.VERTICAL, adapter);
            ItemTouchHelper touchHelper = new ItemTouchHelper(helper);
            touchHelper.attachToRecyclerView(binding.tasksBox);
            adapter.setHelper(touchHelper);

            // 空分类提示与顶栏「导入任务」走同一个入口
            binding.emptyImportButton.setOnClickListener(v -> taskView.importTask());
            adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
                @Override
                public void onChanged() {
                    updateEmptyState();
                }

                @Override
                public void onItemRangeInserted(int positionStart, int itemCount) {
                    updateEmptyState();
                }

                @Override
                public void onItemRangeRemoved(int positionStart, int itemCount) {
                    updateEmptyState();
                }
            });
        }

        public void refresh(String tag) {
            currentTag = tag;
            searching = search;
            final boolean searchMode = searching;
            // 大任务反序列化可能很慢：放后台线程解析，回到主线程再刷列表，避免卡住任务页首帧
            ThreadUtil.execute(() -> {
                List<Task> tasks = searchMode
                        ? TaskSaver.getInstance().searchTasks(tag)
                        : TaskSaver.getInstance().getTasks(tag);
                root.post(() -> {
                    if (!Objects.equals(currentTag, tag)) return;   // 已切到别的 tag，丢弃过期结果
                    adapter.setTasks(tag, tasks);
                });
            });
        }

        // 列表空时显示提示，搜索模式换用「没找到匹配的任务」
        private void updateEmptyState() {
            boolean empty = adapter.getItemCount() == 0;
            binding.emptyBox.setVisibility(empty ? View.VISIBLE : View.GONE);
            binding.emptyText.setText(searching ? R.string.task_search_empty : R.string.task_empty);
        }
    }
}
