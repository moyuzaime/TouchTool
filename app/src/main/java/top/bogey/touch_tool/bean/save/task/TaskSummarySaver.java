package top.bogey.touch_tool.bean.save.task;

import com.tencent.mmkv.MMKV;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.ThreadUtil;

/**
 * 任务摘要存储：单独一个 MMKV（TASK_SUMMARY_DB），随保存路径写入；老数据在后台补摘要。
 * 读不到摘要时返回 null，调用方退回「解析整任务」，不会因为摘要缺失而丢功能。
 */
public class TaskSummarySaver {
    private static TaskSummarySaver instance;

    public static TaskSummarySaver getInstance() {
        synchronized (TaskSummarySaver.class) {
            if (instance == null) instance = new TaskSummarySaver();
        }
        return instance;
    }

    private final MMKV mmkv = MMKV.mmkvWithID("TASK_SUMMARY_DB", MMKV.SINGLE_PROCESS_MODE);
    private final Map<String, TaskSummary> cache = new ConcurrentHashMap<>();
    private final AtomicBoolean migrating = new AtomicBoolean(false);

    // 摘要结构版本：字段解释变化时加一，旧摘要整体清空后由迁移重新生成
    private static final String VERSION_KEY = "__schema";
    private static final int VERSION = 2;

    private TaskSummarySaver() {
        try {
            if (mmkv.decodeInt(VERSION_KEY, 0) != VERSION) {
                mmkv.clearAll();
                mmkv.encode(VERSION_KEY, VERSION);
            }
        } catch (Exception e) {
            AppLog.e(e);
        }
    }

    // 内存优先；未命中读 MMKV。返回 null 表示该任务还没有摘要（老数据/刚导入）
    public TaskSummary get(String taskId) {
        if (taskId == null) return null;
        TaskSummary summary = cache.get(taskId);
        if (summary != null) return summary;
        try {
            String json = mmkv.decodeString(taskId);
            if (json == null) return null;
            summary = GsonUtil.getAsObject(json, TaskSummary.class, null);
            if (summary != null) cache.put(taskId, summary);
            return summary;
        } catch (Exception e) {
            AppLog.e(e);
            return null;
        }
    }

    // 保存路径调用：内存任务对象已在后台线程串行化完，这里再生成摘要
    public void save(TaskSave save, Task task) {
        if (task == null) return;
        try {
            TaskSummary summary = TaskSummary.from(task);
            put(summary);
        } catch (Exception e) {
            AppLog.e(e);
        }
    }

    private void put(TaskSummary summary) {
        if (summary == null || summary.getId() == null) return;
        cache.put(summary.getId(), summary);
        mmkv.encode(summary.getId(), GsonUtil.toJson(summary));
    }

    public void remove(String taskId) {
        if (taskId == null) return;
        cache.remove(taskId);
        mmkv.remove(taskId);
    }

    /**
     * 老数据补摘要：后台逐条读存档 JSON 解析（只解析 JSON 树，不构造 Task/Action），
     * 补完再刷一次任务列表。缺摘要的任务在补完前仍走完整解析，不影响功能。
     */
    public void migrateAsync(List<String> taskIds, Runnable onDone) {
        if (taskIds == null || taskIds.isEmpty()) return;
        if (!migrating.compareAndSet(false, true)) return;
        ThreadUtil.execute(() -> {
            List<String> migrated = new ArrayList<>();
            try {
                for (String taskId : taskIds) {
                    if (get(taskId) != null) continue;
                    String json = TaskSaver.getInstance().readTaskJson(taskId);
                    if (json == null) continue;
                    TaskSummary summary = TaskSummary.fromJson(json);
                    if (summary == null) continue;
                    put(summary);
                    migrated.add(taskId);
                }
            } finally {
                migrating.set(false);
            }
            if (migrated.isEmpty()) return;
            AppLog.d("TaskSummary", "migrate " + migrated.size() + " tasks");
            if (onDone != null) AppUtilRunOnUi(onDone);
        });
    }

    private static void AppUtilRunOnUi(Runnable runnable) {
        top.bogey.touch_tool.utils.AppUtil.runOnUiThread(runnable);
    }
}
