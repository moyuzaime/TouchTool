package org.touchtool.next

import android.hardware.display.DisplayManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.*
import org.junit.Test

/** 只创建带 OWN_CONTENT_ONLY 的空屏，不配置应用，不请求手势、截图或主屏镜像。 */
class TaskDisplaysDeviceTest {
    @Test fun namedAndAutomaticLifecycle() {
        assumeTrue(Build.VERSION.SDK_INT>=30)
        val inst=InstrumentationRegistry.getInstrumentation()
        val context=inst.targetContext
        val manager=context.getSystemService(DisplayManager::class.java)
        assertNotNull(TaskStore.isolated)
        val test=java.util.concurrent.FutureTask<Unit> {
            val profile=JSONObject().put("mode",2).put("width",480).put("height",320).put("dpi",160).toString()
            val save=JSONObject().put("op","save").put("name","空白测试屏").put("profile",profile)
                .put("orientation",2).put("autoStart",false).put("flags",0).put("activityKeep",0)
            fun issue(action:String,id:String)=TaskDisplays.handle(context,JSONObject().put("op",action).put("id",id))
            fun start(run:Long,id:String=""):String?=TaskDisplays.begin(context,JSONObject().put("mode",if(id.isEmpty())2 else 3)
                .put("display",id).put("run",run).put("preview",false).put("profile",profile).put("life",0))
            val saved=TaskDisplays.handle(context,save)
            assertFalse(saved.toString(),saved.has("error"))
            val id=saved.getString("savedId")
            fun global(mode:Int)=TaskDisplays.handle(context,JSONObject().put("op","global").put("id",id).put("mode",mode))
            try{
                assertFalse(saved.getBoolean("connected"))
                assertEquals(0,saved.getJSONArray("apps").length())
                assertEquals(id,global(3).getString("globalId"))
                assertTrue(issue("delete",id).has("error"))
                assertEquals(2,global(2).getInt("globalMode"))
                assertEquals("",global(1).getString("globalId"))
                assertEquals(TaskDisplays.Size(320,480,160),TaskDisplays.size(context,save))
                assertTrue(TaskDisplays.handle(context,save).has("error"))
                assertNotNull(start(9001,id))
                val first=issue("start",id)
                assertFalse(first.toString(),first.has("error"))
                assertNull(start(9001,id))
                val display=TaskDisplays.displayId(9001)
                assertTrue(display>0)
                assertNotNull(manager.getDisplay(display))
                assertNotNull(start(9002,id))
                assertTrue(issue("stop",id).has("error"))
                TaskDisplays.finish(9001)
                assertTrue(issue("delete",id).has("error"))
                assertFalse(issue("stop",id).has("error"))
                assertFalse(issue("delete",id).has("error"))
                assertNotNull(start(9001,id))
                assertNull(start(9001))
                assertNull(start(9002))
                assertEquals(2,issue("refresh","").getJSONArray("temporary").length())
                assertEquals(0,issue("release","").getInt("released"))
                val a=TaskDisplays.displayId(9001)
                val b=TaskDisplays.displayId(9002)
                assertTrue(a>0&&b>0&&a!=b)
                TaskDisplays.finish(9001)
                assertEquals(0,TaskDisplays.displayId(9001))
                assertEquals(b,TaskDisplays.displayId(9002))
            } finally {
                global(1)
                TaskDisplays.finish(9001)
                TaskDisplays.finish(9002)
                issue("stop",id)
                issue("delete",id)
            }
        }
        inst.runOnMainSync(test)
        test.get()
    }
}
