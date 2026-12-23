package org.touchtool.next

import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 两个常量输出 TFLite 测试图只在测试包内。检测图中心 5×5，识别序列为 甲、空白、乙。 */
class OcrPipelineDeviceTest {
    @Test fun packAndConfidence() {
        System.loadLibrary("touch_core")
        val inst=InstrumentationRegistry.getInstrumentation()
        val host=inst.targetContext
        val temp=File(host.cacheDir,"ocr-${System.nanoTime()}")
        val local=object:ContextWrapper(host){ override fun getFilesDir()=temp }
        val model=File(temp,"model/fixture")
        val image=Bitmap.createBitmap(120,120,Bitmap.Config.ARGB_8888)
        try {
            check(model.mkdirs())
            File(model,"metadata.json").writeText("""{"name":"测试模型","type":"OCR","labels":["甲","乙"],"detConfig":{"modelName":"det"},"recConfigs":[{"modelName":"rec"}]}""")
            for(file in listOf("det.tflite","rec.tflite")) {
                inst.context.assets.open(file).use { input ->
                    File(model,file).outputStream().use { input.copyTo(it) }
                }
            }
            OcrBridge.init(local)
            assertEquals(listOf("测试模型"),OcrBridge.models())
            fun read(threshold:Int):JSONArray {
                val done=CountDownLatch(1)
                var rows=JSONArray()
                OcrBridge.recognize(image,"测试模型",threshold){rows=it;done.countDown()}
                assertTrue(done.await(6,TimeUnit.SECONDS))
                return rows
            }
            val row=read(80).getJSONObject(0)
            assertEquals("甲乙",row.getString("text"))
            assertEquals(80,row.getInt("confidence"))
            assertEquals(15,row.getInt("left"))
            assertEquals(0,read(81).length())
        } finally {
            image.recycle()
            OcrBridge.init(host)
            temp.deleteRecursively()
        }
    }
}
