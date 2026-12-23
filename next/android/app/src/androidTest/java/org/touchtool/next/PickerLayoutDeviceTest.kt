package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

/** 用正式面板绘制合成取样数据，不访问真实屏幕、服务、手势分发或系统文件选择器。 */
class PickerLayoutDeviceTest {
    @get:Rule val foreground = ForegroundRenderRule()

    @Test fun panels() {
        val inst = InstrumentationRegistry.getInstrumentation()
        var failure: Throwable? = null
        inst.runOnMainSync {
            try { render() } catch (e: Throwable) { failure=e }
            finally { ScreenPickerBridge.frame("""{"op":"release"}""") }
        }
        failure?.let { throw it }
    }

    private fun render() {
        val host = foreground.activity
        val dir = File(host.getExternalFilesDir(null),"p0").apply { mkdirs() }
        val d = host.resources.displayMetrics.density
        val w = (400*d).toInt()
        val h = (760*d).toInt()
        fun event(op:String) = JSONObject().put("op",op).put("w",w).put("h",h)
        fun send(data:JSONObject)=JSONObject(ScreenPickerBridge.frame(data.toString()))
        fun tap(x:Int,y:Int):JSONObject {
            val action=event("touch").put("x",x).put("y",y)
            send(action.put("a",0))
            return send(action.put("a",1))
        }
        fun capture(name:String, data:JSONObject) {
            val width=data.getInt("w")
            val height=data.getInt("h")
            val panel=ScreenPickerBridge.Panel(host,null,JSONObject().put("kind",kind),{})
            panel.size.set(w,h)
            panel.full=data.getBoolean("full")
            panel.items=data.getJSONArray("items")
            assertTrue(panel.items.length()>1)
            panel.layout(0,0,width,height)
            val out=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            Canvas(out).apply { drawColor(0xffe7e8ee.toInt()); panel.draw(this) }
            File(dir,"rust-$name.png").outputStream().use { assertTrue(out.compress(Bitmap.CompressFormat.PNG,100,it)) }
            out.recycle()
        }
        fun start(type:String,value:String="",test:JSONArray?=null):JSONObject {
            kind=type
            return send(event("init").put("kind",type).put("d",d.toDouble()).put("value",value)
                .put("canPlay",type=="PinTouchPath").put("test",test))
        }
        val configs=JSONArray().put(JSONObject().put("name","找图测试").put("type","FIND_IMAGE")
            .put("fields",JSONObject("""{"相似度":{"value":"80"},"识别方式":{"value":"智能识别"},"识别偏好":{"value":"精度优先","options":["精度优先","均衡"]},"查找区域":{"value":""}}""")))
        val test=start("PinImage","",configs)
        val switch=tap(test.getInt("w")-(22*d).toInt(),(20*d).toInt())
        assertEquals("recognize",switch.getString("op"))
        capture("recognize",send(event("tested").put("hits",JSONArray())))
        val params=tap((145*d).toInt(),(24*d).toInt())
        assertTrue(params.toString().contains("恢复卡片值"))
        capture("threshold",params)
        start("PinArea")
        send(event("full"))
        send(event("touch").put("a",0).put("x",w/5).put("y",h/3))
        capture("area",send(event("touch").put("a",1).put("x",4*w/5).put("y",2*h/3)))
        start("PinNodePathString")
        val nodes=JSONArray()
        for((i,name) in listOf("FrameLayout","LinearLayout","TextView","Button").withIndex()) {
            nodes.put(JSONArray().put(0).put(i*h/10).put(w).put(h-i*h/10).put(if(i<2)i-1 else 1)
                .put("$name[$i]").put(JSONObject().put("clazz",name).put("text",if(i==3)"确定" else "")))
        }
        val full=send(event("full").put("nodes",nodes))
        val tools=full.getJSONArray("items")
        val more=(0 until tools.length()).map { tools.getJSONArray(it) }.first { it.optString(3)=="more_horiz" }
        var tree=tap(more.getInt(1),more.getInt(2))
        assertTrue(tree.getBoolean("tree"))
        repeat(2) {
            val items=tree.getJSONArray("items")
            val arrow=(0 until items.length()).map { items.getJSONArray(it) }
                .first { it.getString(0)=="icon" && it.optString(3)=="keyboard_arrow_down" && it.getInt(1)<w/4 }
            tree=tap(arrow.getInt(1),arrow.getInt(2))
        }
        capture("node-tree",tree)
        val rows=tree.getJSONArray("items")
        val info=(0 until rows.length()).map { rows.getJSONArray(it) }.last { it.optString(3)=="icon_info" }
        val details=tap(info.getInt(1),info.getInt(2))
        assertTrue(details.toString().contains("全部属性"))
        capture("node-details",details)
        for ((file,mode,field) in listOf(Triple("ocr","OCR 测试","置信度"),Triple("color","颜色测试","相似度"))) {
            val fields=JSONObject().put(field,JSONObject().put("value",if(file=="ocr")"75" else "92"))
            if (file=="ocr") fields.put("模型",JSONObject().put("value",""))
            else fields.put("区域限制",JSONObject().put("value","1080(10,20,300,400)"))
            val cfg=JSONArray().put(JSONObject().put("name",mode).put("fields",fields))
            val preview=if(file=="ocr") start("PinArea","1080(50,50,300,300)",cfg) else start("PinColor","(255,0,0)",cfg)
            val ops=preview.getJSONArray("items")
            val btn=(0 until ops.length()).map { ops.getJSONArray(it) }.first {it.optString(3)=="swap_horiz"}
            val result=tap(btn.getInt(1),btn.getInt(2))
            val data=if(result.optString("op")=="recognize") send(event("resize")) else result
            capture(file,data)
        }
        capture("gesture",start("PinTouchPath","""{"points":[[0,0,100,120,0],[200,0,350,350,0],[500,0,450,220,1]]}"""))
    }
    private var kind = ""
}
