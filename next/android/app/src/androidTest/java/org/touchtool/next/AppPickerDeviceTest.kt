package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import org.json.JSONObject
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 仅在独立 Surface 验证系统设置应用；不输出目录、界面快照或包清单。 */
class AppPickerDeviceTest {
    private data class Node(val id: Int, val checked: Boolean, val title: String)

    // 用真实系统图标逐像素校验 RGBA 预乘通道，并覆盖非四字节对齐的文字掩码。
    @Test fun iconPixels() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        AppPickerBridge.init(ctx)
        Bridge.resources = ctx.resources
        val w = 47
        val h = 45
        val source = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val icon = AppPickerBridge.icon(ctx.packageName)
        icon.setBounds(0, 0, w, h)
        icon.draw(Canvas(source))
        val bytes = Bridge.glyphs("app:" + ctx.packageName, w, h, -24)
        assertEquals(w * h * 4, bytes.size)
        for (y in 0 until h) for (x in 0 until w) {
            val pixel = source.getPixel(x, y)
            val alpha = Color.alpha(pixel)
            val i = 4 * (y * w + x)
            assertEquals(alpha, bytes[i+3].toInt() and 255)
            for (channel in 0..2) {
                val value = (pixel ushr (16 - 8 * channel)) and 255
                val expect = (value * alpha + 127) / 255
                assertTrue(kotlin.math.abs(expect - (bytes[i+channel].toInt() and 255)) <= 1)
            }
        }
        source.recycle()
        assertEquals(w * h, Bridge.glyphs("app:文本", w, h, 14).size)
        assertEquals(w * h, Bridge.glyphs("apps", w, h, -24).size)
        assertEquals(w * h * 4, Bridge.glyphs("photo:missing", w, h, -24).size)
    }

    @Test fun systemAppAndActivities() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        Bridge.resources = ctx.resources
        AppPickerBridge.init(ctx)
        val reader = ImageReader.newInstance(864, 1728, PixelFormat.RGBA_8888, 3)
        val worker = HandlerThread("AppPickerCapture").apply { start() }
        reader.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, Handler(worker.looper))
        val id = Bridge.attach(1, 0, 0)
        val settings = ctx.packageManager.resolveActivity(Intent(Settings.ACTION_SETTINGS), PackageManager.MATCH_SYSTEM_ONLY)
            ?.activityInfo?.packageName?.takeIf { it != "android" } ?: "com.android.settings"

        fun render(): List<Node> {
            assertTrue("未绘制应用选择器", Bridge.draw(id, reader.surface, 864, 1728, 2f, 1f, 0, 0) > 0)
            return Bridge.snapshot(id, 0).lineSequence().drop(1).map {
                val fields = it.split('\t', limit = 7)
                Node(fields[0].toInt(), fields[5].toBoolean(), fields[6])
            }.toList()
        }
        fun click(node: Int): Int {
            val code = Bridge.action(id, 1000 + node)
            assertTrue("未响应节点 $node", code > 0)
            return code
        }
        fun type(text: String) {
            Bridge.edit(id, text, text.length, text.length, -1, -1)
        }
        // 和 RustView 使用同一个目录桥，等待后台查询和主线程的 JNI 回填完成。
        fun load(node: Int) {
            assertEquals(85, click(node))
            val latch = CountDownLatch(1)
            var result = 0
            val request = Bridge.snapshot(id, 85)
            val applications = JSONObject(request).getString("pkg").isEmpty()
            var found = false
            var selectable = false
            AppPickerBridge.load(ctx, request) {
                try {
                    val rows = JSONObject(it).getJSONArray("rows")
                    if (applications) for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        if (row.optString("name") != settings) continue
                        found = true
                        selectable = row.optBoolean("activities")
                    } else found = rows.length() > 0
                    result = Bridge.appData(id, it)
                } finally {
                    latch.countDown()
                }
            }
            assertTrue("应用目录加载超时", latch.await(45, TimeUnit.SECONDS))
            assertEquals("应用目录请求未回填", 1, result)
            assertTrue(if (applications) "系统设置不在可见应用目录中" else "系统设置活动列表为空", found)
            if (applications) assertTrue("系统设置没有活动入口", selectable)
        }
        fun settingsRow(): Node = render().firstOrNull {
            it.id >= 1000 && it.id % 2 == 0 && it.title.endsWith(" " + settings)
        } ?: error("目录已回填，但 Rust 搜索结果未包含系统设置")
        fun addCard(label: String, code: Int) {
            render()
            click(45)
            if (render().none { it.id == 80 }) fail("未打开卡片选择器")
            click(80)
            if (render().none { it.id == 3 }) click(75)
            type(label)
            assertTrue("未找到目标预设", render().any { it.id == code && it.title == label })
            click(code)
        }
        fun openAndSearch() {
            val button = render().first { it.title == "选择应用" }
            load(button.id)
            // 输入系统包名后再渲染，避免将其他应用的标签或图标写入测试产物。
            type(settings)
            val filtered = render()
            assertFalse("默认未排除系统应用", filtered.any { it.title.endsWith(" " + settings) })
            assertFalse(filtered.first { it.id == 110 }.checked)
            assertEquals(86, click(3))
            click(110)
            assertTrue(render().first { it.id == 110 }.checked)
        }
        try {
            repeat(5) { Bridge.action(0, -9) }
            render()
            click(27)
            val name = "应用选择器验证" + System.nanoTime()
            type(name)
            render()
            click(29)
            click(render().first { it.title == name && it.id in 2000..2999 }.id)

            addCard("打开应用", 1058)
            openAndSearch()
            val app = settingsRow()
            assertFalse(app.checked)
            click(app.id)
            assertTrue(settingsRow().checked)
            click(app.id)
            assertFalse(settingsRow().checked)
            load(app.id + 1)
            assertTrue(render().any { it.title == "选择活动" })
            click(1000)
            assertTrue(render().first { it.id == 1000 }.checked)
            click(50)
            assertEquals(settings, Bridge.snapshot(id, 1))
            assertFalse("取消活动选择不应修改针脚", settingsRow().checked)
            load(app.id + 1)
            render()
            click(1000)
            render()
            click(112)
            assertTrue(settingsRow().checked)
            click(50)
            val selected = render().first { it.title == "移除 $settings" }
            click(selected.id)
            assertFalse(render().any { it.title == "移除 $settings" })
            click(46)
            assertTrue(render().any { it.title == "移除 $settings" })
            // 清除首卡后验证默认通用项、多选活动和排除项。
            repeat(3) { click(46); render() }
            if (render().any { it.title == "选择应用" }) {
                click(46)
                render()
            }
            addCard("进应用或界面时执行", 1001)
            assertTrue(render().any { it.title == "移除 top.bogey.common" })
            openAndSearch()
            load(settingsRow().id + 1)
            val rows = render().filter { it.id >= 1000 }
            assertTrue("系统设置活动不足两项", rows.size >= 2)
            click(rows[0].id)
            render()
            click(rows[1].id)
            assertTrue(render().filter { it.id == rows[0].id || it.id == rows[1].id }.all { it.checked })
            click(112)
            assertTrue(settingsRow().checked)
            assertTrue(render().any { it.title == "选择应用活动，已选 2 项" })
            click(50)
            val final = render()
            assertTrue(final.any { it.title == "移除 top.bogey.common" })
            assertTrue(final.any { it.title == "移除 $settings" })
        } finally {
            repeat(5) { Bridge.action(0, -9) }
            Bridge.release(id)
            reader.close()
            worker.quitSafely()
        }
    }
}
