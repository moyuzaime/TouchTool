package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** 使用独立输出验证真实命中编号和编辑结果，不拍摄手机桌面、应用目录或系统授权对话框。 */
class FieldDeviceTest {
    @get:org.junit.Rule val foreground = ForegroundRenderRule()

    @Test(timeout = 20000) fun controls() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val reader=ImageReader.newInstance(864,1728,PixelFormat.RGBA_8888,3)
        Bridge.resources=ctx.resources
        val id=Bridge.attach(1,0,0)
        var serial=0
        fun frame(name:String=""):Map<Int,String>{
            reader.acquireLatestImage()?.close()
            assertTrue(Bridge.draw(id,reader.surface,864,1728,2f,1f,0,0)>0)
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
        fun type(value:String){ Bridge.edit(id,value,value.length,value.length,-1,-1) }
        fun pin(n:Int)=0x10000000+serial*131072+64+8*n+1
        fun add(code:Int,label:String){
            click(45);click(80);click(75);type(label);click(code)
        }
        fun remove(){
            val key=10004+serial*64
            click(key);click(key);serial++
        }
        try{
            repeat(5){Bridge.action(0,-9)}
            click(27);type("专用控件");click(29)
            click(frame().entries.first{it.key in 2000..2999&&it.value=="专用控件"}.key)
            add(1025,"手柄输入")
            click(frame().entries.first{it.value=="配置手柄"}.key)
            frame("rust-pad")
            Bridge.action(0,-9);remove()
            add(1039,"脚本")
            assertEquals(14,click(pin(2)));click(92)
            assertEquals(35,click(93))
            val request=JSONObject(Bridge.snapshot(id,35))
            val result=ScriptPreviewBridge.evaluate(request.toString())
            assertTrue("脚本示例执行失败",result.contains("返回值：1"))
            assertEquals(1,Bridge.fieldResult(request.put("result",result).toString()))
            frame("rust-script")
            click(56);remove()
            add(1145,"查找控件")
            click(pin(5));click(611);click(pin(30))
            click(91);click(1001);type("确定|保存")
            click(91);click(1003);click(605)
            frame("rust-conditions")
            click(56);click(pin(30));assertTrue(frame().containsKey(1003));click(55)
            remove()
            add(1134,"JSON解析")
            assertEquals(33,click(pin(0)))
            val file=JSONObject(Bridge.snapshot(id,33)).put("value","{\"a\":1}")
            assertEquals(16,Bridge.fieldResult(file.toString()))
            assertEquals(0,Bridge.fieldResult(file.toString()))
            remove()
            add(1122,"数学公式")
            val entry=pin(0)
            frame()
            val box=Bridge.snapshot(id,0).lineSequence().first{it.startsWith("$entry\t")}.split('\t')
            val x=box[1].toFloat()+box[3].toFloat()/2f
            val y=box[2].toFloat()+box[4].toFloat()/2f
            Bridge.action(id,0,x,y)
            assertTrue(Bridge.action(id,80,x,y)>0)
            Bridge.action(id,1,x,y)
            click(9099)
            frame("rust-functions")
            click(9100)
            Bridge.action(0,-9)
            click(pin(0));type("a + b * a");click(56)
            assertTrue(frame("rust-expression").containsKey(pin(3)))
            click(46);assertFalse(frame().containsKey(pin(3)))
            remove()
            add(1147,"获取控件信息")
            click(pin(1));click(600);click(601)
            frame("rust-multi")
            click(94);click(50)
            remove()
            add(1058,"打开应用")
            val picker=frame().entries.first{it.value=="选择应用"}.key
            assertEquals(85,click(picker))
            val latch=java.util.concurrent.CountDownLatch(1)
            AppPickerBridge.load(ctx,Bridge.snapshot(id,85)){data->
                Bridge.appData(id,data)
                latch.countDown()
            }
            assertTrue(latch.await(45,java.util.concurrent.TimeUnit.SECONDS))
            type("com.android.settings")
            click(110)
            val shown=frame().filterKeys{it>=1000 && it%2==0}
            // 保证截图只展示公开的系统设置应用。
            if(shown.size==1 && shown.values.first().endsWith(" com.android.settings"))frame("rust-apps")
            click(50);remove()
            add(1191,"新建列表")
            click(10026+serial*64)
            assertTrue(frame("rust-list-type").containsKey(4000))
            click(4000)
            remove()
            add(1208,"新建字典")
            click(10027+serial*64)
            assertTrue(frame("rust-map-type").containsKey(4000))
            click(4000)
            frame("rust-map")
            remove()
            add(1017,"外部调用")
            assertEquals(88,click(pin(6)))
            frame("rust-icons")
            Bridge.action(0,-9)
        }finally{
            repeat(5){Bridge.action(0,-9)}
            Bridge.release(id);reader.close()
        }
    }
}
