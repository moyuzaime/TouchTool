package org.touchtool.next

import org.json.JSONArray
import org.json.JSONObject
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 同帧对照直接使用项目自带的 OpenCV，与 Rust 分支共用区域、模板缩放和阈值。 */
internal object OpenCvPreview {
    // 逐行写入，避免分配第二份全屏三通道缓冲区。
    private inline fun <T> withInput(data:IntArray,stride:Int,x:Int,y:Int,w:Int,h:Int,gray:Boolean,block:(Long)->T):T {
        require(x>=0 && y>=0 && w>0 && h>0 && x+w<=stride && y+h<=data.size/stride)
        val channels=if(gray)1 else 3
        val handle=Mat.n_Mat(h,w,if(gray)0 else 16) // CV_8UC1 / CV_8UC3
        check(handle!=0L)
        try{
            val row=ByteArray(w*channels)
            repeat(h){j->
                val start=(y+j)*stride+x
                var k=0
                repeat(w){i->
                    val c=data[start+i]
                    val r=(c ushr 16) and 255
                    val g=(c ushr 8) and 255
                    val b=c and 255
                    if(gray)row[k++]=((r*77+g*150+b*29) ushr 8).toByte()
                    else{
                        row[k++]=r.toByte()
                        row[k++]=g.toByte()
                        row[k++]=b.toByte()
                    }
                }
                check(Mat.nPutB(handle,j,0,row.size,row)==row.size)
            }
            return block(handle)
        }finally{Mat.n_delete(handle)}
    }

    // 平坦模板的相关系数恒为一，改为平方差并换算为相似度。
    private fun scoreMap(source:Long,template:Long,w:Int,h:Int,flat:Boolean,normalizer:Float):FloatArray {
        val result=Mat.n_Mat()
        check(result!=0L)
        try {
            Imgproc.matchTemplate_1(source,template,result,if(flat)Imgproc.TM_SQDIFF else Imgproc.TM_CCOEFF_NORMED)
            val scores=FloatArray(w*h)
            val bytes=Mat.nGetF(result,0,0,scores.size,scores)
            check(bytes==scores.size*Float.SIZE_BYTES || bytes==scores.size)
            if(flat)for(i in scores.indices)scores[i]=1f-sqrt(scores[i].coerceAtLeast(0f)/normalizer)
            return scores
        }finally{Mat.n_delete(result)}
    }

    fun search(screen:IntArray,target:IntArray,cfg:JSONObject):JSONArray {
        val sw=cfg.getInt("width")
        val tw=cfg.getInt("tw")
        require(sw>0 && tw>0 && target.isNotEmpty() && target.size%tw==0)
        val th=target.size/tw
        val area=cfg.getJSONArray("rect")
        val left=area.getInt(0).coerceIn(0,sw)
        val top=area.getInt(1).coerceIn(0,screen.size/sw)
        val width=area.getInt(2).coerceAtMost(sw)-left
        val height=area.getInt(3).coerceAtMost(screen.size/sw)-top
        val hits=JSONArray()
        if(width<tw || height<th)return hits
        val params=cfg.getJSONObject("params")
        val gray=params.optString("识别方式")=="高级组合" && params.optString("匹配算法")=="灰度"
        val flat=target.all{(it and 0xffffff)==(target[0] and 0xffffff)}
        val rw=width-tw+1
        val rh=height-th+1
        val scores=withInput(screen,sw,left,top,width,height,gray){src->
            withInput(target,tw,0,0,tw,th,gray){tmp->
                scoreMap(src,tmp,rw,rh,flat,255f*255*target.size*(if(gray)1 else 3))
            }
        }
        val threshold=params.optInt("相似度",80).coerceIn(0,100)
        val max=when(cfg.optString("type")){
            "FIND_IMAGE_BATCH"->100
            "FIND_IMAGES"->params.optInt("最多匹配数",100).coerceIn(1,100)
            else->1
        }
        // 已选区域的半宽、半高内只保留最佳候选。
        repeat(max){
            var peak=-1
            var score=Float.NEGATIVE_INFINITY
            for(i in scores.indices)if(scores[i].isFinite() && scores[i]>score){peak=i;score=scores[i]}
            if(peak<0 || score*100f+.001f<threshold)return hits
            val x=peak%rw
            val y=peak/rw
            hits.put(JSONArray(listOf(x+left,y+top,x+left+tw,y+top+th,(score*100f).roundToInt().coerceIn(0,100))))
            for(j in (y-(th-1)/2).coerceAtLeast(0)..(y+(th-1)/2).coerceAtMost(rh-1)){
                scores.fill(Float.NEGATIVE_INFINITY,j*rw+(x-(tw-1)/2).coerceAtLeast(0),j*rw+(x+(tw-1)/2+1).coerceAtMost(rw))
            }
        }
        return hits
    }
}
