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
class ModelStoreDeviceTest {
    @get:org.junit.Rule val foreground = ForegroundRenderRule()

    @Test(timeout = 20000) fun importEditAndDelete() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val reader=ImageReader.newInstance(864,1728,PixelFormat.RGBA_8888,3)
        val wide=ImageReader.newInstance(1728,864,PixelFormat.RGBA_8888,3)
        Bridge.resources=ctx.resources
        val id=Bridge.attach(1,0,0)
        // 每个窗口独立持有自己的 ANativeWindow，横竖屏不能复用输出句柄。
        val landscape=Bridge.attach(1,0,0)
        fun frame(name:String="",dark:Int=0,output:ImageReader=reader):Map<Int,String>{
            val window=if(output===wide)landscape else id
            output.acquireLatestImage()?.close()
            assertTrue(Bridge.draw(window,output.surface,output.width,output.height,2f,1f,dark,0)>0)
            var image=output.acquireLatestImage()
            for (n in 1..80){
                if(image!=null)break
                SystemClock.sleep(5)
                image=output.acquireLatestImage()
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
            return Bridge.snapshot(window,0).lineSequence().drop(1).associate {
                val row=it.split('\t',limit=7)
                row[0].toInt() to row[6]
            }
        }
        fun click(key:Int):Int{
            assertTrue("缺少节点 $key",frame().containsKey(key))
            return Bridge.action(id,1000+key).also{assertTrue("未响应 $key",it>0)}
        }
        fun type(value:String){ Bridge.edit(id,value,value.length,value.length,-1,-1) }
        val temp=File(ctx.cacheDir,"models-"+System.nanoTime())
        val local=object:android.content.ContextWrapper(ctx){override fun getFilesDir()=temp}
        val store=ModelStore(local)
        fun archive(meta:String,file:String="metadata.json"):java.io.InputStream {
            val bytes=java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(bytes).use { zip->
                for(name in listOf("det.tflite","rec.tflite")){
                    zip.putNextEntry(java.util.zip.ZipEntry(name))
                    InstrumentationRegistry.getInstrumentation().context.assets.open(name).use{it.copyTo(zip)}
                    zip.closeEntry()
                }
                zip.putNextEntry(java.util.zip.ZipEntry(file))
                zip.write(meta.toByteArray())
                zip.closeEntry()
            }
            return bytes.toByteArray().inputStream()
        }
        fun request()=JSONObject(Bridge.snapshot(id,91))
        fun reload(){assertEquals(1,Bridge.modelResult(store.list()))}
        val ocr="""{"id":"ocr","type":"OCR","name":"中文文字识别","description":"识别图片中的中文和数字","labels":["甲","乙"],"detConfig":{"modelName":"det"},"recConfigs":[{"modelName":"rec"}]}"""
        try{
            repeat(5){Bridge.action(0,-9)}
            frame()
            assertEquals(91,Bridge.action(id,-11))
            assertEquals("list",request().getString("op"))
            Bridge.action(0,-9)
            click(22)
            if(!frame().containsKey(98))click(97)
            frame("rust-trace")
            assertTrue(frame("",1,wide).containsKey(98))
            click(97)
            click(21)
            frame("rust-tools")
            assertEquals(93,click(96))
            assertEquals(91,click(95))
            assertEquals("list",request().getString("op"))
            reload()
            frame("rust-model-empty")
            assertEquals(91,click(96))
            assertEquals("import",request().getString("op"))
            store.install(archive(ocr))
            val original=store.list()
            assertTrue(runCatching{store.install(archive(ocr,"../metadata.json"))}.isFailure)
            assertTrue(runCatching{store.install(archive(ocr.replace("rec\"","missing\"")))}.isFailure)
            assertTrue(runCatching{store.delete("..")}.isFailure)
            assertEquals(original,store.list())
            assertFalse(File(temp,"metadata.json").exists())
            store.install(archive(ocr))
            OcrBridge.init(local)
            assertEquals(listOf("中文文字识别"),OcrBridge.models())
            reload()
            assertEquals(92,click(1001))
            frame("rust-model-delete")
            SystemClock.sleep(2100)
            assertEquals(92,click(1001))
            store.install(archive("""{"id":"yolo","type":"YOLO","name":"物体识别","labels":["书","笔"],"modelConfig":{"modelName":"det"}}"""))
            reload()
            frame("rust-model")
            click(1000)
            frame("rust-model-params")
            frame("rust-model-dark",1)
            assertTrue(frame("rust-model-wide",0,wide).containsKey(51))
            assertTrue(frame("",1,wide).containsKey(51))
            // 不合法的阈值、框置信度和外扩比例必须整体拒绝，取消后恢复原值。
            for ((i, value) in listOf("0","1.1","11").withIndex()) {
                assertEquals(22,click(120+i))
                type(value)
            }
            frame("rust-model-invalid")
            assertEquals(16,click(51))
            assertFalse(frame().containsKey(57))
            click(1000)
            assertEquals(16,click(57))
            click(1000)
            assertEquals(22,click(120))
            assertEquals("0.1",Bridge.snapshot(id,1))
            type("0.45")
            assertEquals(91,click(51))
            val save=request()
            assertEquals("save",save.getString("op"))
            store.save(save)
            assertTrue(runCatching {store.save(save.put("detThreshold",0.8).put("boxScore",0))}.isFailure)
            assertEquals(0.45,JSONObject(ModelStore(local).list()).getJSONArray("models").getJSONObject(0).getDouble("detThreshold"),0.0001)
            reload()
            click(1002)
            frame("rust-model-labels")
            assertEquals(91,click(1001))
            assertEquals("笔",request().getString("text"))
            if(!frame().containsKey(1003))Bridge.action(0,-9)
            assertEquals(92,click(1001))
            assertEquals(91,click(1001))
            assertEquals("delete",request().getString("op"))
            store.delete(request().getString("id"))
            OcrBridge.init(local)
            assertTrue(OcrBridge.models().isEmpty())
        } finally {
            repeat(5){Bridge.action(0,-9)}
            Bridge.release(landscape)
            Bridge.release(id)
            reader.close()
            wide.close()
            OcrBridge.init(ctx)
            temp.deleteRecursively()
        }
    }
}
