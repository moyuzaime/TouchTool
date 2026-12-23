package org.touchtool.next

import android.graphics.*
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

/** 二维码和条码编解码均在本地完成。 */
internal object TaskImageCodes {
    fun create(text:String,size:Int):JSONObject{
        require(text.isNotEmpty()&&size in 1..4000)
        val matrix=QRCodeWriter().encode(text,BarcodeFormat.QR_CODE,size,size,mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))
        val pixels=IntArray(matrix.width*matrix.height){i->if(matrix[i%matrix.width,i/matrix.width])Color.BLACK else Color.WHITE}
        val image=Bitmap.createBitmap(pixels,matrix.width,matrix.height,Bitmap.Config.ARGB_8888)
        return try{JSONObject().put("二维码",TaskImages.encode(image)).put("branch",0)}finally{image.recycle()}
    }
    fun parse(image:Bitmap,qr:Boolean):JSONObject{
        val w=image.width
        val h=image.height
        val pixels=IntArray(w*h)
        image.getPixels(pixels,0,w,0,0,w,h)
        val source=RGBLuminanceSource(w,h,pixels)
        val hints=mutableMapOf<DecodeHintType,Any>(DecodeHintType.TRY_HARDER to true)
        if(qr)hints[DecodeHintType.POSSIBLE_FORMATS]=listOf(BarcodeFormat.QR_CODE)
        val rows=try{
            val bitmap=BinaryBitmap(HybridBinarizer(source))
            if(qr)listOf(MultiFormatReader().decode(bitmap,hints))
            else GenericMultipleBarcodeReader(MultiFormatReader()).decodeMultiple(bitmap,hints).toList()
        }catch(_:ReaderException){emptyList()}
        val zones=rows.map{r->
            val points=r.resultPoints.orEmpty().filterNotNull()
            val box=if(points.isEmpty())Rect(0,0,w,h)else Rect(
                floor(points.minOf{it.x}).toInt().coerceAtLeast(0),
                floor(points.minOf{it.y}).toInt().coerceAtLeast(0),
                (ceil(points.maxOf{it.x}).toInt()+1).coerceAtMost(w),
                (ceil(points.maxOf{it.y}).toInt()+1).coerceAtMost(h))
            TaskImages.area(w,box)
        }
        return JSONObject().put("branch",0).put("内容",rows.firstOrNull()?.text.orEmpty()).put("识别成功",rows.isNotEmpty())
            .put("文本列表",JSONArray(rows.map{it.text})).put("码制列表",JSONArray(rows.map{it.barcodeFormat.name})).put("区域列表",JSONArray(zones))
    }
}
