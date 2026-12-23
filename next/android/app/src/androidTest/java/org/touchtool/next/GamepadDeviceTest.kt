package org.touchtool.next

import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** 独立 Surface 走实际 JNI 会话。模拟设备仅送给编辑器，不向系统注入按键。 */
class GamepadDeviceTest {
    private data class Node(val id: Int, val selected: Boolean, val label: String)

    @get:org.junit.Rule val foreground = ForegroundRenderRule()

    @Test(timeout = 20000) fun bindRecordTestAndSave() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        Bridge.resources = ctx.resources
        val reader = ImageReader.newInstance(864, 1728, PixelFormat.RGBA_8888, 3)
        val id = Bridge.attach(1, 0, 0)
        fun draw(): List<Node> {
            assertTrue(Bridge.draw(id, reader.surface, 864, 1728, 2f, 1f, 0, 0) > 0)
            // 每次只提交一帧，消费完成后再触发下一步，避免生产者填满缓冲区。
            val end = SystemClock.uptimeMillis() + 2000
            var frame = reader.acquireNextImage()
            while (frame == null && SystemClock.uptimeMillis() < end) {
                SystemClock.sleep(5)
                frame = reader.acquireNextImage()
            }
            checkNotNull(frame) { "手柄测试画面超时" }.close()
            return Bridge.snapshot(id, 0).lineSequence().drop(1).map {
                val fields = it.split('\t', limit = 7)
                Node(fields[0].toInt(), fields[5].toBoolean(), fields[6])
            }.toList()
        }
        fun click(key: Int): Int {
            assertTrue("手柄节点不可见 $key", draw().any { it.id == key })
            return Bridge.action(id, 1000 + key).also { assertTrue("未响应 $key", it > 0) }
        }
        fun type(s: String) { Bridge.edit(id, s, s.length, s.length, -1, -1) }
        try {
            repeat(5) { Bridge.action(0, -9) }
            click(27)
            val name = "手柄验证" + System.nanoTime()
            type(name)
            click(29)
            click(draw().first { it.label == name && it.id in 2000..2999 }.id)
            click(45)
            click(80)
            if (draw().none { it.id == 3 }) click(75)
            type("手柄输入")
            click(draw().first { it.label == "手柄输入" && it.id in 1000..1241 }.id)
            val button = draw().first { it.label == "配置手柄" }.id
            click(button)
            assertEquals(1, Bridge.gamepad(id, ""))
            val devices = """{"devices":[{"id":3,"name":"测试设备","descriptor":"pad3","keys":[96],"ranges":[[17,0,1,0]]}]}"""
            assertEquals(5, Bridge.gamepad(id, devices))
            click(4128)
            click(4130)
            assertEquals(2, Bridge.gamepad(id, ""))
            assertEquals(2, Bridge.gamepad(id, """{"id":3,"code":66,"down":true,"repeat":0}"""))
            assertEquals(13, Bridge.gamepad(id, """{"id":3,"code":96,"down":true,"repeat":0}"""))
            assertTrue(draw().first { it.id == 4100 }.selected)
            click(4131)
            assertEquals(14, Bridge.gamepad(id, """{"id":3,"axes":[[17,0.8]]}"""))
            click(4131)
            click(4126)
            assertEquals(21, click(4133))
            type("99")
            click(4129)
            assertEquals(1, Bridge.gamepad(id, ""))
            click(4133)
            type("650")
            click(4129)
            assertEquals(0, Bridge.gamepad(id, ""))
            click(button)
            assertTrue(draw().first { it.id == 4126 }.selected)
            assertTrue(draw().first { it.id == 4128 }.selected)
            click(4133)
            assertEquals("650", Bridge.snapshot(id, 1))
            click(55)
        } finally {
            repeat(5) { Bridge.action(0, -9) }
            Bridge.release(id)
            reader.close()
        }
    }
}
