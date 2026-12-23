package org.touchtool.next

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 验证真实交互桥的数据约定，不点击设备界面或运行用户任务。 */
class TaskChoicesDeviceTest {
    @Test fun selectionUsesFirstDuplicateAndDefaultOutput() {
        val kind="SELECTION_DIALOG"
        val args=JSONArray().put("标题").put(JSONArray().put("首项").put("第二项").put("首项").toString()).put("2")
        val rows=TaskChoices.options(kind,args,JSONObject())
        val duplicate=TaskChoices.selected(kind,rows,rows.last(),1)
        assertEquals("首项",duplicate.getString("选择结果"))
        assertEquals(0,duplicate.getInt("选择序号"))
        assertEquals(0,duplicate.getInt("branch"))
        val timeout=TaskChoices.selected(kind,rows,null,1)
        assertEquals(1,timeout.getInt("branch"))
        assertEquals(-1,timeout.getInt("选择序号"))
        assertEquals("",timeout.getString("选择结果"))
    }
    @Test fun dynamicOutputIndexIsIndependentOfVisiblePosition() {
        val kind="CHOICE_LOGIC"
        val params=JSONObject("""{"_default":5,"_choices":[{"branch":1,"title":"甲","icon":"icon_add"},{"branch":4,"title":"乙","icon":""}]}""")
        val rows=TaskChoices.options(kind,JSONArray(),params)
        assertEquals(2,rows.size)
        assertEquals("icon_add",rows.first().icon)
        assertEquals(4,TaskChoices.selected(kind,rows,rows.last(),5).getInt("branch"))
        assertEquals(5,TaskChoices.selected(kind,rows,null,5).getInt("branch"))
    }
    @Test fun listSkipsNullRetainsJsonValue() {
        val kind="LIST_CHOICE"
        val rows=TaskChoices.options(kind,JSONArray().put("""[null,{"x":3},"https://example.invalid/"]"""),JSONObject())
        assertEquals(2,rows.size)
        assertEquals(1,rows.first().index)
        val result=TaskChoices.selected(kind,rows,rows.first(),1)
        assertEquals(3,JSONObject(result.getString("对象")).getInt("x"))
        assertEquals(0,result.getInt("branch"))
        assertEquals(1,TaskChoices.selected(kind,rows,null,1).getInt("branch"))
    }
}
