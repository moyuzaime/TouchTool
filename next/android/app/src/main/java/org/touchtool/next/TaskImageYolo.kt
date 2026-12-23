package org.touchtool.next

import android.content.Context
import android.graphics.*
import org.json.JSONArray
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 仅执行应用内部模型目录中的已安装模型。 */
internal object TaskImageYolo {
    data class Hit(val label:String,val confidence:Float,val box:RectF)

    /** 分别处理已做 NMS 的 xyxy 模型与按类别输出的中心坐标模型。 */
    internal fun decode(v:FloatArray,shape:IntArray,labels:List<String>,nms:Boolean,min:Float):List<Hit>{
        require(shape.size==3&&shape[0]==1)
        val result=ArrayList<Hit>()
        if(!nms){
            require(shape[2]>=6)
            repeat(shape[1]){ i ->
                val j=i*shape[2]
                if(v[j+4]>=min) result.add(Hit(labels[v[j+5].toInt()],v[j+4],RectF(v[j],v[j+1],v[j+2],v[j+3])))
            }
            return result
        }
        require(labels.isNotEmpty()&&shape[1]>=4+labels.size)
        val n=shape[2]
        repeat(n){i->
            val index=labels.indices.maxByOrNull{v[(4+it)*n+i]}!!
            val confidence=v[(4+index)*n+i]
            if(confidence>=min){
                val x=v[i];val y=v[n+i];val w=v[2*n+i]/2;val h=v[3*n+i]/2
                result.add(Hit(labels[index],confidence,RectF(x-w,y-h,x+w,y+h)))
            }
        }
        val kept=ArrayList<Hit>()
        for(candidate in result.sortedByDescending{it.confidence}){
            if(kept.none{
                val a=it.box;val b=candidate.box
                val common=(minOf(a.right,b.right)-maxOf(a.left,b.left)).coerceAtLeast(0f)*
                    (minOf(a.bottom,b.bottom)-maxOf(a.top,b.top)).coerceAtLeast(0f)
                it.label==candidate.label && common>0.5f*(a.width()*a.height()+b.width()*b.height()-common)
            })kept.add(candidate)
        }
        return kept
    }

    /** 按模型尺寸等比补边，推理完成后将检测框还原到输入图片。 */
    fun run(context:Context,b:Bitmap,p:JSONObject):JSONObject{
        val root=File(context.filesDir,"model").canonicalFile
        val models=root.listFiles().orEmpty().mapNotNull{ dir->
            runCatching{
                val meta=File(dir,"metadata.json")
                require(dir.canonicalFile==dir&&meta.canonicalFile==meta&&meta.length() in 1..4194304L)
                dir to JSONObject(meta.readText())
            }.getOrNull()
        }.filter{it.second.optString("type")=="YOLO"}.sortedBy{it.second.optLong("time")}
        val name=p.optString("模型")
        val (dir,meta)=models.firstOrNull{it.second.optString("name")==name}
            ?:models.getOrNull(if(name.isBlank())0 else name.toIntOrNull()?:-1)?:error("需要Yolo模型")
        val config=meta.getJSONObject("modelConfig")
        val file=File(dir,config.getString("modelName")+".tflite").canonicalFile
        require(file.parentFile==dir&&file.isFile)
        val labels=meta.getJSONArray("labels").let{l-> List(l.length()){l.getString(it)}}
        return Interpreter(file,Interpreter.Options().setNumThreads(2)).use{engine->
            val shape=engine.getInputTensor(0).shape()
            require(shape.size==4&&shape[0]==1&&shape[3]==3)
            val w=shape[2];val h=shape[1]
            require(w in 1..4096&&h in 1..4096&&w*h<=4194304)
            val scale=minOf(w.toFloat()/b.width,h.toFloat()/b.height)
            val nw=(scale*b.width).toInt().coerceAtLeast(1);val nh=(scale*b.height).toInt().coerceAtLeast(1)
            val dx=(w-nw)/2f;val dy=(h-nh)/2f
            val pixels=IntArray(w*h)
            val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            try{
                val c=Canvas(bitmap)
                c.drawColor(Color.rgb(114,114,114))
                c.drawBitmap(b,null,RectF(dx,dy,dx+nw,dy+nh),Paint(Paint.FILTER_BITMAP_FLAG))
                bitmap.getPixels(pixels,0,w,0,0,w,h)
            }finally{bitmap.recycle()}
            val input=ByteBuffer.allocateDirect(w*h*12).order(ByteOrder.nativeOrder())
            for(px in pixels)input.putFloat(Color.red(px)/255f).putFloat(Color.green(px)/255f).putFloat(Color.blue(px)/255f)
            input.rewind()
            val tensor=engine.getOutputTensor(0)
            require(tensor.numBytes() in 4..67108864)
            val output=ByteBuffer.allocateDirect(tensor.numBytes()).order(ByteOrder.nativeOrder())
            engine.run(input,output)
            output.rewind()
            val raw=FloatArray(output.capacity()/4)
            output.asFloatBuffer().get(raw)
            val hits=decode(raw,tensor.shape(),labels,config.optBoolean("needNMS"),p.optInt("置信度",80)/100f)
            val areas=hits.map{
                val a=it.box
                TaskImages.area(b.width,Rect(((a.left*w-dx)/scale).toInt(),((a.top*h-dy)/scale).toInt(),
                    ((a.right*w-dx)/scale).toInt(),((a.bottom*h-dy)/scale).toInt()))
            }
            JSONObject().put("branch",0).put("所有目标",JSONArray(hits.map{it.label}))
                .put("区域列表",JSONArray(areas)).put("置信度",JSONArray(hits.map{(it.confidence*100).toInt()}))
        }
    }
}
