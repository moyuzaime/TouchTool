package top.bogey.touch_tool.bean.save.task;

import static org.junit.Assert.*;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.tencent.mmkv.MMKV;

import org.junit.Test;
import org.junit.runner.RunWith;

import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.task.Task;

@RunWith(AndroidJUnit4.class)
public class TaskSaveDeviceTest {
    // 首次写入普通卡片无需注册触发器，添加、删除开始动作都必须触发刷新。
    @Test
    public void originTracksSavedVersionAndTriggerChanges() {
        Task task = new Task();
        TaskSave save = new TaskSave(MMKV.mmkvWithID("blueprint-frame-test"), task.getId());
        try {
            task.setTitle("初始");
            task.addAction(new DelayAction());
            assertTrue(save.setTask(task));
            assertFalse(save.isTriggerChanged());
            Task original = save.getOriginTask();
            assertNotSame(task, original);
            task.setTitle("编辑中");
            assertSame(original, save.getOriginTask());
            assertEquals("初始", original.getTitle());
            assertTrue(save.setTask(task));
            assertFalse(save.isTriggerChanged());
            assertEquals("编辑中", save.getOriginTask().getTitle());
            ManualStartAction start = new ManualStartAction();
            task.addAction(start);
            assertTrue(save.setTask(task));
            assertTrue(save.isTriggerChanged());
            assertNotNull(save.getOriginTask().getAction(start.getId()));
            task.removeAction(start.getId());
            assertTrue(save.setTask(task));
            assertTrue(save.isTriggerChanged());
            assertNull(save.getOriginTask().getAction(start.getId()));
        } finally {
            save.remove();
        }
        assertNull(save.getOriginTask());
    }
}
