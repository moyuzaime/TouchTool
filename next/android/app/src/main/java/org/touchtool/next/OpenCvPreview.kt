package org.touchtool.next

import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/** 两条路径与原版共用 OpenCV 4.11 的相关系数、平方差和 Canny 算子。
 * Rust 持有搜索策略、候选坐标和复核逻辑，JNI 仅传递紧密排列的像素与分数图。 */
internal object OpenCvPreview {
    private inline fun <T> matrix(bytes:ByteArray, width:Int, channels:Int, block:(Long)->T):T {
        require(width>0 && channels in listOf(1,3) && bytes.isNotEmpty() && bytes.size%(width*channels)==0)
        val handle=Mat.n_Mat(bytes.size/(width*channels),width,if(channels==1)0 else 16)
        check(handle!=0L)
        try {
            check(Mat.nPutB(handle,0,0,bytes.size,bytes)==bytes.size)
            return block(handle)
        }finally{Mat.n_delete(handle)}
    }

    private inline fun <T> output(block:(Long)->T):T {
        val handle=Mat.n_Mat()
        check(handle!=0L)
        try{return block(handle)}finally{Mat.n_delete(handle)}
    }

    // 与 native-lib.cpp 的 resizedPattern 同步。颜色按比例采样，二值掩码按结果尺寸取最近邻。
    fun scaledTemplate(pixels:IntArray,width:Int,factor:Double):IntArray {
        if(factor==1.0)return pixels
        val w=kotlin.math.round(width*factor).toInt()
        val h=kotlin.math.round((pixels.size/width)*factor).toInt()
        require(w>0 && h>0)
        val bgr=ByteArray(pixels.size*3)
        val mask=if(pixels.any { it ushr 24 < 255 })ByteArray(pixels.size) else null
        for(i in pixels.indices){
            val pixel=pixels[i]
            bgr[i*3]=pixel.toByte()
            bgr[i*3+1]=(pixel ushr 8).toByte()
            bgr[i*3+2]=(pixel ushr 16).toByte()
            if(mask!=null)mask[i]=if(pixel<0)(-1).toByte() else 0
        }
        fun resize(bytes:ByteArray,channels:Int)=resizePlane(bytes,width,channels,factor,channels==1)
        val rgb=resize(bgr,3)
        val alpha=mask?.let { resize(it,1) }
        return IntArray(w*h){ i->
            (if(alpha==null || alpha[i].toInt()!=0) -0x1000000 else 0) or
                ((rgb[i*3+2].toInt() and 255) shl 16) or
                ((rgb[i*3+1].toInt() and 255) shl 8) or (rgb[i*3].toInt() and 255)
        }
    }

    // 掩码走最近邻，灰度与 BGR 通道使用相同的颜色插值。
    @JvmStatic fun resizePlane(bytes:ByteArray,width:Int,channels:Int,factor:Double,mask:Boolean):ByteArray {
        val w=kotlin.math.round(width*factor).toInt()
        val h=kotlin.math.round((bytes.size/(width*channels))*factor).toInt()
        require(w>0 && h>0)
        return matrix(bytes,width,channels){ src->
            output { dst->
                if(mask) Imgproc.resize_0(src,dst,w.toDouble(),h.toDouble(),0.0,0.0,0)
                else Imgproc.resize_0(src,dst,0.0,0.0,factor,factor,if(factor<1)3 else 1)
                ByteArray(w*h*channels).also { check(Mat.nGetB(dst,0,0,it.size,it)==it.size) }
            }
        }
    }

    @JvmStatic fun edges(gray:ByteArray,width:Int,low:Int):ByteArray =
        matrix(gray,width,1){src->
            output {dst->
                Imgproc.Canny_2(src,dst,low.toDouble(),low*3.0)
                ByteArray(gray.size).also { check(Mat.nGetB(dst,0,0,it.size,it)==it.size) }
            }
        }

    @JvmStatic fun scores(frame:ByteArray,pattern:ByteArray,mask:ByteArray,
                          width:Int,tw:Int,channels:Int,squared:Boolean):FloatArray {
        val rows=frame.size/(width*channels)-pattern.size/(tw*channels)+1
        require(rows>0 && width>=tw)
        return matrix(frame,width,channels){src->
            matrix(pattern,tw,channels){tmp->
                output{result->
                    if(mask.isNotEmpty()){
                        require(mask.size*channels==pattern.size)
                        matrix(mask,tw,1){alpha->
                            Imgproc.matchTemplate_0(src,tmp,result,Imgproc.TM_SQDIFF,alpha)
                        }
                    }else{
                        val method=if(squared) Imgproc.TM_SQDIFF else Imgproc.TM_CCOEFF_NORMED
                        Imgproc.matchTemplate_1(src,tmp,result,method)
                    }
                    FloatArray(rows*(width-tw+1)).also{
                        val bytes=Mat.nGetF(result,0,0,it.size,it)
                        check(bytes==it.size*Float.SIZE_BYTES || bytes==it.size)
                    }
                }
            }
        }
    }
}
