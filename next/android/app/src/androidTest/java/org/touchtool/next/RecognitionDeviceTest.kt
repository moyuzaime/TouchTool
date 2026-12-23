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

/** 仅使用合成图与合成节点，不请求截屏、不触发系统手势。 */
class RecognitionDeviceTest {
    private fun recognize(frame:Bitmap?,image:Bitmap?,cfg:JSONObject,tree:JSONArray?=null):JSONArray {
        System.loadLibrary("touch_core")
        val signal=CountDownLatch(1)
        var reply=JSONObject()
        RecognitionBridge.run(cfg,frame,image,tree){reply=it;signal.countDown()}
        assertTrue(signal.await(10,TimeUnit.SECONDS))
        assertFalse(reply.optString("error"),reply.has("error"))
        return reply.getJSONArray("hits")
    }

    @Test fun allModesAndRegions(){
        val template=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888)
        val source=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888)
        try {
            source.eraseColor(Color.BLACK)
            // 边缘模板与屏幕使用相同的外边界上下文，避免裁剪处人为产生边缘。
            template.eraseColor(Color.BLACK)
            for(y in 3 until 29)for(x in 3 until 29)
                template.setPixel(x,y,Color.rgb((x*59+y*3)%256,(x*5+y*67)%256,(x*37+y*51)%256))
            Canvas(source).drawBitmap(template,32f,16f,null)
            val settings=JSONObject().put("相似度","100").put("识别偏好","均衡")
                .put("原图复核","true").put("加速倍率","四倍").put("层数（0 自动）","2")
                .put("匹配算法","灰度").put("搜索策略","金字塔").put("颜色复核","true")
            val request=JSONObject().put("params",settings).put("name","找图测试").put("type","FIND_IMAGE")
                .put("kind","PinImage").put("rect",JSONArray("[0,0,96,96]"))
            for(mode in listOf("标准识别","快速识别","智能识别","多尺度识别","金字塔识别","边缘识别","高级组合")){
                settings.put("识别方式",mode)
                val hits=recognize(source,template,request)
                assertEquals(mode,1,hits.length())
                assertEquals(mode,"[32,16,64,48,100,100]",hits.getJSONArray(0).toString())
            }
            request.put("rect",JSONArray("[0,56,96,96]"))
            assertEquals(0,recognize(source,template,request).length())
            settings.put("识别方式","标准识别")
            request.put("kind","PinColor").put("type","IS_COLOR_EXIST").put("value","(255,0,0)")
            source.eraseColor(Color.RED)
            assertEquals("[0,56,96,96,100]",recognize(source,null,request).getJSONArray(0).toString())
        }finally{template.recycle();source.recycle()}
    }

    @Test fun hitReorderingNeverRedirectsTheTap(){
        val hits=JSONArray("[[200,200,220,220],[40,40,60,60],[52,52,72,72]]")
        assertEquals(1,RecognitionBridge.locate(hits,JSONArray("[41,41,61,61]")))
        assertEquals(-1,RecognitionBridge.locate(hits,JSONArray("[2,2,20,20]")))
        assertEquals(0,RecognitionBridge.locate(hits,null))
    }
    @Test fun liveOcrNeedsSameTextAndOverlappingLocation(){
        fun box(text:String,x:Int)=JSONObject().put("text",text).put("left",x).put("right",x+20).put("top",50).put("bottom",70)
        val before=box("确定",40)
        val now=JSONArray().put(box("取消",40)).put(box("确定",120))
        assertNull(RecognitionBridge.liveOcrBox(now,before))
        now.put(box("确定",44))
        assertEquals("[44,50,64,70]",RecognitionBridge.liveOcrBox(now,before).toString())
    }

    @Test fun croppedOcrCoordinates(){
        val hits=JSONArray().put(JSONObject().put("left",1).put("top",2).put("right",3).put("bottom",4))
        val row=RecognitionBridge.offsetOcr(hits,20,30).getJSONObject(0)
        assertEquals(21,row.getInt("left"))
        assertEquals(32,row.getInt("top"))
        assertEquals(23,row.getInt("right"))
        assertEquals(34,row.getInt("bottom"))
    }
    @Test fun overlappingNodesRetainOwnDetails(){
        val tree=JSONArray().put(JSONArray(listOf(0,0,80,80,-1,"Root")))
        for(i in 1..2)tree.put(JSONArray(listOf(2,4,20,40,0,"Button$i",JSONObject().put("text","按钮$i"))))
        val details=JSONArray()
        val hits=RecognitionBridge.nodes(tree,"Root\nButton.*",true,true,details)
        assertEquals(2,hits.length())
        assertEquals("按钮1",details.getJSONObject(0).getString("text"))
        assertEquals("按钮2",details.getJSONObject(1).getString("text"))
    }
    @Test fun exactAndRegexPath(){
        val tree=JSONArray().put(JSONArray(listOf(0,0,80,80,-1,"Root[1]")))
            .put(JSONArray(listOf(2,4,20,40,0,"Text[id=hello][1]")))
        val input=JSONObject().put("name","控件测试").put("params",JSONObject().put("精确身份","true"))
            .put("value","Root[1]\nText[id=hello][1]")
        assertEquals(1,recognize(null,null,input,tree).length())
        input.put("value","Root.*\nText.*")
        assertEquals(0,recognize(null,null,input,tree).length())
        input.put("name","正则路径测试")
        assertEquals(1,recognize(null,null,input,tree).length())
    }

    // 透明背景不计入差值；命中框仍带透明留白，并使用原屏幕坐标。
    @Test fun alphaMaskAndOffset(){
        val template=Bitmap.createBitmap(24,24,Bitmap.Config.ARGB_8888)
        val source=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888)
        val params=JSONObject().put("识别方式","边缘识别").put("颜色复核","true").put("相似度","99")
        val req=JSONObject().put("params",params).put("kind","PinImage").put("name","找图测试")
            .put("type","FIND_IMAGE").put("rect",JSONArray("[19,9,89,83]"))
        try{
            source.eraseColor(Color.BLUE)
            template.eraseColor(Color.TRANSPARENT)
            for(y in 4..19)for(x in 4..19){
                val c=Color.rgb(x*11,y*12,32)
                template.setPixel(x,y,c)
                source.setPixel(47+x,29+y,c)
            }
            for(engine in listOf("TouchVision","OpenCV 对照")){
                params.put("识图引擎",engine)
                val row=recognize(source,template,req).getJSONArray(0)
                assertEquals(listOf(47,29,71,53),List(4){row.getInt(it)})
                assertTrue(row.getInt(4)>=99)
            }
            template.eraseColor(Color.TRANSPARENT)
            assertEquals(0,recognize(source,template,req).length())
        }finally{source.recycle();template.recycle()}
    }

    @Test fun colorContourAndAreaLimits(){
        System.loadLibrary("touch_core")
        val source=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888)
        try{
            source.eraseColor(Color.BLACK)
            for(y in 12 until 52)for(x in 24 until 64)
                if(x !in 38..49 || y !in 26..37)source.setPixel(x,y,Color.RED)
            val rows=RecognitionBridge.colors(source,"(255,0,0)",100)
            assertEquals(1,rows.length())
            val box=rows.getJSONArray(0)
            assertEquals(listOf(26,14,62,50),List(4){box.getInt(it)})
            assertEquals(1,RecognitionBridge.colors(source,"(255,0,0)@1296..1296",100).length())
            assertEquals(0,RecognitionBridge.colors(source,"(255,0,0)@1..1295",100).length())
        }finally{source.recycle()}
    }
}
