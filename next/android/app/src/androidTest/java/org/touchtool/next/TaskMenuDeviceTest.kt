package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** 用真实 Rust 场景验证任务菜单入口和草稿，截图仅采集内置示例任务。 */
class TaskMenuDeviceTest {
    @get:org.junit.Rule val foreground = ForegroundRenderRule()

    @Test(timeout = 20000) fun taskMenu() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val reader=ImageReader.newInstance(864,1728,PixelFormat.RGBA_8888,3)
        Bridge.resources=ctx.resources
        val id=Bridge.attach(1,0,0)
        var dark=0
        fun frame(name:String=""):Map<Int,String>{
            reader.acquireLatestImage()?.close()
            assertTrue(Bridge.draw(id,reader.surface,864,1728,2f,1f,dark,0)>0)
            var image=reader.acquireLatestImage()
            for (n in 1..80){
                if(image!=null)break
                SystemClock.sleep(5)
                image=reader.acquireLatestImage()
            }
            requireNotNull(image).use { pic->
                if(name.isNotEmpty()){
                    val plane=pic.planes[0]
                    val buffer=Bitmap.createBitmap(plane.rowStride/plane.pixelStride,pic.height,Bitmap.Config.ARGB_8888)
                    buffer.copyPixelsFromBuffer(plane.buffer)
                    val cropped=Bitmap.createBitmap(buffer,0,0,pic.width,pic.height)
                    val dir=File(ctx.getExternalFilesDir(null),"p0").apply{mkdirs()}
                    File(dir,"$name.png").outputStream().use{cropped.compress(Bitmap.CompressFormat.PNG,100,it)}
                    cropped.recycle()
                    if(cropped!==buffer)buffer.recycle()
                }
            }
            return Bridge.snapshot(id,0).lineSequence().drop(1).associate {
                val row=it.split('\t',limit=7)
                row[0].toInt() to row[6]
            }
        }
        fun click(key:Int):Int{
            assertTrue("缺少节点 $key",frame().containsKey(key))
            return Bridge.action(id,1000+key).also{assertTrue("未响应 $key",it>0)}
        }

        // 测试不保存屏幕草稿，也不调用启动、删除、分享等系统操作。
        try {
            repeat(6){ Bridge.action(0,-9) }
            click(25)
            val sample=frame().entries.firstOrNull{it.key in 2000..2999 && it.value=="计时示例"}
            assertNotNull(sample)
            click(requireNotNull(sample).key)
            assertEquals(104,click(41))
            assertTrue(Bridge.task(6).contains("refresh"))
            Bridge.task(7,"""{"screens":[],"global":"主屏","width":1080,"height":2400}""")
            val rows=frame("rust-task-menu")
            assertEquals("适应整图",rows[42])
            assertEquals("记录日志细节",rows[8006])
            click(8005)
            frame("rust-task-display")
            click(8102)
            frame("rust-task-auto")
            click(8107)
            frame("rust-task-profiles")
            click(8205)
            frame("rust-task-custom")
            Bridge.action(0,-9)
            click(8108)
            frame("rust-task-life")
            click(8203)
            frame("rust-task-minutes")
            Bridge.action(0,-9)
            click(8103)
            frame("rust-task-screen-editor")
            Bridge.action(0,-9)
            click(8104)
            frame("rust-task-screen-manager")
            // 模拟系统屏幕清单，不创建真实屏幕，不绑定或执行用户任务。
            Bridge.task(7,"""{"screens":[{"id":"s1","name":"虚拟屏 1","running":true,"state":"已启动","profile":"","autoStart":true,"flags":-1,"activityKeep":-1}],"width":1080,"height":2400,"apps":[{"id":"s1","name":"示例应用","pkg":"example.app","task":33,"top":true}],"globalMode":1,"global":"主屏"}""")
            click(200000)
            frame("rust-screen-apps")
            click(400000)
            frame("rust-screen-app-menu")
            Bridge.action(0,-9)
            click(8501)
            frame("rust-screen-tasks")
            click(8502)
            frame("rust-screen-config")
            Bridge.action(0,-9)
            click(8503)
            frame("rust-screen-global")
            Bridge.action(0,-9)
            Bridge.action(0,-9)
            dark=1
            click(41)
            frame("rust-task-menu-dark")
            click(8004)
            val cards=frame("rust-task-card-code")
            assertTrue(cards.containsKey(200000))
            assertEquals(102,click(200000))
            assertTrue(Bridge.task(5).isNotEmpty())
            dark=0
            click(41)
            click(8001)
            frame("rust-task-log")
            click(8300)
            frame("rust-task-log-folded")
            click(8300)
            val floating=Bridge.task(20,"""{"op":"show","w":320,"h":400}""")
            assertTrue(floating.contains("切换日志任务"))
            assertTrue(Bridge.task(20,"""{"op":"click","hit":8300,"w":320,"h":400}""").contains("icon_note_stack"))
            assertTrue(frame().containsKey(41))
        } finally {
            Bridge.task(20,"""{"op":"close"}""")
            repeat(6){Bridge.action(0,-9)}
            Bridge.release(id)
            reader.close()
        }
    }
}
