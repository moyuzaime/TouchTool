package org.touchtool.next

import org.junit.Assert.*
import org.junit.Test

/** 验证窗口所属用户、任务归属及自由窗口的筛选。 */
class TaskDisplayWindowsTest{
    @Test fun onlyKnownStandardWindows(){
        val rows=TaskDisplayWindows.parse(sequenceOf(
            "Display #0 (activities from top to bottom):",
            "  * Task{abc #51 type=standard mode=freeform A=10194:affinity U=0 visible=true }",
            "    * Hist #0: ActivityRecord{aaa u0 sample.app/.Main t51}",
            "  * Task{abc #52 type=home A=10195:sample.home U=0 visible=true }",
            "  * Task{abc #53 type=standard A=10196:foreign.user U=10 visible=true }",
            "  * Task{abc #54 type=standard A=10197:sample.host U=0 visible=true }",
            "    * Task{abc #55 type=standard A=10197:sample.nested U=0 visible=true }",
            "Display #77 (activities from top to bottom):",
            "  * Task{abc #56 type=standard I=secondary.app/.Main U=0 visible=false }",
            "Display #78 (activities from top to bottom):",
            "  * Task{abc #57 type=standard A=10197:unknown.app U=0 visible=true }"
        ),0,"sample.host",setOf(0,77))
        assertEquals(listOf(TaskDisplayWindows.Window(0,51,"sample.app",true,true),
            TaskDisplayWindows.Window(77,56,"secondary.app",false)),rows)
    }
}
