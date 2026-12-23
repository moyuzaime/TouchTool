package org.touchtool.next

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.ViewGroup
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

/** 只在原型自己的示例蓝图验证运行、延时、停止和普通日志。 */
class TaskExecutionDeviceTest {
    @get:Rule val foreground=ForegroundRenderRule()
    @Test fun runStopAndLog(){
        val inst=InstrumentationRegistry.getInstrumentation()
        val host=foreground.activity
        val view=host.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as RustView
        fun until(ok:()->Boolean){
            val end=SystemClock.elapsedRealtime()+5000
            while(!ok()){check(SystemClock.elapsedRealtime()<end){"等待运行状态超时"};SystemClock.sleep(40)}
        }
        fun label(id:Int):String?{
            var title:String?=null
            inst.runOnMainSync{title=view.accessibilityNodeProvider.createAccessibilityNodeInfo(id)?.contentDescription?.toString()}
            return title
        }
        fun click(id:Int)=inst.runOnMainSync{assertTrue(view.accessibilityNodeProvider.performAction(id,16,null))}
        repeat(6){Bridge.action(0,-9)}
        inst.runOnMainSync{RustView.refreshAll()}
        until{label(25)!=null}
        click(25)
        until{label(2000)=="计时示例"}
        click(2000)
        until{label(1)=="运行"}
        val original=Bridge.task(3)
        val enabled=InstrumentationRegistry.getArguments().getString("selfSample")=="true"
        try{
            if(!enabled){
                assertTrue(JSONObject(Bridge.task(1,"0")).has("hint"))
                return
            }
            until{ScreenSampleService.active!=null}
            val doc=JSONObject(original)
            fun action(n:Int,type:String):JSONObject{
                val a=JSONArray(Bridge.task(9,n.toString()))
                return List(a.length()){a.getJSONObject(it)}.first{it.getString("type")==type}.apply{getJSONObject("pos").put("y",36*n)}
            }
            val start=action(0,"MANUAL_START")
            val delay=action(1,"DELAY")
            val log=action(2,"LOG")
            fun link(a:JSONObject,n:Int,b:JSONObject){
                val x=a.getJSONArray("pins").getJSONObject(n)
                val y=b.getJSONArray("pins").getJSONObject(0)
                x.getJSONObject("links").put(y.getString("id"),b.getString("id"))
                y.getJSONObject("links").put(x.getString("id"),a.getString("id"))
            }
            link(start,4,delay);link(delay,1,log)
            val duration=delay.getJSONArray("pins").getJSONObject(2)
            duration.put("value","5000,5000")
            log.getJSONArray("pins").getJSONObject(2).put("value","原型执行完成")
            log.getJSONArray("pins").getJSONObject(3).put("value","false")
            doc.put("actions",JSONArray().put(start).put(delay).put(log))
            assertEquals("",Bridge.task(4,doc.toString()))
            inst.runOnMainSync{RustView.refreshAll()}
            SystemClock.sleep(400)
            click(1);until{label(1)=="停止"}
            SystemClock.sleep(350)
            inst.runOnMainSync{
                val b=requireNotNull(view.bitmap)
                val dir=File(host.getExternalFilesDir(null),"p0").apply{mkdirs()}
                File(dir,"rust-task-stop.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}
                b.recycle()
            }
            click(1);until{label(1)=="运行"}
            assertFalse(Bridge.task(8).contains("原型执行完成"))
            duration.put("value","100,100")
            assertEquals("",Bridge.task(4,doc.toString()))
            SystemClock.sleep(350)
            click(1)
            until{label(1)=="运行"&&Bridge.task(8).contains("原型执行完成")}
        }finally{
            if(label(1)=="停止")click(1)
            assertEquals("",Bridge.task(4,original))
            repeat(3){Bridge.action(0,-9)}
        }
    }
}
