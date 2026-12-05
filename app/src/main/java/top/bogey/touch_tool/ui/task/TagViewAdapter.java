package top.bogey.touch_tool.ui.task;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.TagSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.ViewTagManageItemBinding;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.ui.IDragAbleRecycleViewAdapter;

public class TagViewAdapter extends RecyclerView.Adapter<TagViewAdapter.ViewHolder> implements IDragAbleRecycleViewAdapter {

    private final TaskView taskView;
    private final Set<String> selectedTags = new HashSet<>();
    private final List<String> tags = new ArrayList<>();

    public TagViewAdapter(TaskView taskView) {
        this.taskView = taskView;
        tags.addAll(TagSaver.getInstance().getTags());
        if (taskView.selecting) {
            for (String id : taskView.selected) {
                Task task = TaskSaver.getInstance().getTask(id);
                if (selectedTags.isEmpty()) {
                    if (task != null && task.getTags() != null) selectedTags.addAll(task.getTags());
                } else {
                    if (task != null && task.getTags() != null) selectedTags.retainAll(task.getTags());
                }
            }
        }
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(ViewTagManageItemBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.refresh(tags.get(position));
    }

    @Override
    public int getItemCount() {
        return tags.size();
    }

    public void addTag(String tag) {
        tags.add(tag);
        notifyItemInserted(tags.size() - 1);
    }

    @Override
    public void swap(int from, int to) {
        tags.add(to, tags.remove(from));
        notifyItemMoved(from, to);
        TagSaver.getInstance().setTags(tags);
        taskView.resetTags();
    }

    public class ViewHolder extends RecyclerView.ViewHolder {
        private final ViewTagManageItemBinding binding;
        private final Context context;

        public ViewHolder(@NonNull ViewTagManageItemBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            context = binding.getRoot().getContext();

            binding.tagChip.setCheckable(taskView.selecting);

            // 芯片本体：非选择模式跳到分类，选择模式给选中任务打标签/去标签
            binding.tagChip.setOnClickListener(v -> {
                int index = getBindingAdapterPosition();
                if (index < 0 || index >= tags.size()) return;
                String tag = tags.get(index);
                if (taskView.selecting) {
                    if (selectedTags.remove(tag)) {
                        for (String id : taskView.selected) {
                            Task task = TaskSaver.getInstance().getTask(id);
                            task.removeTag(tag);
                            task.save();
                        }
                    } else {
                        selectedTags.add(tag);
                        for (String id : taskView.selected) {
                            Task task = TaskSaver.getInstance().getTask(id);
                            task.addTag(tag);
                            task.save();
                        }
                    }
                    notifyItemChanged(index);
                } else {
                    taskView.gotoTargetTag(tag);
                }
            });

            // 两个独立入口：重命名、删除（删除沿用原有确认流程）
            binding.renameButton.setOnClickListener(v -> {
                int index = getBindingAdapterPosition();
                if (index < 0 || index >= tags.size()) return;
                renameTag(tags.get(index));
            });
            binding.deleteButton.setOnClickListener(v -> {
                int index = getBindingAdapterPosition();
                if (index < 0 || index >= tags.size()) return;
                deleteTag(tags.get(index));
            });
        }

        // 重命名：目标已存在时按合并处理；任务里的标签由 TagSaver 在后台统一改写
        private void renameTag(String oldTag) {
            AppUtil.showEditDialog(context, R.string.tag_rename, oldTag, result -> {
                if (result == null) return;
                String newTag = result.trim();
                if (newTag.isEmpty() || newTag.equals(oldTag)) return;
                if (newTag.equals(context.getString(R.string.tag_empty))) {
                    Toast.makeText(context, R.string.tag_reserved, Toast.LENGTH_SHORT).show();
                    return;
                }

                int index = tags.indexOf(oldTag);
                if (index < 0) return;
                boolean merged = tags.contains(newTag);
                TagSaver.getInstance().renameTag(oldTag, newTag);
                if (merged) {
                    if (tags.remove(oldTag)) notifyItemRemoved(index);
                    Toast.makeText(context, context.getString(R.string.tag_merged, newTag), Toast.LENGTH_SHORT).show();
                } else {
                    tags.set(index, newTag);
                    notifyItemChanged(index);
                }
                if (selectedTags.remove(oldTag)) selectedTags.add(newTag);
                taskView.resetTags();
            });
        }

        private void deleteTag(String tag) {
            AppUtil.showDialog(context, R.string.tag_remove, result -> {
                if (!result) return;
                int index = tags.indexOf(tag);
                TagSaver.getInstance().removeTag(tag);
                if (index >= 0 && tags.remove(tag)) notifyItemRemoved(index);
                taskView.resetTags();
            });
        }

        public void refresh(String tag) {
            binding.tagChip.setText(tag);
            if (taskView.selecting) {
                binding.tagChip.setChecked(selectedTags.contains(tag));
            } else {
                binding.tagChip.setChecked(false);
            }
        }
    }
}
