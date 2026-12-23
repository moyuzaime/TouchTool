package org.touchtool.next

import android.accessibilityservice.AccessibilityService
import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.os.*
import android.provider.MediaStore
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.*

/** 图像卡的工作线程入口。显式图片解码失败时不读取屏幕，副屏失效时不回退主屏。 */
internal object TaskImages {
    private const val AREA=16_000_000L
    private fun checkSize(w:Int,h:Int){require(w>0&&h>0&&w.toLong()*h<=AREA){"图片尺寸无效"}}
    internal fun decode(value:String):Bitmap{
        val png=when{
            value.startsWith("{")->JSONObject(value).getString("png")
            value.startsWith("data:image/")->value.substringAfter(',')
            else->value
        }
        require(png.length in 1..95_000_000){"缺少图片或目标"}
        val bytes=Base64.decode(png,Base64.DEFAULT)
        val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
        checkSize(options.outWidth,options.outHeight)
        return requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size)){"图片解码失败"}
    }
    internal fun encode(image:Bitmap):String{
        val bytes=ByteArrayOutputStream()
        check(image.compress(Bitmap.CompressFormat.PNG,100,bytes))
        return Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP)
    }
    private inline fun <T> Bitmap.owned(block:(Bitmap)->T):T=try{block(this)}finally{recycle()}
    private fun capture(id:Int):Bitmap{
        check(ready()&&id>=0){"无障碍截屏不可用"}
        val service=ScreenSampleService.active?:error("无障碍服务未开启")
        val output=AtomicReference<Bitmap?>()
        val latch=CountDownLatch(1)
        val closed=java.util.concurrent.atomic.AtomicBoolean()
        if(Build.VERSION.SDK_INT<30)throw IllegalStateException("需要 Android 11 或以上版本")
        service.takeScreenshot(id,service.mainExecutor,object:AccessibilityService.TakeScreenshotCallback{
            override fun onSuccess(result:AccessibilityService.ScreenshotResult){
                try{
                    result.hardwareBuffer.use{buffer->
                        if(closed.get()||service!==ScreenSampleService.active)return
                        val hw=Bitmap.wrapHardwareBuffer(buffer,result.colorSpace)?:return
                        try{output.set(hw.copy(Bitmap.Config.ARGB_8888,true))}finally{hw.recycle()}
                    }
                }finally{
                    if(closed.get())output.getAndSet(null)?.recycle()
                    latch.countDown()
                }
            }
            override fun onFailure(errorCode:Int){latch.countDown()}
        })
        try{
            check(latch.await(5,TimeUnit.SECONDS)&&service===ScreenSampleService.active){"屏幕截图超时或服务已关闭"}
            return output.getAndSet(null)?:error("无法获取指定屏幕截图")
        }finally{closed.set(true);output.getAndSet(null)?.recycle()}
    }
    private fun coords(text:String)=text.substringAfter('(').substringBefore(')').split(',').map{it.trim().toInt()}
    private fun region(b:Bitmap,text:String):Rect{
        if(text.isBlank())return Rect(0,0,b.width,b.height)
        val a=coords(text)
        require(a.size==4)
        val width=text.substringBefore('(').toIntOrNull()
        val factor=if(width!=null&&width>0)b.width.toDouble()/width else 1.0
        fun n(i:Int)=(a[i]*factor).roundToInt()
        return Rect(n(0),n(1),n(2),n(3)).apply{require(intersect(0,0,b.width,b.height)){"区域超出图片范围"}}
    }
    internal fun area(w:Int,r:Rect)="$w(${r.left},${r.top},${r.right},${r.bottom})"
    private fun area(w:Int,row:JSONArray)=area(w,Rect(row.getInt(0),row.getInt(1),row.getInt(2),row.getInt(3)))
    private fun area(w:Int,row:JSONObject)=area(w,Rect(row.getInt("left"),row.getInt("top"),row.getInt("right"),row.getInt("bottom")))
    private fun save(c:Context,b:Bitmap,name:String,delay:Long){
        check(TaskStore.isolated==null){"测试环境不写入相册"}
        val file=name.trim().ifBlank{System.currentTimeMillis().toString()}
        require(file.none{it=='/'||it=='\\'||it.isISOControl()}){"文件名无效"}
        val values=ContentValues().apply{
            put(MediaStore.Images.Media.DISPLAY_NAME,if(file.endsWith(".png",true))file else "$file.png")
            put(MediaStore.Images.Media.MIME_TYPE,"image/png")
            if(Build.VERSION.SDK_INT>=29){
                put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/点击助手")
                put(MediaStore.Images.Media.IS_PENDING,1)
            }
        }
        val resolver=c.contentResolver
        val uri=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values)?:error("图片保存失败")
        try{
            requireNotNull(resolver.openOutputStream(uri)).use{check(b.compress(Bitmap.CompressFormat.PNG,100,it))}
            if(Build.VERSION.SDK_INT>=29){
                val done=ContentValues().apply{put(MediaStore.Images.Media.IS_PENDING,0)}
                check(resolver.update(uri,done,null,null)>0)
            }
        }catch(e:Exception){resolver.delete(uri,null,null);throw e}
        if(delay>0)Handler(Looper.getMainLooper()).postDelayed({runCatching{resolver.delete(uri,null,null)}},delay)
    }
    private fun recognize(frame:Bitmap,target:Bitmap,cfg:JSONObject):JSONArray{
        val latch=CountDownLatch(1)
        var result=JSONObject()
        val stopped=java.util.concurrent.atomic.AtomicBoolean()
        RecognitionBridge.run(cfg,frame,target,null,stopped::get){result=it;latch.countDown()}
        try{
            check(latch.await(45,TimeUnit.SECONDS)){"图片识别超时"}
            check(!result.has("error")){result.optString("error")}
            return result.getJSONArray("hits")
        }finally{stopped.set(true)}
    }
    private fun images(frame:Bitmap,kind:String,p:JSONObject,target:String):JSONObject{
        val start=SystemClock.elapsedRealtime()
        val r=region(frame,p.optString("查找区域"))
        val cfg=JSONObject().put("kind","PinImage").put("type",if(kind=="FIND_IMAGES")kind else "FIND_IMAGE")
            .put("params",p).put("rect",JSONArray(listOf(r.left,r.top,r.right,r.bottom)))
        val batch=kind=="FIND_IMAGE_BATCH"
        val items=if(batch)JSONArray(target.ifBlank{"[]"})else JSONArray().put(target)
        val policy=p.optString("结果选择")
        val matches=mutableListOf<Pair<Int,JSONArray>>()
        for(i in 0 until items.length()){
            val data=items.optString(i)
            if(data.isNotEmpty()){
                val hits=decode(data).owned{recognize(frame,it,cfg)}
                repeat(hits.length()){matches.add(i to hits.getJSONArray(it))}
            }
            if(batch&&policy=="首个命中"&&matches.isNotEmpty())break
        }
        if(batch&&policy=="全部命中"&&matches.size!=items.length())matches.clear()
        if(batch&&policy=="全局最佳"&&matches.size>1){
            val best=matches.maxBy{it.second.getInt(4)}
            matches.clear();matches.add(best)
        }
        val first=matches.firstOrNull()?.second
        val areas=JSONArray(matches.map{area(frame.width,it.second)})
        val scores=JSONArray(matches.map{it.second.getInt(4)})
        val out=JSONObject().put("branch",if(first==null&&kind!="IS_IMAGE_EXIST")1 else 0)
            .put("结果",first!=null).put("区域",areas.optString(0)).put("区域列表",areas)
            .put("目标下标",JSONArray(matches.map{it.first})).put("匹配相似度",scores.optInt(0))
            .put("整数列表",scores).put("相似度列表",scores)
            .put("识别耗时(ms)",SystemClock.elapsedRealtime()-start).put("匹配比例(%)",first?.optInt(5)?:0)
        return out.put("未命中原因",when{first!=null->"";items.length()==0||target.isBlank()->"缺少图片或目标";else->"没有达到相似度的目标"})
    }
    private fun ocr(b:Bitmap,kind:String,p:JSONObject):JSONObject{
        val models=OcrBridge.models()
        val name=p.optString("模型").ifBlank{models.firstOrNull().orEmpty()}
        check(name in models){"需要Ocr模型"}
        val latch=CountDownLatch(1)
        var hits=JSONArray()
        OcrBridge.recognize(b,name,p.optInt("置信度",60)){hits=it;latch.countDown()}
        check(latch.await(45,TimeUnit.SECONDS)){"OCR 识别超时"}
        val query=p.optString("文本")
        val matcher=runCatching{Regex(query,RegexOption.IGNORE_CASE)}.getOrNull()
        val rows=List(hits.length()){hits.getJSONObject(it)}.filter{
            val text=it.getString("text")
            kind=="GET_OCR_TEXT"||(query.isNotEmpty()&&(matcher?.containsMatchIn(text)?:text.contains(query,true)))
        }
        val first=rows.firstOrNull()
        val texts=rows.map{it.getString("text")}
        return JSONObject().put("branch",if(first==null&&kind=="FIND_OCR_TEXT")1 else 0)
            .put("所有文字",texts.joinToString("\n").trim()).put("文本列表",JSONArray(texts))
            .put("置信度",JSONArray(rows.map{it.getInt("confidence")})).put("区域列表",JSONArray(rows.map{area(b.width,it)}))
            .put("结果",first!=null).put("文本",texts.firstOrNull().orEmpty()).put("匹配置信度",first?.optInt("confidence")?:0)
            .put("区域",if(first!=null)area(b.width,first)else "")
    }

    // 开关只影响任务的单次无障碍采样，不更改系统权限，也不复用过期的服务实例。
    @Volatile private var disabled:ScreenSampleService?=null
    private fun ready()=Build.VERSION.SDK_INT>=30&&TaskStore.isolated==null&&
        ScreenSampleService.active?.let{it!==disabled}==true
    private fun valid(id:Long)=id==0L||TaskRunner.valid(id)
    private fun pause(id:Long,time:Long){
        val end=SystemClock.elapsedRealtime()+time
        while(true){
            check(valid(id)){"任务已停止"}
            val left=end-SystemClock.elapsedRealtime()
            if(left<=0)return
            Thread.sleep(minOf(100,left))
        }
    }
    private fun waitChange(a:JSONArray,display:Int,id:Long):Boolean{
        val end=SystemClock.elapsedRealtime()+a.optInt(1,10).coerceIn(1,120)*1000L
        var stable=SystemClock.elapsedRealtime()
        var previous:TaskImageScreen.Frame?=null
        val service=ScreenSampleService.active
        if(!ready())return false
        while(valid(id)&&service===ScreenSampleService.active&&SystemClock.elapsedRealtime()<end){
            val current=try{
                capture(display).owned{b->
                    val r=runCatching{region(b,a.optString(2))}.getOrDefault(Rect(0,0,b.width,b.height))
                    TaskImageScreen.frame(b,r)
                }
            }catch(_:IllegalStateException){null}
            val now=SystemClock.elapsedRealtime()
            val base=previous
            if(current==null||base==null||base.width!=current.width||base.height!=current.height)stable=now
            else{
                val (change,page)=base.change(current,a.optInt(3,3))
                if(change)stable=now
                if(when(a.optString(0)){"页面切换","1"->page;"画面稳定","2"->now-stable>=600;else->change})return true
            }
            previous=current
            // 无障碍截屏通道的调用速率受平台限制。
            pause(id,350)
        }
        return false
    }

    /** 识别与手势分开，测试只在合成画面上验证命中区域。 */
    internal fun touchTargets(frame:Bitmap,kind:String,p:JSONObject):JSONObject{
        if(kind=="TOUCH_IMAGE")return images(frame,"FIND_IMAGE",p,p.getString("目标"))
        val r=region(frame,p.optString("区域限制"))
        val part=Bitmap.createBitmap(frame,r.left,r.top,r.width(),r.height())
        val hits=try{RecognitionBridge.colors(part,p.getString("颜色"),p.optInt("相似度",80))}
            finally{if(part!==frame)part.recycle()}
        val list=JSONArray()
        repeat(if(p.optBoolean("点击所有"))hits.length() else minOf(1,hits.length())){i->
            val row=hits.getJSONArray(i)
            val rect=Rect(row.getInt(0),row.getInt(1),row.getInt(2),row.getInt(3))
            rect.offset(r.left,r.top)
            list.put(area(frame.width,rect))
        }
        return JSONObject().put("区域列表",list).put("branch",if(list.length()>0)0 else 1)
    }
    internal fun press(rect:Rect,p:JSONObject):JSONArray{
        val random=kotlin.random.Random.Default
        val offset=p.optBoolean("随机偏移")
        val x=if(offset)random.nextInt(rect.left,rect.right)else rect.centerX()
        val y=if(offset)random.nextInt(rect.top,rect.bottom)else rect.centerY()
        val times=p.optString("长按时长（毫秒）","0,0").split(',').map{it.toLongOrNull()?.coerceIn(0,3600000)?:0L}
        val duration=random.nextLong(times.min(),times.max()+1).takeIf{it>0}?:50L
        return JSONArray().put("($x,$y)").put(duration.toString()).put(0)
    }
    private fun touch(c:Context,kind:String,p:JSONObject,display:Int,id:Long):JSONObject{
        val service=ScreenSampleService.active
        if(!ready()||display!=0||id<=0||!valid(id))return JSONObject().put("branch",1)
        val metrics=c.resources.displayMetrics
        val w=metrics.widthPixels
        val h=metrics.heightPixels
        val result=capture(display).owned{b->
            if(b.width!=w||b.height!=h)return JSONObject().put("branch",1)
            touchTargets(b,kind,p)
        }
        val hits=result.getJSONArray("区域列表")
        repeat(hits.length()){i->
            if(i>0)pause(id,p.optLong("点击间隔(ms)",300).coerceAtLeast(0))
            if(!valid(id)||service!==ScreenSampleService.active||!ready()||
                w!=metrics.widthPixels||h!=metrics.heightPixels)return result.put("branch",1)
            val box=coords(hits.getString(i))
            val rect=Rect(box[0],box[1],box[2],box[3])
            if(rect.isEmpty||!Rect(0,0,w,h).contains(rect))return result.put("branch",1)
            TaskGestures.run(c,"TOUCH_POINT",press(rect,p),display,id,result)
        }
        return result
    }

    private fun readText(c:Context,display:Int):String{
        if(TaskStore.isolated!=null)return ""
        val service=ScreenSampleService.active?:return ""
        val masks=mutableListOf<Rect>()
        val nodes=if(display==0)service.boundsTree(masks)else JSONArray()
        val metrics=c.resources.displayMetrics
        return TaskImageScreen.read(nodes,metrics.widthPixels,metrics.heightPixels){
            if(!ready()||service!==ScreenSampleService.active||OcrBridge.models().isEmpty())emptyList()
            else try{
                capture(display).owned{b->
                    if(masks.isNotEmpty()){
                        val canvas=Canvas(b)
                        val paint=Paint().apply{color=Color.BLACK}
                        masks.forEach{canvas.drawRect(it,paint)}
                    }
                    val lines=ocr(b,"GET_OCR_TEXT",JSONObject()).getJSONArray("文本列表")
                    List(lines.length()){lines.getString(it)}
                }
            }catch(_:IllegalStateException){emptyList()}
        }
    }

    fun run(context:Context,kind:String,args:JSONArray,params:JSONObject,displayId:Int,id:Long=0):JSONObject{
        check(Looper.myLooper()!=Looper.getMainLooper()){"图片识别需要工作线程"}
        fun value(name:String,index:Int)=if(params.has(name))params.optString(name) else args.optString(index)
        val out=JSONObject().put("branch",0)
        when(kind){
            "CHECK_CAPTURE_READY"->return out.put("结果",ready())
            "SWITCH_CAPTURE"->{
                check(TaskStore.isolated==null&&valid(id))
                val service=ScreenSampleService.active
                if(args.optBoolean(0,true)){
                    check(service!=null&&Build.VERSION.SDK_INT>=30){"无障碍截屏不可用"}
                    disabled=null
                }else disabled=service
                return out
            }
            "WAIT_SCREEN_CHANGE"->return out.put("branch",if(waitChange(args,displayId,id))0 else 1)
            "READ_SCREEN_TEXT"->return out.put("屏幕文本",readText(context,displayId))
            "TOUCH_IMAGE","TOUCH_COLOR"->return try{touch(context,kind,params,displayId,id)}
                catch(_:IllegalStateException){out.put("branch",1)}
            "COLOR_EQUAL"->return out.put("结果",TaskImageColors.equal(args))
            "CREATE_QRCODE"->return TaskImageCodes.create(args.optString(0),args.optInt(1,256))
        }
        val source=when(kind){
            "GET_IMAGE"->""
            "SAVE_IMAGE","GET_OCR_TEXT"->args.optString(1)
            "FIND_IMAGE","FIND_IMAGES","FIND_IMAGE_BATCH","FIND_COLORS","FIND_OCR_TEXT"->args.optString(2)
            else->args.optString(0)
        }
        val allowsScreen=kind in setOf("GET_IMAGE","GET_COLOR","FIND_IMAGE","FIND_IMAGES","FIND_IMAGE_BATCH","IS_IMAGE_EXIST","FIND_COLORS",
            "FIND_MULTI_COLORS","IS_COLOR_EXIST","PARSE_BARCODE","YOLO_DETECT")
        val screen=source.isBlank()&&allowsScreen
        val retry=screen&&kind in setOf("FIND_IMAGE","FIND_IMAGES","FIND_IMAGE_BATCH","FIND_COLORS")
        val end=SystemClock.elapsedRealtime()+if(retry)args.optInt(0,3000).coerceAtLeast(0)else 0
        while(true){
            check(valid(id)){"任务已停止"}
            val frame=if(screen)capture(displayId)else decode(source)
            val answer=frame.owned{b->
                when(kind){
                    "LOAD_IMAGE"->out.put("结果",encode(b)).put("区域",area(b.width,Rect(0,0,b.width,b.height)))
                    "GET_IMAGE","CROP_IMAGE"->{
                        val r=region(b,value("区域",1))
                        val part=Bitmap.createBitmap(b,r.left,r.top,r.width(),r.height())
                        val data=if(part===b)encode(part)else part.owned(::encode)
                        out.put("图片",data).put(if(kind=="GET_IMAGE")"位置" else "偏移","(${r.left},${r.top})")
                    }
                    "RESIZE_IMAGE"->{
                        val scale=value("缩小倍数",1).toFloat()
                        val w=(b.width*scale).toInt()
                        val h=(b.height*scale).toInt()
                        checkSize(w,h)
                        val scaled=Bitmap.createScaledBitmap(b,w,h,true)
                        out.put("图片",if(scaled===b)encode(b) else scaled.owned(::encode))
                    }
                    "SAVE_IMAGE"->{save(context,b,args.optString(0),args.optLong(2));out}
                    "GET_COLOR"->{
                        val (x,y)=coords(value("位置",1))
                        require(x in 0 until b.width&&y in 0 until b.height){"目标位置超出图片范围"}
                        val c=b.getPixel(x,y)
                        out.put("颜色","(${Color.red(c)},${Color.green(c)},${Color.blue(c)})")
                    }
                    "FIND_IMAGE","FIND_IMAGES","FIND_IMAGE_BATCH","IS_IMAGE_EXIST"->images(b,kind,params,
                        if(kind=="FIND_IMAGE_BATCH")value("目标列表",3)else value("目标",if(kind=="IS_IMAGE_EXIST")1 else 3))
                    "FIND_COLORS","IS_COLOR_EXIST"->{
                        val rows=RecognitionBridge.colors(b,value("颜色",if(kind=="FIND_COLORS")3 else 1),params.optInt("相似度",80))
                        val list=JSONArray(List(rows.length()){area(b.width,rows.getJSONArray(it))})
                        out.put("区域列表",list).put("首个区域",list.optString(0)).put("结果",rows.length()>0)
                            .put("branch",if(kind=="FIND_COLORS"&&rows.length()==0)1 else 0)
                    }
                    "FIND_MULTI_COLORS"->TaskImageColors.pattern(b,args,region(b,value("区域",3)))
                    "GET_OCR_TEXT","FIND_OCR_TEXT","IS_OCR_TEXT_EXIST"->ocr(b,kind,params)
                    "PARSE_QRCODE","PARSE_BARCODE"->TaskImageCodes.parse(b,kind=="PARSE_QRCODE")
                    "YOLO_DETECT"->TaskImageYolo.run(context,b,params)
                    else->error("未知图片动作")
                }
            }
            if(!retry||answer.optInt("branch")==0||SystemClock.elapsedRealtime()>=end)return answer
            pause(id,maxOf(350L,args.optLong(1,200)))
            if(SystemClock.elapsedRealtime()>=end)return answer
        }
    }
}
