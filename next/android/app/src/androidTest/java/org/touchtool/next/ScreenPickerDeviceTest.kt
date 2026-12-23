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
