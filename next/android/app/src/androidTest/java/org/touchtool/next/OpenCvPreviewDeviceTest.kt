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

/** 两个引擎处理同一张合成图，不需要屏幕权限或用户内容。 */
class OpenCvPreviewDeviceTest {
    @Test fun scaleSeparatesColorAndMask() {
        val pixels=IntArray(16){if(it%2==0)Color.RED else Color.TRANSPARENT}
        val half=OpenCvPreview.scaledTemplate(pixels,4,0.5)
        assertEquals(4,half.size)
        // 缩小后红色通道取区域平均，不能连同掩码一起做双线性插值。
        for(pixel in half)assertEquals(Color.rgb(128,0,0),pixel)
        val large=OpenCvPreview.scaledTemplate(pixels,4,1.5)
        assertEquals(36,large.size)
        assertEquals(listOf(255,255,0,255,255,0),large.take(6).map {Color.alpha(it)})
        assertSame(pixels,OpenCvPreview.scaledTemplate(pixels,4,1.0))
    }

    @Test fun compareOnIdenticalFrame(){
        System.loadLibrary("touch_core")
        val source=Bitmap.createBitmap(96,80,Bitmap.Config.ARGB_8888)
        val target=Bitmap.createBitmap(19,15,Bitmap.Config.ARGB_8888)
        try {
            source.eraseColor(Color.BLACK)
            val rng=java.util.Random(23L)
            for(y in 0 until target.height)for(x in 0 until target.width)
                target.setPixel(x,y,Color.rgb(rng.nextInt(256),rng.nextInt(256),rng.nextInt(256)))
            Canvas(source).drawBitmap(target,43f,27f,null)
            for(engine in listOf("TouchVision","OpenCV 对照")){
                val params=JSONObject().put("识别方式","标准识别").put("相似度","95").put("识图引擎",engine)
                val config=JSONObject().put("kind","PinImage").put("name","找图测试").put("type","FIND_IMAGE")
                    .put("params",params).put("rect",JSONArray("[21,10,86,72]")).put("bench",true).put("runs",0)
                val signal=CountDownLatch(1)
                var result=JSONObject()
                RecognitionBridge.run(config,source,target,null){result=it; signal.countDown()}
                assertTrue(signal.await(10,TimeUnit.SECONDS))
                assertFalse(result.optString("error"),result.has("error"))
                assertEquals("[43,27,62,42,100,100]",result.getJSONArray("hits").getJSONArray(0).toString())
                val reports=result.getJSONArray("bench")
                assertEquals(2,reports.length())
                assertEquals(engine.substringBefore(" "),reports.getJSONObject(0).getString("mode"))
                assertNotEquals(reports.getJSONObject(0).getString("mode"),reports.getJSONObject(1).getString("mode"))
                assertTrue(result.getBoolean("same"))
                repeat(2){i->
                    val row=reports.getJSONObject(i)
                    assertEquals(1,row.getInt("count"))
                    assertEquals(100,row.getInt("score"))
                    assertTrue(row.getDouble("duration")>0)
                }
            }
        }finally{source.recycle();target.recycle()}
    }
}
