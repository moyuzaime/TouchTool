package org.touchtool.next

import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** 使用真实 Release 选择器、输入桥和图形后端遍历预设，避免向产品包添加测试入口。 */
class CatalogDeviceTest {
    @get:org.junit.Rule val foreground = ForegroundRenderRule()

    @Test(timeout = 20000) fun presets() {
        val inst=InstrumentationRegistry.getInstrumentation()
        Bridge.resources=inst.targetContext.resources
        val cases=inst.context.assets.open("presets.tsv").bufferedReader().use { it.readLines() }
        assertEquals(238,cases.size)
        val reader=ImageReader.newInstance(864,1728,PixelFormat.RGBA_8888,3)
        val worker=HandlerThread("CatalogCapture").apply{start()}
        reader.setOnImageAvailableListener({it.acquireLatestImage()?.close()},Handler(worker.looper))
        val id=Bridge.attach(1,0,0)
        var dark=0
        fun render():Map<Int,String>{
            assertTrue("未绘制",Bridge.draw(id,reader.surface,864,1728,2f,1f,dark,0)>0)
            return Bridge.snapshot(id,0).lineSequence().drop(1).associate{
                val parts=it.split('\t')
                parts.first().toInt() to parts.last()
            }
        }
        fun click(node:Int) {
            assertTrue("控件不存在 $node",Bridge.action(id,1000+node)!=0)
        }
        fun type(text:String) { Bridge.edit(id,text,text.length,text.length,-1,-1) }
        try {
            repeat(3){Bridge.action(0,-9)}
            render()
            click(27)
            type("蓝图遍历")
            render()
            click(29)
            val task=render().entries.first{it.value=="蓝图遍历" && it.key in 2000..2999}
            click(task.key)
            render()
            cases.forEachIndexed { serial,line ->
                val (hit,name,code)=line.split('\t')
                dark=serial%2
                click(45)
                render()
                click(75)
                type(name)
                val choices=render()
                assertEquals(code,name,choices[hit.toInt()])
                click(hit.toInt())
                val body=10000+serial*64
                assertEquals(code,name,render()[body])
                click(46)
                assertFalse(code,render().containsKey(body))
                if(serial%40==39)Log.i("TouchP0","selector ${serial+1}/238")
            }
            Log.i("TouchP0","238 presets searched, added, rendered and undone")
            // 两个对象入口分别创建新对象，再从选择器加入对应卡片。
            for ((offset,tab) in listOf(81,82).withIndex()){
                val name=if(tab==81)"子任务测试" else "变量测试"
                for(node in listOf(45,tab,500,76)){ click(node); render() }
                type(name)
                render()
                click(78)
                assertTrue("未列出 $name",render().getValue(2000).contains(name))
                click(2000)
                val body=10000+(cases.size+offset)*64
                assertTrue("没有加入 $name",render().getValue(body).contains(name))
                click(46)
                assertFalse(render().containsKey(body))
            }
            Log.i("TouchP0","task and variable created, inserted and undone")
        } finally {
            repeat(3){Bridge.action(0,-9)}
            Bridge.release(id)
            reader.close()
            worker.quitSafely()
        }
    }
}
