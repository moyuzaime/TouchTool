package org.touchtool.next

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 仅运行真实 JNI 布局与事件处理。所有坐标、颜色、节点均为合成数据，不创建浮窗或读取屏幕。 */
class ScreenPickerDeviceTest {
    private val foreground = ForegroundRenderRule()
    @get:org.junit.Rule val snapshotsOnly = org.junit.rules.TestRule { base, description ->
        if(description.methodName=="snapshots")foreground.apply(base,description) else base
    }

    // 只把合成数据交给正式浮窗绘制，测试不注册浮窗，不截图、不投递系统手势。
    @Test fun snapshots() {
        val inst=InstrumentationRegistry.getInstrumentation()
        var error:Throwable?=null
        inst.runOnMainSync {
            try { renderSamples() } catch (e:Throwable) { error=e }
            finally { send(event("release")) }
        }
        error?.let { throw it }
    }
    private fun renderSamples() {
        val host=foreground.activity
        val dir=java.io.File(host.getExternalFilesDir(null),"p0").apply{ mkdirs() }
        val d=host.resources.displayMetrics.density
        val w=(400*d).toInt()
        val h=(760*d).toInt()
        fun msg(op:String)=event(op).put("w",w).put("h",h)
        fun write(name:String,kind:String,frame:JSONObject,opening:String="",fraction:Float=1f) {
            val width=frame.getInt("w")
            val height=frame.getInt("h")
            val panel=ScreenPickerBridge.Panel(host,null,JSONObject().put("kind",kind),{})
            panel.full=frame.getBoolean("full")
            panel.items=frame.getJSONArray("items")
            panel.opening=opening
            panel.fraction=fraction
            panel.size.set(w,h)
            panel.layout(0,0,width,height)
            val out=android.graphics.Bitmap.createBitmap(width,height,android.graphics.Bitmap.Config.ARGB_8888)
            val canvas=android.graphics.Canvas(out)
            canvas.drawColor(0xffe7e8ee.toInt())
            panel.draw(canvas)
            java.io.File(dir,"rust-picker-$name.png").outputStream().use {
                assertTrue(out.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
            }
            out.recycle()
        }
        val path="PinTouchPath"
        // 与 PickerTargetDeviceTest 的普通预览使用相同的五个位置和 80 ms 间隔。
        val value="""{"points":[[0,0,50,320,0],[80,0,140,265,0],[160,0,180,170,0],[240,0,240,100,0],[320,0,340,70,1]]}"""
        val plain=send(msg("init").put("kind",path).put("d",d.toDouble()).put("value",value))
        assertTrue(plain.toString().contains("\"path\""))
        write("gesture-plain",path,plain)
        send(msg("init").put("kind",path).put("d",d.toDouble()).put("value",""))
        val full=send(msg("full"))
        assertFalse(full.toString().contains("icon_check"))
        write("gesture-empty",path,full)
        val samples=JSONArray()
        var marked=full
        for ((i,pt) in listOf(60 to 200,180 to 290,300 to 170).withIndex()) {
            val x=(pt.first*d).toInt()
            val y=(pt.second*d).toInt()
            val end=if(i==2)1 else 0
            samples.put(JSONArray().put(i*80).put(0).put(x).put(y).put(end))
            marked=send(touch(listOf(0,2,1)[i],x,y).put("t",i*80)
                .put("points",JSONArray().put(JSONArray().put(0).put(x).put(y).put(end))))
        }
        assertTrue(marked.toString().contains("icon_radio_button_checked"))
        write("gesture-marked",path,marked)
        val bitmap=android.graphics.Bitmap.createBitmap(w,h,android.graphics.Bitmap.Config.ARGB_8888)
        val trace=ScreenPickerBridge.TraceLayer(host,samples,android.graphics.Color.BLUE)
        trace.render(android.graphics.Canvas(bitmap),40)
        assertEquals(android.graphics.Color.BLUE,bitmap.getPixel((90*d).toInt(),(222.5*d).toInt()))
        assertEquals(android.graphics.Color.TRANSPARENT,bitmap.getPixel((180*d).toInt(),(290*d).toInt()))
        // 同一条合成轨迹导出中间帧和结束帧，校验第二条手指不与第一条串线。
        val dual=JSONArray()
        for(i in 0 until samples.length()){
            val row=samples.getJSONArray(i)
            dual.put(row)
            dual.put(JSONArray().put(row.getInt(0)).put(2).put(w-row.getInt(2)).put(h-row.getInt(3)).put(row.getInt(4)))
        }
        val paths=ScreenPickerBridge.TraceLayer(host,dual,0xff00a9c7.toInt())
        for ((name,time) in listOf("half" to 80,"end" to 160)){
            bitmap.eraseColor(0xffe7e8ee.toInt())
            paths.render(android.graphics.Canvas(bitmap),time)
            assertEquals(0xff00a9c7.toInt(),bitmap.getPixel((90*d).toInt(),(222.5*d).toInt()))
            assertEquals(0xff00a9c7.toInt(),bitmap.getPixel(w-(90*d).toInt(),h-(222.5*d).toInt()))
            assertEquals(0xffe7e8ee.toInt(),bitmap.getPixel(w/2,h/2))
            assertEquals(if(time==80)0xffe7e8ee.toInt() else 0xff00a9c7.toInt(),bitmap.getPixel((240*d).toInt(),(230*d).toInt()))
            java.io.File(dir,"rust-picker-trace-$name.png").outputStream().use {
                assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
            }
        }
        bitmap.recycle()
        val kind="PinNodePathString"
        send(msg("init").put("kind",kind).put("d",d.toDouble()))
        val nodes=JSONArray().put(JSONArray().put(0).put(0).put(w).put(h).put(-1).put("Root[0]"))
        val sheet=button(send(msg("full").put("nodes",nodes)),"more_horiz")
        assertTrue(sheet.getBoolean("tree"))
        assertTrue(sheet.toString().contains("\"sheet\""))
        write("node-sheet-enter",kind,sheet,"sheet",.15f)
        val x=w-(28*d).toInt()
        val handle=h*3/10+(24*d).toInt()
        send(touch(0,w/2,handle))
        val collapsed=send(touch(1,w/2,handle))
        write("node-sheet-peek",kind,collapsed)
        val low=h-(104*d).toInt()
        send(touch(0,w/2,low))
        send(touch(1,w/2,low))
        val y=h*3/10+(74*d).toInt()
        send(touch(0,x,y))
        val menu=send(touch(1,x,y))
        assertTrue(menu.toString().contains("可编辑"))
        assertTrue(menu.toString().contains("\"popup\""))
        write("node-menu-enter",kind,menu,"popup",.24f)
        val top=h*3/10+(100*d).toInt()
        send(touch(0,w*3/4,top+(300*d).toInt()))
        send(touch(2,w*3/4,top+(50*d).toInt()))
        val scrolled=send(touch(1,w*3/4,top+(50*d).toInt()))
        assertTrue(scrolled.toString().contains("不可见"))
        write("node-menu",kind,scrolled)
    }

    private fun event(op: String) = JSONObject().put("op",op).put("w",1080).put("h",1920)
    private fun send(e: JSONObject) = JSONObject(ScreenPickerBridge.frame(e.toString()))
    private fun touch(a: Int, x: Int, y: Int) = event("touch").put("a",a).put("x",x).put("y",y)
    private fun button(frame: JSONObject, name: String): JSONObject {
        val commands = frame.getJSONArray("items")
        val icon = (0 until commands.length()).map { commands.getJSONArray(it) }
            .first { it.getString(0)=="icon" && it.getString(3)==name }
        val x = icon.getInt(1)
        val y = icon.getInt(2)
        send(touch(0,x,y))
        return send(touch(1,x,y))
    }
    private fun begin(kind: String, icon: String, nodes: JSONArray = JSONArray()) {
        val preview = send(event("init").put("kind",kind).put("d",2).put("value",""))
        assertEquals("sample",button(preview,icon).getString("op"))
        assertTrue(send(event("full").put("nodes",nodes)).getBoolean("full"))
    }
    private fun save(frame: JSONObject): String {
        val preview = button(frame,"icon_check")
        assertFalse(preview.getBoolean("full"))
        return button(preview,"save").getString("value")
    }
    // 不连接服务、不投递手势。仅构造平台手势并检查自建节点树的 .ttl 往返。
    @Test fun archiveAndStroke() {
        val size=android.graphics.Point(200,400)
        val gesture=SampleGesture.build(JSONArray("[[0,0,50,80,0],[50,0,50,80,1]]"),size)
        assertEquals(1,gesture?.strokeCount)
        val one=SampleGesture.steps(JSONArray("[[0,0,50,80,0],[50,0,50,80,1]]"),size,true)
        assertEquals(1,one.size)
        assertEquals(50L,one.single().getStroke(0).duration)
        assertEquals(50L,gesture?.getStroke(0)?.duration)
        assertNull(SampleGesture.build(JSONArray("[[0,0,50,80,0],[50,0,400,80,1]]"),size))
        val bitmap=android.graphics.Bitmap.createBitmap(100,200,android.graphics.Bitmap.Config.ARGB_8888)
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            val parts=SampleGesture.timeline(JSONArray("[[0,0,50,80,0],[20,0,60,80,0],[420,0,75,80,1]]"),size)
            assertEquals(listOf(1L,20L,400L),parts.map { it.getStroke(0).duration })
            assertTrue(parts[1].getStroke(0).willContinue())
            val two=SampleGesture.timeline(JSONArray("[[0,2,50,80,0],[0,3,60,80,0],[100,2,50,80,1],[100,3,60,80,0],[180,3,60,90,1]]"),size)
            assertEquals(listOf(2,2,1),two.map { it.strokeCount })
            assertFalse(two[1].getStroke(0).willContinue())
            assertTrue(two[1].getStroke(1).willContinue())
            assertFalse(two[2].getStroke(0).willContinue())
            assertEquals(80L,two[2].getStroke(0).duration)
        }
        bitmap.eraseColor(android.graphics.Color.WHITE)
        val masked=NodeSampleArchive.mask(bitmap,listOf(android.graphics.Rect(0,0,100,80),android.graphics.Rect(0,90,100,140)),
            listOf(android.graphics.Rect(0,100,50,120)))
        assertEquals(android.graphics.Color.WHITE,masked.getPixel(20,10))
        assertEquals(android.graphics.Color.BLACK,masked.getPixel(20,85))
        assertEquals(android.graphics.Color.WHITE,masked.getPixel(80,110))
        assertEquals(android.graphics.Color.BLACK,masked.getPixel(20,110))
        masked.recycle()
        val parent=JSONObject().put("clazz","Root").put("id","root").put("index",0)
        val child=JSONObject().put("clazz","Button").put("text","模拟节点").put("index",1).put("clickable",true)
        val rows=JSONArray().put(JSONArray("[0,0,100,200,-1,0]").put(parent))
            .put(JSONArray("[2,8,45,90,0,0]").put(child))
        val archive=NodeSampleArchive.encode(bitmap,rows)
        val (decoded,tree)=NodeSampleArchive.decode(archive,size)
        assertEquals(2,tree.length())
        assertEquals(90,tree.getJSONArray(1).getInt(2))
        assertEquals("Button[id=root][1]",tree.getJSONArray(1).getString(5))
        assertEquals("模拟节点",tree.getJSONArray(1).getJSONObject(6).getString("text"))
        decoded.recycle()
        bitmap.recycle()
    }
    @Test fun simulatedFrames() {
        Bridge.resources=InstrumentationRegistry.getInstrumentation().targetContext.resources
        try {
            begin("PinPoint","icon_my_location")
            send(touch(0,100,250))
            assertEquals("(322,451)",save(send(touch(1,322,451))))
            begin("PinArea","icon_area")
            send(touch(0,870,900))
            assertEquals("1080(70,90,870,900)",save(send(touch(1,70,90))))
            begin("PinColor","icon_palette")
            send(touch(0,30,200))
            assertEquals("(18,52,86)",save(send(touch(1,30,200).put("pixel",0x123456))))
            begin("PinImage","icon_image")
            send(touch(0,50,100))
            val crop=button(send(touch(1,250,400)),"icon_check")
            assertEquals("crop",crop.getString("op"))
            assertEquals("[50,100,250,400]",crop.getJSONArray("rect").toString())
            assertFalse(send(event("cropped")).getBoolean("full"))
            begin("PinTouchPath","icon_gesture")
            send(touch(0,20,500).put("points",JSONArray("[[0,20,500,0]]")))
            val path=save(send(touch(1,210,550).put("points",JSONArray("[[0,210,550,1]]")).put("t",307)))
            val samples=JSONObject(path).getJSONArray("points")
            assertEquals(listOf(0,100,200,300,307),List(samples.length()){ samples.getJSONArray(it).getInt(0) })
            val nodes=JSONArray().put(JSONArray().put(0).put(0).put(1080).put(1920).put(-1).put("Root[0]"))
                .put(JSONArray().put(50).put(50).put(270).put(140).put(0).put("Button[1]"))
            begin("PinNodePathString","icon_widgets",nodes)
            send(touch(0,100,100))
            assertEquals("Root[0]\nButton[1]",save(send(touch(1,100,100))))
            begin("PinNodePathTextString","icon_widgets",nodes)
            assertFalse(send(event("back")).getBoolean("full"))
            assertEquals("cancel",send(event("back")).getString("op"))
        } finally { send(event("release")) }
    }
}
