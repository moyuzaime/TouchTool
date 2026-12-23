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
    private val worker = Executors.newSingleThreadExecutor()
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
        }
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
    private external fun decode(data:FloatArray,classes:Int):IntArray

    // LiteRT 输入与原版一致，RGB 三通道按 255 归一化。
    private fun Interpreter.runImage(bitmap:Bitmap):FloatArray {
        val pixels = IntArray(bitmap.width*bitmap.height)
        bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
        val input = ByteBuffer.allocateDirect(pixels.size*12).order(ByteOrder.nativeOrder())
        for (p in pixels) {
            input.putFloat(Color.red(p)/255f)
            input.putFloat(Color.green(p)/255f)
            input.putFloat(Color.blue(p)/255f)
        }
        input.rewind()
        val count = getOutputTensor(0).numBytes()
        require(count in 4..67_108_864)
        val output = ByteBuffer.allocateDirect(count).order(ByteOrder.nativeOrder())
        run(input,output)
        output.rewind()
        return FloatArray(count/4).also { output.asFloatBuffer().get(it) }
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
            val scale = min(w.toFloat()/image.width,h.toFloat()/image.height)
            val rw = (image.width*scale).toInt(); val rh = (image.height*scale).toInt()
            val x=(w-rw)/2f; val y=(h-rh)/2f
            val frame=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            Canvas(frame).apply {
                drawColor(Color.rgb(114,114,114))
                drawBitmap(image,null,RectF(x,y,x+rw,y+rh),Paint(Paint.FILTER_BITMAP_FLAG))
            }
            val prob = engine.runImage(frame)
            frame.recycle()
            fun param(name:String,default:Float,limit:Float=1f) =
                det.optDouble(name).toFloat().takeIf { it>0 && it<=limit } ?: default
            boxes(prob,w,h,param("detThreshold",0.1f),param("boxScore",0.3f),param("unclipRatio",1.5f,10f))
                .also { a -> for (i in a.indices) a[i]=(a[i]-(if (i%2==0) x else y))/scale }
        }
        val readers = mutableListOf<Interpreter>()
        try {
            if (points.isEmpty()) return results
            for (file in item.readers) readers.add(Interpreter(file))
            val widths=readers.map { it.getInputTensor(0).shape()[2] }
            require(widths.all { it in 1..8192 })
            for (offset in points.indices step 8) {
                val p=points.copyOfRange(offset,offset+8)
                val w=hypot(p[2]-p[0],p[3]-p[1]); val h=hypot(p[6]-p[0],p[7]-p[1])
                if(w*h<50) continue
                val width=(w*48/h).toInt().coerceIn(1,widths.max())
                val i=widths.indexOfFirst { it>=width }
                val dst=Bitmap.createBitmap(widths[i],48,Bitmap.Config.ARGB_8888)
                val matrix=Matrix()
                if(!matrix.setPolyToPoly(p,0,floatArrayOf(0f,0f,width.toFloat(),0f,width.toFloat(),48f,0f,48f),0,4)) {
                    dst.recycle()
                    continue
                }
                Canvas(dst).apply {
                    clipRect(0,0,width,48)
                    concat(matrix)
                    drawPaint(Paint(Paint.FILTER_BITMAP_FLAG).apply { shader=BitmapShader(image,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP) })
                }
                val reader=readers[i]
                val scores=reader.runImage(dst)
                dst.recycle()
                val text=decode(scores,reader.getOutputTensor(0).shape().last())
                if(text.size<2 || text[0]<minConfidence*10000) continue
                val value=buildString { for(n in 1..text.lastIndex) append(labels.optString(text[n]," ")) }
                val xs=(0..6 step 2).map { p[it] }; val ys=(1..7 step 2).map { p[it] }
                results.put(JSONObject().put("text",value).put("confidence",text[0]/10000)
                    .put("left",floor(xs.min()).toInt().coerceIn(0,image.width))
                    .put("top",floor(ys.min()).toInt().coerceIn(0,image.height))
                    .put("right",(floor(xs.max()).toInt()+1).coerceIn(0,image.width))
                    .put("bottom",(floor(ys.max()).toInt()+1).coerceIn(0,image.height)))
            }
        } finally {
            readers.forEach { it.close() }
        }
        return results
    }
}
