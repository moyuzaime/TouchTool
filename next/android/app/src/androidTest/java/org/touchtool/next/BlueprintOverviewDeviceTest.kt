package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.SystemClock
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 使用真实的动作模板、菜单点击和图形后端，只操作隔离测试目录。 */
class BlueprintOverviewDeviceTest {
    @get:Rule val foreground = ForegroundRenderRule()

    private fun grid(source:String):String {
        val templates = JSONArray(Bridge.task(9,"0"))
        val template = (0 until templates.length()).map { templates.getJSONObject(it) }
            .first { it.getString("type") == "SEND_TOAST" }.toString()
        val actions = JSONArray()
        repeat(99) { i ->
            val a = JSONObject(template).put("id",i.toString())
            a.getJSONObject("pos").put("x",(i%9-4)*32).put("y",(i/9-5)*30)
            val pins = a.getJSONArray("pins")
            for (j in 0 until pins.length()) pins.getJSONObject(j).put("id","$i:$j")
            pins.getJSONObject(2).put("value","步骤" + (i+1))
            if (i>=9) pins.getJSONObject(0).getJSONObject("links").put("${i-9}:1",(i-9).toString())
            if (i<90) pins.getJSONObject(1).getJSONObject("links").put("${i+9}:0",(i+9).toString())
            actions.put(a)
        }
        return JSONObject(source).put("title","整图总览").put("actions",actions).toString()
    }

    @Test fun overviewFocusAndCapture() {
        assertTrue(requireNotNull(TaskStore.isolated).name.startsWith("tasks-test-"))
        val dir = File(foreground.activity.getExternalFilesDir(null),"p0").apply { mkdirs() }
        val reader = ImageReader.newInstance(864,1728,PixelFormat.RGBA_8888,3)
        val id = Bridge.attach(1,0,0)
        fun render(name:String?=null):Set<Int> {
            assertTrue(Bridge.draw(id,reader.surface,864,1728,2f,1f,0,0)>0)
            var frame = reader.acquireLatestImage()
            val until = SystemClock.elapsedRealtime()+2000
            while (frame == null && SystemClock.elapsedRealtime()<until) {
                SystemClock.sleep(10)
                frame = reader.acquireLatestImage()
            }
            requireNotNull(frame).use { image ->
                if (name!=null) {
                    val plane = image.planes[0]
                    val raw = Bitmap.createBitmap(plane.rowStride/plane.pixelStride,image.height,Bitmap.Config.ARGB_8888)
                    raw.copyPixelsFromBuffer(plane.buffer)
                    val bitmap = Bitmap.createBitmap(raw,0,0,image.width,image.height)
                    File(dir,"rust-blueprint-$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
                    if (raw !== bitmap) raw.recycle()
                    bitmap.recycle()
                }
            }
            return Bridge.snapshot(id,0).lineSequence().drop(1).mapNotNull { it.substringBefore(9.toChar()).toIntOrNull() }.toSet()
        }
        var original:String? = null
        try {
            repeat(4) { Bridge.action(0,-9) }
            // 前一项可能停在未分类，先用真实分组入口切回示例所在组。
            assertTrue(25 in render())
            assertTrue(Bridge.action(id,1025)>0)
            assertTrue(2000 in render())
            assertTrue(Bridge.action(id,3000)>0)
            assertTrue(41 in render())
            val source = Bridge.task(3)
            original = source
            assertEquals("",Bridge.task(4,grid(source)))
            render()
            assertTrue(Bridge.action(id,1041)>0)
            assertTrue(42 in render())
            assertTrue(Bridge.action(id,1042)>0)
            val body = 10000+49*64
            assertFalse(body in render("overview"))
            Bridge.action(id,0,216f,428f)
            Bridge.action(id,1,216f,428f)
            assertTrue(body in render("focus"))
            assertTrue(Bridge.action(id,1041)>0)
            assertTrue(8002 in render())
            assertEquals(101,Bridge.action(id,9002))
            val file = File(dir,"rust-blueprint-capture.png")
            val (w,h) = BlueprintCapture.write(file,Bridge.snapshot(id,119),1f,512)
            assertTrue(w>3000 && h>3500)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds=true }
            BitmapFactory.decodeFile(file.path,bounds)
            assertEquals(w,bounds.outWidth)
            assertEquals(h,bounds.outHeight)
        } finally {
            try {
                original?.let { assertEquals("",Bridge.task(4,it)) }
                repeat(4) { Bridge.action(0,-9) }
                assertTrue(TaskStore.flush())
            } finally {
                Bridge.release(id)
                reader.close()
            }
        }
    }

    // 逐带与一次绘制的像素一致，最后一个不足整带的区间也保留。
    @Test fun bandBoundaries() {
        val dir = requireNotNull(TaskStore.isolated)
        val scene = """[64,79,16777215,[[3,5,55,69,8,255,0,""],[1,29,62,22,0,16777215,15,"测试"]]]"""
        fun image(limit:Int):Bitmap {
            val file = File(dir,"bands-$limit.png")
            BlueprintCapture.write(file,scene,1f,limit)
            return requireNotNull(BitmapFactory.decodeFile(file.path))
        }
        val full = image(79)
        val tiled = image(17)
        try { assertTrue(full.sameAs(tiled)) } finally { full.recycle(); tiled.recycle() }
    }
}
