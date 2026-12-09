package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

// dumpsys activity activities 顶部任务包名解析
public class TaskDumpParserTest {
    private static final String DUMP = "ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)\n"
            + "Display #0 (activities from top to bottom):\n"
            + "  * Task{5c61608 #51 type=standard A=10194:top.bogey.touch_tool.debug U=0 visible=true visibleRequested=true}\n"
            + "    topResumedActivity=ActivityRecord{59fafab u0 top.bogey.touch_tool.debug/top.bogey.touch_tool.ui.MainActivity t51}\n"
            + "  * Task{111 #50 type=standard A=10192:moe.shizuku.privileged.api U=0 visible=false}\n"
            + "  * Task{222 #49 type=standard A=10193:com.android.settings U=0 visible=true}\n"
            + "Display #2 (activities from top to bottom):\n"
            + "  * Task{333 #52 type=standard A=10193:com.android.settings U=0 visible=true}\n";

    @Test
    public void findsTopVisiblePackage() {
        assertEquals("top.bogey.touch_tool.debug", TaskDumpParser.topVisiblePackage(DUMP, 0));
        assertEquals("com.android.settings", TaskDumpParser.topVisiblePackage(DUMP, 2));
    }

    @Test
    public void skipsInvisibleTasks() {
        String dump = "Display #0 (activities from top to bottom):\n"
                + "  * Task{1 #1 type=standard A=10:com.hidden U=0 visible=false}\n"
                + "  * Task{2 #2 type=standard A=11:com.shown U=0 visible=true}\n";
        assertEquals("com.shown", TaskDumpParser.topVisiblePackage(dump, 0));
    }

    @Test
    public void homeTaskDoesNotFallThroughToLowerAppTask() {
        String dump = "Display #0 (activities from top to bottom):\n"
                + "  * Task{4d4e5f6 #1 type=home U=0 visible=true}\n"
                + "    * Task{d9e218 #35 type=home I=com.google.android.apps.nexuslauncher/.NexusLauncherActivity U=0 visible=true}\n"
                + "  * Task{9 #9 type=standard A=10194:top.bogey.touch_tool.debug U=0 visible=true}\n";
        // 顶部任务是桌面（没有 A=）：返回 null，不能把下面的应用任务当成顶部
        assertNull(TaskDumpParser.topVisiblePackage(dump, 0));
    }

    @Test
    public void missingDisplayOrDump() {
        assertNull(TaskDumpParser.topVisiblePackage(DUMP, 5));
        assertNull(TaskDumpParser.topVisiblePackage(null, 0));
        assertNull(TaskDumpParser.topVisiblePackage("", 0));
        assertNull(TaskDumpParser.topVisiblePackage("Display #0 (activities from top to bottom):\n", 0));
    }

    // D2 切屏：按包名找主屏任务 id，优先可见任务
    @Test
    public void findsTaskIdOfPackage() {
        assertEquals(51, TaskDumpParser.topTaskIdOfPackage(DUMP, 0, "top.bogey.touch_tool.debug"));
        assertEquals(49, TaskDumpParser.topTaskIdOfPackage(DUMP, 0, "com.android.settings"));
        assertEquals(52, TaskDumpParser.topTaskIdOfPackage(DUMP, 2, "com.android.settings"));
        assertEquals(-1, TaskDumpParser.topTaskIdOfPackage(DUMP, 0, "com.example.missing"));
        assertEquals(-1, TaskDumpParser.topTaskIdOfPackage(DUMP, 5, "com.android.settings"));
        assertEquals(-1, TaskDumpParser.topTaskIdOfPackage(null, 0, "com.android.settings"));
    }

    @Test
    public void prefersVisibleTaskOverInvisibleSamePackage() {
        String dump = "Display #1 (activities from top to bottom):\n"
                + "  * Task{1 #8 type=standard A=10:com.same U=0 visible=false}\n"
                + "  * Task{2 #9 type=standard A=10:com.same U=0 visible=true}\n";
        assertEquals(9, TaskDumpParser.topTaskIdOfPackage(dump, 1, "com.same"));
    }
}
