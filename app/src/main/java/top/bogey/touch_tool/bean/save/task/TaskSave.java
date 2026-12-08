package top.bogey.touch_tool.bean.save.task;

import android.os.Handler;
import android.os.Looper;

import com.tencent.mmkv.MMKV;

import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.callback.ResultCallback;

public class TaskSave {
    private final MMKV mmkv;
    private final String key;

    private volatile Task task;
    private volatile long time = System.currentTimeMillis();
    // 上次落盘的 JSON：保存时先比对，相同则跳过写盘（对齐 APK wm1.e 的差分保存）
    private volatile String savedJson;
    // 蓝图会话存活期间 pin 住，禁止回收（避免编辑中回收后 parse 出新实例互相覆盖）
    private volatile boolean pinned = false;

    public TaskSave(MMKV mmkv, String key) {
        this.mmkv = mmkv;
        this.key = key;
    }

    public TaskSave(MMKV mmkv, Task task) {
        this.mmkv = mmkv;
        this.key = task.getId();
        setTask(task);
    }

    public Task getTask() {
        if (task == null) {
            try {
                String json = mmkv.decodeString(key);
                savedJson = json;
                task = GsonUtil.getAsObject(json, Task.class, null);
            } catch (Exception e) {
                AppLog.e(e);
            }
        }
        time = System.currentTimeMillis();
        return task;
    }

    // 后台解析：MMKV.decodeString + Gson 放线程池，回调切主线程
    public void getTaskAsync(ResultCallback<Task> callback) {
        Task cached = task;
        if (cached != null) {
            time = System.currentTimeMillis();
            callback.onResult(cached);
            return;
        }
        ThreadUtil.execute(() -> {
            Task result = getTask();
            new Handler(Looper.getMainLooper()).post(() -> callback.onResult(result));
        });
    }

    public void pin() {
        pinned = true;
    }

    public void unpin() {
        pinned = false;
    }

    public boolean isPinned() {
        return pinned;
    }

    public boolean isLoaded() {
        return task != null;
    }

    public long getLastAccessTime() {
        return time;
    }

    public Task getOriginTask() {
        try {
            return GsonUtil.getAsObject(mmkv.decodeString(key), Task.class, null);
        } catch (Exception e) {
            AppLog.e(e);
        }
        return null;
    }

    /**
     * 写入任务：先序列化并与上次落盘 JSON 比对，相同则跳过写盘。
     * 对齐 APK wm1.e —— 返回 true 表示内容确有变化，调用方据此决定是否通知与重建触发器。
     */
    public boolean setTask(Task task) {
        if (task == null) return false;
        this.task = task;
        String json = GsonUtil.toJson(task);
        String saved = savedJson;
        if (saved == null) {
            saved = mmkv.decodeString(key);
            savedJson = saved;
        }
        if (json.equals(saved)) return false;
        mmkv.encode(key, json);
        savedJson = json;
        return true;
    }

    // 大于10分钟没使用回收内存；pin 住的任务不回收
    public void recycle() {
        if (pinned) return;
        long current = System.currentTimeMillis();
        if (current - time > 10 * 60 * 1000) {
            task = null;
        }
    }

    // 有界 LRU 淘汰时强制回收（调用方已过滤 pin 态）
    public void recycleForce() {
        task = null;
    }

    public void remove() {
        task = null;
        savedJson = null;
        mmkv.remove(key);
    }
}
