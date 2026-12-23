package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** 使用当前仪表进程的独立目录；在新的空白 Rust 运行时从磁盘恢复，检查实际编辑结果。 */
class TaskStoreDeviceTest {
    @Test fun codeLinksAndColdRead(){
        val folder=requireNotNull(TaskStore.isolated)
        assertTrue(folder.name.startsWith("tasks-test-"))
        val handle=Bridge.attach(1,0,0)
        assertTrue(handle>0)
        val original=Bridge.task(3)
        try{
            val task=JSONObject(original)
            val id=task.getLong("id")
            fun action(type:String,number:Int):JSONObject{
                val source=JSONArray(Bridge.task(9,number.toString()))
                return (0 until source.length()).map {source.getJSONObject(it)}.first {it.getString("type")==type}
            }
            val start=action("MANUAL_START",0)
            val toast=action("SEND_TOAST",1)
            val source=start.getJSONArray("pins").getJSONObject(4)
            val destination=toast.getJSONArray("pins").getJSONObject(0)
            source.getJSONObject("links").put(destination.getString("id"),"1")
            destination.getJSONObject("links").put(source.getString("id"),"0")
            toast.getJSONObject("pos").put("y",36)
            toast.getJSONArray("pins").getJSONObject(2).put("value","恢复验证😀")
            task.put("title","独立读盘验证").put("actions",JSONArray().put(start).put(toast))
            val child=JSONObject().put("id","810001").put("title","子任务").put("actions",JSONArray())
            child.put("variables",JSONArray().put(JSONObject().put("id","810002").put("title","字典").put("form",2).put("value",7)))
            task.put("tasks",JSONArray().put(child)).put("variables",JSONArray())
            assertEquals("",Bridge.task(4,task.toString()))
            val committed=Bridge.task(3)
            assertTrue(TaskStore.flush())
            assertTrue(File(folder,"tasks.json").length()>0)
            assertEquals(committed,TaskStore.savedTask(id))
            val restored=JSONObject(committed)
            assertEquals("字典",restored.getJSONArray("tasks").getJSONObject(0).getJSONArray("variables").getJSONObject(0).getString("title"))
            assertEquals("恢复验证😀",restored.getJSONArray("actions").getJSONObject(1).getJSONArray("pins").getJSONObject(2).getString("value"))
            destination.put("links",JSONObject())
            assertTrue(Bridge.task(4,task.toString()).isNotEmpty())
            assertEquals(committed,Bridge.task(3))
            val bitmap=Bitmap.createBitmap(4,4,Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.BLUE)
            val name=requireNotNull(TaskStore.photo(bitmap))
            bitmap.recycle()
            val restoredImage=requireNotNull(TaskStore.photo(name))
            assertEquals(Color.BLUE,restoredImage.getPixel(1,1))
            restoredImage.recycle()
            assertNull(TaskStore.photo("photo:../tasks.json"))
        } finally {
            try {
                assertEquals("",Bridge.task(4,original))
                assertTrue(TaskStore.flush())
            } finally { Bridge.release(handle) }
        }
    }
}
