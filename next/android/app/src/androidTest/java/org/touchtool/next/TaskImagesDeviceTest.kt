package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 只消费合成图，禁止访问真实屏幕和外部应用。 */
class TaskImagesDeviceTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun call(kind:String,vararg args:String,p:JSONObject=JSONObject()):JSONObject{
        check(TaskStore.isolated!=null)
        return TaskImages.run(context,kind,JSONArray(args.toList()),p,0)
    }
    private fun scene():String{
        val b=Bitmap.createBitmap(64,48,Bitmap.Config.ARGB_8888)
        b.eraseColor(Color.BLACK)
        for(y in 8 until 24)for(x in 16 until 32)b.setPixel(x,y,if(y>=16&&x>=24)Color.BLUE else Color.RED)
        return try{TaskImages.encode(b)}finally{b.recycle()}
    }
    @Test fun cropResizeCoordinatesAndColors(){
        val image=scene()
        assertEquals("64(0,0,64,48)",call("LOAD_IMAGE",image).getString("区域"))
        val crop=call("CROP_IMAGE",image,"64(16,8,32,24)")
        assertEquals("(16,8)",crop.getString("偏移"))
        assertEquals("(255,0,0)",call("GET_COLOR",crop.getString("图片"),"(0,0)").getString("颜色"))
        val half=call("RESIZE_IMAGE",image,"0.5").getString("图片")
        assertEquals("32(0,0,32,24)",call("LOAD_IMAGE",half).getString("区域"))
        assertTrue(call("COLOR_EQUAL","(255,0,0)","(255,0,0)","0","0").getBoolean("结果"))
        assertFalse(call("COLOR_EQUAL","(255,0,0)","(255,0,1)","0","0").getBoolean("结果"))
        val result=call("FIND_MULTI_COLORS",image,"#FF0000\n-1,0,#000000","0","64(0,0,64,48)","false")
        assertEquals(1,result.getInt("匹配数量"))
        assertEquals("64(15,8,17,9)",result.getJSONArray("匹配区域").getString(0))
    }
    @Test fun templateRecognitionAndMiss(){
        System.loadLibrary("touch_core")
        val image=scene()
        val target=call("CROP_IMAGE",image,"64(16,8,32,24)").getString("图片")
        val config=JSONObject().put("识别方式","标准识别").put("相似度",98)
        val match=call("FIND_IMAGE","0","100",image,target,p=config)
        assertEquals(0,match.getInt("branch"))
        assertEquals("64(16,8,32,24)",match.getString("区域"))
        config.put("查找区域","64(32,8,64,40)")
        assertEquals(1,call("FIND_IMAGE","0","100",image,target,p=config).getInt("branch"))
    }
    @Test fun codesAndModelResultDecoding(){
        val content="图像卡片-123"
        val qr=call("CREATE_QRCODE",content,"256").getString("二维码")
        assertEquals(content,call("PARSE_QRCODE",qr).getString("内容"))
        assertEquals(content,call("PARSE_BARCODE",qr).getJSONArray("文本列表").getString(0))
        val raw=floatArrayOf(.5f,.5f,.5f,.5f,.2f,.2f,.2f,.2f,.9f,.8f)
        val boxes=TaskImageYolo.decode(raw,intArrayOf(1,5,2),listOf("标签"),true,.5f)
        assertEquals(1,boxes.size)
        assertEquals(.4f,boxes.single().box.left,.0001f)
        assertEquals(.9f,boxes.single().confidence,.0001f)
        assertTrue(TaskImageYolo.decode(floatArrayOf(0f,0f,1f,1f,.4f,0f),intArrayOf(1,1,6),listOf("标签"),false,.5f).isEmpty())
    }
    @Test fun changeGridAndRedactedTree(){
        val img=Bitmap.createBitmap(96,192,Bitmap.Config.ARGB_8888)
        val region=Rect(0,0,img.width,img.height)
        try{
            img.eraseColor(Color.BLACK)
            val initial=TaskImageScreen.frame(img,region)
            assertEquals(false to false,initial.change(initial,3))
            img.eraseColor(Color.WHITE)
            assertEquals(true to true,initial.change(TaskImageScreen.frame(img,region),3))
        }finally{img.recycle()}
        val tree=JSONArray().put(JSONArray(listOf(0,0,100,100,-1,"",JSONObject().put("text","操作"))))
        assertEquals("操作\n测试",TaskImageScreen.read(tree,100,100){listOf("操作","测试","测试","-")})
        assertFalse(call("CHECK_CAPTURE_READY").getBoolean("结果"))
        assertEquals(1,call("WAIT_SCREEN_CHANGE","画面变化","1").getInt("branch"))
        assertEquals("",call("READ_SCREEN_TEXT").getString("屏幕文本"))
        assertTrue(runCatching{call("SWITCH_CAPTURE","true","true")}.isFailure)
    }
    @Test fun syntheticPressTargetsNeverDispatch(){
        System.loadLibrary("touch_core")
        val image=scene()
        val target=call("CROP_IMAGE",image,"64(16,8,32,24)").getString("图片")
        val cfg=JSONObject().put("目标",target).put("颜色","(0,0,255)").put("相似度",98)
            .put("识别方式","标准识别").put("区域限制","64(20,10,45,40)")
        val b=TaskImages.decode(image)
        try{
            assertEquals("64(16,8,32,24)",TaskImages.touchTargets(b,"TOUCH_IMAGE",cfg).getString("区域"))
            // test 的 nativeMatchColor 要求轮廓面积严格大于 100，小色块应被过滤。
            assertEquals(0,TaskImages.touchTargets(b,"TOUCH_COLOR",cfg).getJSONArray("区域列表").length())
        }finally{b.recycle()}
        val palette=Bitmap.createBitmap(64,48,Bitmap.Config.ARGB_8888)
        try{
            palette.eraseColor(Color.BLACK)
            for(y in 16 until 36)for(x in 24 until 44)palette.setPixel(x,y,Color.BLUE)
            cfg.put("区域限制","64(20,10,50,42)").put("相似度",100)
            val matches=TaskImages.touchTargets(palette,"TOUCH_COLOR",cfg).getJSONArray("区域列表")
            assertEquals(1,matches.length())
            // 5×5 高斯在 100% 相似度下向内各收两像素，再还原裁剪偏移。
            assertEquals("64(26,18,42,34)",matches.getString(0))
        }finally{palette.recycle()}
        val args=TaskImages.press(Rect(10,20,20,30),cfg)
        assertEquals("(15,25)",args.getString(0))
        assertEquals(50,args.getInt(1))
        cfg.put("随机偏移",true).put("长按时长（毫秒）","500,500")
        val single=TaskImages.press(Rect(0,0,1,1),cfg)
        assertEquals("(0,0)",single.getString(0))
        assertEquals(500,single.getInt(1))
        assertEquals(1,call("TOUCH_IMAGE",p=cfg).getInt("branch"))
        assertEquals(1,call("TOUCH_COLOR",p=cfg).getInt("branch"))
    }
    @Test fun noImplicitFallbackOrExternalEffects(){
        assertTrue(runCatching{call("GET_COLOR","not-a-png","(0,0)")}.isFailure)
        assertTrue(runCatching{call("GET_IMAGE")}.isFailure)
        assertTrue(runCatching{call("SAVE_IMAGE","test",scene(),"0")}.isFailure)
        for(kind in listOf("MOVE_APP_DISPLAY","WAIT_FREEFORM","CAST_APP","HOME_TAKEOVER"))
            assertEquals(1,TaskDisplays.action(context,kind,JSONArray(),0,21L).getInt("branch"))
    }
}
