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

    @Test fun letterboxLineWarpAndReadingOrder(){
        System.loadLibrary("touch_core")
        val image=Bitmap.createBitmap(2,2,Bitmap.Config.ARGB_8888)
        try{
            image.setPixel(0,0,android.graphics.Color.RED)
            image.setPixel(1,0,android.graphics.Color.GREEN)
            image.setPixel(0,1,android.graphics.Color.BLUE)
            image.setPixel(1,1,android.graphics.Color.WHITE)
            val frame=OcrBridge.letterBox(image,4,9)
            assertEquals(2f,frame.scale,0f)
            assertEquals(2.5f,frame.y,0f)
            assertEquals(android.graphics.Color.rgb(114,114,114),frame.pixels.first())
            val crop=OcrBridge.rectify(image,floatArrayOf(-1f,0f,1f,0f,1f,1f,-1f,1f),5,6)
            assertArrayEquals(intArrayOf(0xff0000,0xff0000,0xff0000,0x808000,0x00ff00,0),crop.copyOfRange(0,6))
            assertEquals(0xffffff,crop[47*6+4])
            assertEquals(0,crop.last())
            fun box(x:Float,y:Float)=floatArrayOf(x,y,x+5,y,x+5,y+10,x,y+10)
            val lines=OcrBridge.ordered(box(10f,35f)+box(40f,0f)+box(5f,12f))
            assertEquals(listOf(5f,40f,10f),lines.map {it[0]})
        }finally{image.recycle()}
    }

    @Test fun recognitionOutputRanksAndStepFallback(){
        System.loadLibrary("touch_core")
        val logits=floatArrayOf(0f,.8f,0f, 0f,.9f,0f, 1f,0f,0f, 0f,.6f,0f, 0f,0f,1f)
        for(shape in listOf(intArrayOf(1,5,3),intArrayOf(5,3),intArrayOf(1,-1,3))){
            assertArrayEquals(intArrayOf(800000,0,0,1),OcrBridge.decodeOutput(logits,shape,40))
        }
        assertTrue(OcrBridge.decodeOutput(logits,intArrayOf(6,3),40).isEmpty())
    }
}
