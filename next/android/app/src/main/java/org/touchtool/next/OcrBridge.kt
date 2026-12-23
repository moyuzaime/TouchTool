package org.touchtool.next

import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.*

/** 模型目录与 test 的 metadata.json 对齐。只读取应用私有目录中的已解包模型。 */
internal object OcrBridge {
    val worker = Executors.newSingleThreadExecutor()
    private data class Model(val name:String,val config:JSONObject,val detect:File,val readers:List<File>)
    @Volatile private var entries = emptyList<Model>()

    // 过滤无效目录和越界文件名，不把不可用模型放进选择器。
    fun init(context:Context) {
        val root = File(context.filesDir,"model")
        entries = root.listFiles().orEmpty().sortedBy { it.name }.mapNotNull { dir ->
            runCatching {
                if (!dir.isDirectory || dir.canonicalFile.parentFile != root.canonicalFile) return@mapNotNull null
                val file = File(dir,"metadata.json")
                require(file.length() in 1..4_194_304 && file.canonicalFile.parentFile == dir.canonicalFile)
                val meta = JSONObject(file.readText())
                require(meta.getString("type")=="OCR")
                fun model(config:JSONObject):File {
                    val f = File(dir,config.getString("modelName")+".tflite").canonicalFile
                    require(f.parentFile==dir.canonicalFile && f.isFile)
                    return f
                }
                val rec = meta.getJSONArray("recConfigs")
                require(rec.length() in 1..32 && meta.getJSONArray("labels").length()>0)
                Model(meta.getString("name"),meta,model(meta.getJSONObject("detConfig")),
                    List(rec.length()){model(rec.getJSONObject(it))})
            }.getOrNull()
        }.sortedBy { it.config.optLong("time") }
    }
    fun models() = entries.map { it.name }

    // 每次识别持有独立位图，面板在回调前关闭也不会读到已释放的像素。
    fun recognize(bitmap:Bitmap,model:String,confidence:Int,done:(JSONArray)->Unit) {
        val item = entries.firstOrNull { it.name == model }
        if (item==null || bitmap.isRecycled) return done(JSONArray())
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888,false) ?: return done(JSONArray())
        worker.execute {
            val result = runCatching { infer(copy,item,confidence) }.getOrElse { JSONArray() }
            copy.recycle()
            Handler(Looper.getMainLooper()).post { done(result) }
        }
    }

    private external fun boxes(map:FloatArray,w:Int,h:Int,threshold:Float,score:Float,ratio:Float):FloatArray
    private external fun warp(pixels:IntArray,sw:Int,points:FloatArray,width:Int,pad:Int):IntArray
    private external fun decode(data:FloatArray,classes:Int):IntArray

    // LiteRT 输入与原版一致，RGB 三通道按 255 归一化。
    private fun Interpreter.runImage(pixels:IntArray):FloatArray {
        require(getInputTensor(0).numBytes()==pixels.size*12)
        val input = ByteBuffer.allocateDirect(pixels.size*12).order(ByteOrder.nativeOrder())
        for (p in pixels) {
            input.putFloat(Color.red(p)/255f)
            input.putFloat(Color.green(p)/255f)
            input.putFloat(Color.blue(p)/255f)
        }
        input.rewind()
        val count = getOutputTensor(0).numBytes()
        require(count in 4..67_108_864 && count%4==0)
        val output = ByteBuffer.allocateDirect(count).order(ByteOrder.nativeOrder())
        run(input,output)
        output.rewind()
        return FloatArray(count/4).also { output.asFloatBuffer().get(it) }
    }

    // 先按原版比例缩放到整数尺寸，再按半像素中心偏移绘制到灰色底图。
    internal data class LetterBox(val pixels:IntArray,val scale:Float,val x:Float,val y:Float)
    internal fun letterBox(image:Bitmap,w:Int,h:Int):LetterBox {
        val scale=min(w.toFloat()/image.width,h.toFloat()/image.height)
        val rw=(image.width*scale).toInt().coerceIn(1,w)
        val rh=(image.height*scale).toInt().coerceIn(1,h)
        val x=(w-rw)/2f
        val y=(h-rh)/2f
        val frame=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val scaled=Bitmap.createScaledBitmap(image,rw,rh,true)
        try{
            Canvas(frame).apply{
                drawColor(Color.rgb(114,114,114))
                drawBitmap(scaled,x,y,null)
            }
            val data=IntArray(w*h)
            frame.getPixels(data,0,w,0,0,w,h)
            return LetterBox(data,scale,x,y)
        }finally{
            if(scaled!==image)scaled.recycle()
            frame.recycle()
        }
    }

    // 不同分辨率的模型统一在撤销缩放后判断 20px 行距。
    internal fun ordered(points:FloatArray):List<FloatArray>{
        require(points.size%8==0)
        val lines=(points.indices step 8).map { points.copyOfRange(it,it+8) }
            .sortedBy { (it[1]+it[5])/2f }.toMutableList()
        var start=0
        while(start<lines.size){
            val top=(lines[start][1]+lines[start][5])/2f
            var end=start+1
            while(end<lines.size && (lines[end][1]+lines[end][5])/2f<top+20f)end++
            lines.subList(start,end).sortBy { it[0]+it[4] }
            start=end
        }
        return lines
    }

    // 只读包含原始四角的局部像素，边界外按原图最近像素延拓。
    internal fun rectify(image:Bitmap,p:FloatArray,width:Int,pad:Int):IntArray {
        fun edge(k:Int,limit:Int):Pair<Int,Int>{
            val coords=(k..7 step 2).map{p[it]}
            val low=floor(coords.min()).toInt().coerceIn(0,limit-1)
            val high=ceil(coords.max()).toInt().coerceIn(low,limit-1)
            return low to high-low+1
        }
        val (x,w)=edge(0,image.width)
        val (y,h)=edge(1,image.height)
        require(w.toLong()*h<=16_000_000)
        val data=IntArray(w*h)
        image.getPixels(data,0,w,x,y,w,h)
        val local=FloatArray(8){p[it]-if(it%2==0)x else y}
        return warp(data,w,local,width,pad)
    }

    // 兼容二维和三维 CTC 输出，只解码模型声明的时间步。
    internal fun decodeOutput(scores:FloatArray,shape:IntArray,width:Int):IntArray {
        require(shape.size>=2)
        val classes=if(shape.size>=3)shape[2] else shape[1]
        val steps=(if(shape.size>=3)shape[1] else shape[0]).takeIf{it>0}?:width/8
        if(classes<2 || steps<=0 || classes.toLong()*steps>scores.size)return intArrayOf()
        return decode(if(classes*steps==scores.size)scores else scores.copyOf(classes*steps),classes)
    }

    // 检测图居中填充灰边，按原图坐标校正倾斜文字，选能容纳该行的首个识别宽度。
    private fun infer(image:Bitmap,item:Model,minConfidence:Int):JSONArray {
        val results = JSONArray()
        val det = item.config.getJSONObject("detConfig")
        val labels = item.config.getJSONArray("labels")
        val points = Interpreter(item.detect).use { engine ->
            val shape = engine.getInputTensor(0).shape()
            val w=shape[1]; val h=shape[2]
            require(w in 1..4096 && h in 1..4096 && shape[3]==3)
            val input=letterBox(image,w,h)
            val prob=engine.runImage(input.pixels)
            if(prob.size!=w*h)return results
            fun param(name:String,default:Float,limit:Float=1f) =
                det.optDouble(name).toFloat().takeIf { it>0 && it<=limit } ?: default
            boxes(prob,w,h,param("detThreshold",0.1f),param("boxScore",0.3f),param("unclipRatio",1.5f,10f))
                .also { a -> for (i in a.indices) a[i]=(a[i]-(if (i%2==0) input.x else input.y))/input.scale }
        }
        val readers = mutableListOf<Interpreter>()
        try {
            if (points.isEmpty()) return results
            for (file in item.readers) readers.add(Interpreter(file))
            readers.sortBy { it.getInputTensor(0).shape()[2] }
            val widths=readers.map { it.getInputTensor(0).shape()[2] }
            require(widths.all { it in 1..8192 })
            for (p in ordered(points)) {
                val w=(hypot(p[2]-p[0],p[3]-p[1])+hypot(p[4]-p[6],p[5]-p[7]))*.5f
                val h=(hypot(p[6]-p[0],p[7]-p[1])+hypot(p[4]-p[2],p[5]-p[3]))*.5f
                if(w*h<50 || h<=0f || !w.isFinite() || !h.isFinite()) continue
                val width=(w*48/h).toInt().coerceIn(1,widths.last())
                val i=widths.indexOfFirst { it>=width }
                val reader=readers[i]
                val scores=reader.runImage(rectify(image,p,width,widths[i]))
                val text=decodeOutput(scores,reader.getOutputTensor(0).shape(),widths[i])
                if(text.size<2 || text[0]<minConfidence*10000) continue
                val value=buildString { for(n in 1..text.lastIndex) append(labels.optString(text[n]," ")) }
                val xs=(0..6 step 2).map { p[it] }; val ys=(1..7 step 2).map { p[it] }
                results.put(JSONObject().put("text",value).put("confidence",text[0]/10000)
                    .put("left",floor(xs.min()).toInt())
                    .put("top",floor(ys.min()).toInt())
                    .put("right",ceil(xs.max()).toInt()+1)
                    .put("bottom",ceil(ys.max()).toInt()+1))
            }
        } finally {
            readers.forEach { it.close() }
        }
        return results
    }
}
