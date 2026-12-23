package org.touchtool.next

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 仅运行真实 JNI 布局与事件处理。所有坐标、颜色、节点均为合成数据，不创建浮窗或读取屏幕。 */
class ScreenPickerDeviceTest {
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
        assertEquals(50L,gesture?.getStroke(0)?.duration)
        assertNull(SampleGesture.build(JSONArray("[[0,0,50,80,0],[50,0,400,80,1]]"),size))
        val bitmap=android.graphics.Bitmap.createBitmap(100,200,android.graphics.Bitmap.Config.ARGB_8888)
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            val parts=SampleGesture.timeline(JSONArray("[[0,0,50,80,0],[20,0,60,80,0],[420,0,75,80,1]]"),size)
            assertEquals(listOf(20L,384L,16L),parts.map { it.getStroke(0).duration })
            assertTrue(parts[1].getStroke(0).willContinue())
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
            assertEquals(307,JSONObject(path).getJSONArray("points").getJSONArray(1).getInt(0))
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
