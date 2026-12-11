package top.bogey.touch_tool.ui.task;

import android.os.SystemClock;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.save.task.TaskSummary;
import top.bogey.touch_tool.bean.save.task.TaskSummarySaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.ViewTaskPageBinding;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.ui.DragViewHolderHelper;

public class TaskPageViewAdapter extends RecyclerView.Adapter<TaskPageViewAdapter.ViewHolder> {
    // 同时解析的任务数：太小首屏慢，太大挤占公共线程池（其它后台任务会被拖住）
    private static final int PARSE_WINDOW = 4;

    private final TaskView taskView;
    final List<String> tags = new ArrayList<>();
    private boolean search = false;
    private final Set<TaskPageItemRecyclerViewAdapter> adapters = new HashSet<>();
    // 列表加载完成回调：主界面据此把「设置」页预热挪到列表就绪之后
    private Runnable loadFinishedListener;

    public TaskPageViewAdapter(TaskView taskView) {
        this.taskView = taskView;
    }

    public void setOnLoadFinishedListener(Runnable listener) {
        this.loadFinishedListener = listener;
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
        private boolean searching;
        // 每次刷新加一：切分组后旧加载线程的回调据此丢弃，避免把过期任务补进新列表
        private int loadGeneration = 0;

        public ViewHolder(@NonNull ViewTaskPageBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            root = binding.getRoot();

            adapter = new TaskPageItemRecyclerViewAdapter(taskView);
            adapter.setStateListener(this::updateEmptyState);
            // 页面刚建、列表还没数据：先显示进度，别给用户一块空白
            adapter.setLoading(true);
            binding.tasksBox.setAdapter(adapter);
            // 列表位是先占好再回填的，位置不会变，插入/移动动画只会让卡片在首屏叠成一团
            binding.tasksBox.setItemAnimator(null);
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
            updateEmptyState();
        }

        public void refresh(String tag) {
            searching = search;
            final boolean searchMode = searching;
            final int generation = ++loadGeneration;
            final long startedAt = SystemClock.uptimeMillis();
            // 大任务反序列化可能很慢：先按展示顺序用摘要把整页位置占好，再并发解析、解析完一条原位回填。
            // 后解析出来的大任务不会再把前面的卡片挤下去，首屏也就不会整列重排
            ThreadUtil.execute(() -> {
                TaskSaver saver = TaskSaver.getInstance();
                List<String> ids = searchMode ? saver.searchTaskIds(tag) : saver.getTaskIds(tag);
                // 占位要标题/描述/日期/开始动作，全部读摘要，不解析任务
                TaskSummarySaver summarySaver = TaskSummarySaver.getInstance();
                List<TaskSummary> summaries = new ArrayList<>(ids.size());
                for (String id : ids) summaries.add(summarySaver.get(id));
                List<String> loadOrder = sortByActionCount(ids);
                root.post(() -> {
                    if (generation != loadGeneration) return;   // 已切到别的 tag，丢弃过期结果
                    // 先同步占好整页位置再开始解析：解析回调都排在这次 post 之后，回填不会找不到槽位
                    adapter.beginLoad(tag, ids, summaries);
                    // 隔一帧再开始解析：让占位骨架先渲染出来，否则所有回填会和首帧布局
                    // 挤在同一帧里，首屏先空白一段时间再一次性出现
                    root.postDelayed(() -> {
                        if (generation != loadGeneration) return;
                        loadTasks(tag, loadOrder, generation, startedAt);
                    }, 32);
                });
            });
        }

        // 按摘要里的动作数排序：动作少的先解析，上千张卡的大任务放到最后补
        private List<String> sortByActionCount(List<String> ids) {
            TaskSummarySaver summaries = TaskSummarySaver.getInstance();
            List<String> order = new ArrayList<>(ids);
            order.sort((left, right) -> Integer.compare(actionCount(summaries, left), actionCount(summaries, right)));
            return order;
        }

        private int actionCount(TaskSummarySaver summaries, String id) {
            TaskSummary summary = summaries.get(id);
            return summary == null ? 0 : summary.getActionCount();
        }

        // 并发解析：同时解析的任务不超过 PARSE_WINDOW 个，完成一条立刻补下一条，
        // 比原来一条一条串行解析快数倍；仍按动作数从少到多提交，小任务先回填出来
        private void loadTasks(String tag, List<String> order, int generation, long startedAt) {
            TaskSaver saver = TaskSaver.getInstance();
            final int total = order.size();
            if (total == 0) {
                root.post(() -> {
                    if (generation != loadGeneration) return;
                    adapter.endLoad();
                });
                return;
            }
            final AtomicInteger next = new AtomicInteger();
            final AtomicInteger finished = new AtomicInteger();
            final AtomicLong firstAt = new AtomicLong();
            final Runnable[] pump = new Runnable[1];
            pump[0] = () -> {
                int index = next.getAndIncrement();
                if (index >= total || generation != loadGeneration) return;
                String id = order.get(index);
                saver.loadAsync(id, task -> {
                    if (task != null && generation == loadGeneration) {
                        // loadAsync 命中内存缓存时回调在后台线程，统一回主线程改列表
                        root.post(() -> {
                            if (generation != loadGeneration) return;
                            // 原位回填：位置在 beginLoad 时已经占好，这里不改动任何条目的顺序
                            adapter.fill(tag, task);
                            firstAt.compareAndSet(0, SystemClock.uptimeMillis());
                        });
                    }
                    if (finished.incrementAndGet() >= total) {
                        root.post(() -> {
                            if (generation != loadGeneration) return;
                            adapter.endLoad();
                            if (loadFinishedListener != null) loadFinishedListener.run();
                            long first = firstAt.get();
                            AppLog.d("TaskList", tag + ": " + total + " 条, 首条 "
                                    + (first == 0 ? "无" : (first - startedAt) + "ms")
                                    + ", 全部 " + (SystemClock.uptimeMillis() - startedAt) + "ms");
                        });
                    } else {
                        // 命中内存缓存时回调就在当前线程：投到主线程补位，避免深递归撑爆栈
                        root.post(pump[0]);
                    }
                });
            };
            for (int i = 0; i < PARSE_WINDOW && i < total; i++) pump[0].run();
        }

        // 列表空时显示提示：解析中显示进度，只有解析完仍为空才显示「该分类没有任务」
        private void updateEmptyState() {
            boolean loading = adapter.isLoading();
            boolean empty = adapter.getItemCount() == 0;
            binding.loadingBox.setVisibility(loading && empty ? View.VISIBLE : View.GONE);
            binding.emptyBox.setVisibility(!loading && empty ? View.VISIBLE : View.GONE);
            binding.emptyText.setText(searching ? R.string.task_search_empty : R.string.task_empty);
        }
    }
}
