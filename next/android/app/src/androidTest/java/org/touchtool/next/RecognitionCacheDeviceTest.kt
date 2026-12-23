package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 合成像素验证模板复用、原始 OpenCV 对照、清理与 ARM64 向量路径。 */
class RecognitionCacheDeviceTest {
    @Test fun reuseAndInvalidate(){
        System.loadLibrary("touch_core")
        val frame=Bitmap.createBitmap(128,96,Bitmap.Config.ARGB_8888)
        val image=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888)
        val p=JSONObject().put("相似度","95").put("识别方式","标准识别")
        fun run():JSONArray {
            val cfg=JSONObject().put("params",p).put("type","FIND_IMAGE")
                .put("kind","PinImage").put("rect",JSONArray("[0,0,128,96]"))
            val latch=CountDownLatch(1)
            var reply=JSONObject()
            RecognitionBridge.run(cfg,frame,image,null){reply=it;latch.countDown()}
            assertTrue(latch.await(10,TimeUnit.SECONDS))
            assertFalse(reply.toString(),reply.has("error"))
            return reply.getJSONArray("hits")
        }
        try {
            frame.eraseColor(Color.BLACK)
            image.eraseColor(Color.WHITE)
            run()
            RecognitionBridge.trim()
            val start=RecognitionBridge.cacheMetrics()
            assertEquals(0L,start[0])
            assertEquals(0,run().length())
            assertEquals(start[4],RecognitionBridge.cacheMetrics()[4])
            assertEquals(0,run().length())
            val probed=RecognitionBridge.cacheMetrics()
            assertTrue(probed[0] in 1L..(32L*1024*1024) && probed[2]>0)
            assertTrue(probed[4]>start[4] && probed[5]>start[5] && probed[6]>start[6])
            Canvas(frame).drawBitmap(image,96f,64f,null)
            assertEquals("[96,64,128,96,100,100]",run().getJSONArray(0).toString())
            val hit=RecognitionBridge.cacheMetrics()
            assertEquals(probed[5],hit[5])
            p.put("识图引擎","OpenCV 对照")
            assertEquals(1,run().length())
            assertArrayEquals(hit,RecognitionBridge.cacheMetrics())
            p.put("识图引擎","TouchVision").put("限制自研算子单线程","true")
            // 改非指纹点，再用密集镂空测试带遮罩的 NEON 段。
            image.setPixel(1,1,Color.TRANSPARENT)
            run()
            assertTrue(RecognitionBridge.cacheMetrics()[1]>hit[1])
            frame.eraseColor(Color.BLACK)
            for(y in 0..31)for(x in 0..31 step 4)image.setPixel(x,y,Color.TRANSPARENT)
            assertEquals(0,run().length())
            val beforeMask=RecognitionBridge.cacheMetrics()
            assertEquals(0,run().length())
            val afterMask=RecognitionBridge.cacheMetrics()
            assertTrue(afterMask[5]>beforeMask[5] && afterMask[6]>beforeMask[6])
            p.put("识别方式","高级组合").put("模板比例","0.5 倍").put("匹配算法","灰度")
            assertEquals(0,run().length())
            val first=RecognitionBridge.cacheMetrics()
            assertEquals(0,run().length())
            val last=RecognitionBridge.cacheMetrics()
            assertEquals(first[1],last[1])
            assertTrue(last[2]>=first[2]+3)
            // 低于原版阈值时不清理，达到 RUNNING_LOW 时走正式 Application 回调。
            val inst=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            val app=inst.targetContext.applicationContext as TouchApplication
            inst.runOnMainSync {app.onTrimMemory(5)}
            assertArrayEquals(last,RecognitionBridge.cacheMetrics())
            inst.runOnMainSync {app.onTrimMemory(10)}
            val end=RecognitionBridge.cacheMetrics()
            assertTrue(end[0]==0L && end[1]==0L && end[3]>last[3])
            android.util.Log.i("TouchP0","Vision cache: bytes=${last[0]} entries=${last[1]} hits=${last[2]-start[2]} probes=${last[4]-start[4]} rejected=${last[5]-start[5]} neonBlocks=${last[6]-start[6]} afterTrim=${end[0]}")
        } finally {
            RecognitionBridge.trim()
            image.recycle()
            frame.recycle()
        }
    }
}
