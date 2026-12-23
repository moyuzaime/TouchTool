package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 仅用合成帧，分别在条带搜索和主线程交付时取消。 */
class RecognitionCancelDeviceTest {
    @Test fun noLateHitsAfterStop() {
        System.loadLibrary("touch_core")
        val frame=Bitmap.createBitmap(512,384,Bitmap.Config.ARGB_8888)
        val image=Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888)
        val settings=JSONObject().put("相似度","95").put("识别方式","标准识别").put("限制自研算子单线程","true")
        fun run(stop:()->Boolean={false}):JSONObject{
            val cfg=JSONObject().put("params",settings).put("type","FIND_IMAGE")
                .put("kind","PinImage").put("rect",JSONArray("[0,0,512,384]"))
            val latch=CountDownLatch(1)
            var reply=JSONObject()
            RecognitionBridge.run(cfg,frame,image,null,stop){reply=it;latch.countDown()}
            assertTrue(latch.await(10,TimeUnit.SECONDS))
            return reply
        }
        fun cancelled(reply:JSONObject){
            assertEquals("取消",reply.optString("error"))
            assertEquals(0,reply.getJSONArray("hits").length())
            assertFalse(reply.has("bench") || reply.has("timings"))
        }
        try {
            frame.eraseColor(Color.BLACK)
            image.eraseColor(Color.WHITE)
            RecognitionBridge.trim()
            assertEquals(0,run().getJSONArray("hits").length())
            Canvas(frame).drawBitmap(image,496f,368f,null)
            val before=RecognitionBridge.cacheMetrics()
            val calls=AtomicInteger()
            // 只有正式进入 SSD 并处理过首带，才发一次停止脉冲。
            cancelled(run { RecognitionBridge.cacheMetrics()[4]>before[4] && calls.incrementAndGet()==3 })
            assertEquals(3,calls.get())
            assertEquals(before[5],RecognitionBridge.cacheMetrics()[5])
            cancelled(run { Looper.myLooper()===Looper.getMainLooper() })
            val next=run()
            assertFalse(next.toString(),next.has("error"))
            assertEquals("[496,368,512,384,100,100]",next.getJSONArray("hits").getJSONArray(0).toString())
        } finally {
            RecognitionBridge.trim()
            frame.recycle()
            image.recycle()
        }
    }
}
