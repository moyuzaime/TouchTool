package org.touchtool.next

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 只注入合成树和合成事件，不注册系统监听，不发送广播、手势或其它应用操作。 */
class TriggerNodeDeviceTest {
    @get:Rule val foreground=ForegroundRenderRule()

    @Test fun syntheticTree() {
        val root=TaskNode(null,0,intArrayOf(0,0,400,800),"Frame")
        val item=TaskNode(root,1,intArrayOf(0,20,400,140),"Row","test:id/item")
        val button=TaskNode(item,1,intArrayOf(40,40,240,120),"Button",text="任务完成",flags=setOf("enabled","visible","clickable"))
        val next=TaskNode(root,2,intArrayOf(0,160,400,300),"Button",text="任务下一项",flags=setOf("enabled","visible","clickable"))
        val rows=listOf(root,item,button,next)
        fun query(mode:String,vararg keys:Pair<String,String>)=TaskNode.search(rows,mode,mapOf(*keys))
        assertSame(button,query("身份","身份" to button.path()).single())
        assertSame(button,query("正则路径","正则路径" to listOf("Frame","Row","Button").joinToString(10.toChar().toString())).single())
        assertSame(button,query("坐标","位置" to "(50,80)").single())
        assertSame(item,query("ID","控件ID" to "test:id/item").single())
        assertEquals(listOf(item,next,button),root.descendants(true))
        assertEquals(listOf(button,next),query("组合条件","文本（正则）" to "^任务","要求的状态" to "可点击、可用"))
        assertEquals(listOf(next),query("组合条件","类名（正则）" to "Button","搜索顺序" to "广度优先","结果数量上限" to "1"))
        assertEquals(listOf(button),query("组合条件","最小深度（-1 不限）" to "2","区域" to "400(0,0,400,130)"))
        assertEquals(listOf(button),TaskNode.search(rows,"组合条件",emptyMap(),listOf("text" to "完成","enabled" to "")))
        assertTrue(query("正则路径","正则路径" to "[").isEmpty())
    }

    // 离屏验证标记边线厚度，不向系统添加浮窗。
    @Test fun markBorder() {
        val bitmap=android.graphics.Bitmap.createBitmap(120,80,android.graphics.Bitmap.Config.ARGB_8888)
        try{
            InstrumentationRegistry.getInstrumentation().runOnMainSync{
                TaskMark.Border(foreground.activity).apply {
                    layout(0,0,120,80)
                    draw(android.graphics.Canvas(bitmap))
                }
            }
            assertEquals(255,android.graphics.Color.alpha(bitmap.getPixel(60,4)))
            assertEquals(0,android.graphics.Color.alpha(bitmap.getPixel(60,5)))
            assertEquals(0,android.graphics.Color.alpha(bitmap.getPixel(60,40)))
        }finally{bitmap.recycle()}
    }

    @Test fun syntheticEventToQueue() {
        val inst=InstrumentationRegistry.getInstrumentation()
        assertTrue(requireNotNull(TaskStore.isolated).name.startsWith("tasks-test-"))
        val window=Bridge.attach(1,0,0)
        val source=Bridge.task(3)
        var run=0L
        try {
            fun action(type:String,id:Int):JSONObject{
                val list=JSONArray(Bridge.task(9,id.toString()))
                return List(list.length()){list.getJSONObject(it)}.first { it.getString("type")==type }
            }
            val start=action("BROADCAST_START",0)
            val log=action("LOG",1)
            val synthetic="synthetic.local.event"
            val marker="合成事件直达日志"
            val startPins=start.getJSONArray("pins")
            val logPins=log.getJSONArray("pins")
            startPins.getJSONObject(5).put("value",synthetic)
            val from=startPins.getJSONObject(4)
            val to=logPins.getJSONObject(0)
            from.getJSONObject("links").put(to.getString("id"),"1")
            to.getJSONObject("links").put(from.getString("id"),"0")
            logPins.getJSONObject(2).put("value",marker)
            logPins.getJSONObject(3).put("value","false")
            val task=JSONObject(source).put("displayMode",1).put("actions",JSONArray().put(start).put(log))
            val event=JSONObject().put("kind","BROADCAST_START").put("action",synthetic).put("task",task.getLong("id"))
            startPins.getJSONObject(0).put("value","false")
            assertEquals("",Bridge.task(4,task.toString()))
            assertFalse(Bridge.task(11).contains(synthetic))
            assertEquals("[]",Bridge.task(12,event.toString()))
            startPins.getJSONObject(0).put("value","true")
            assertEquals("",Bridge.task(4,task.toString()))
            assertTrue(Bridge.task(11).contains(synthetic))
            val jobs=JSONArray(Bridge.task(12,event.toString()))
            assertEquals(1,jobs.length())
            val job=jobs.getJSONObject(0)
            run=job.getLong("run")
            assertEquals(1,job.getInt("mode"))
            inst.runOnMainSync { TaskRunner.launch(foreground.activity,job) }
            val deadline=SystemClock.elapsedRealtime()+8000
            while(TaskRunner.valid(run) && SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(25)
            assertFalse(TaskRunner.valid(run))
            assertTrue(Bridge.task(8).contains(marker))
        } finally {
            try {
                if(run>0 && TaskRunner.valid(run)){
                    val stop=JSONObject(Bridge.task(1,"0"))
                    inst.runOnMainSync{TaskRunner.launch(foreground.activity,stop)}
                }
                assertEquals("",Bridge.task(4,source))
                assertTrue(TaskStore.flush())
            } finally {Bridge.release(window)}
        }
    }
}
