package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import org.json.JSONArray
import kotlin.math.abs

/** 同原版 FrameMath 的亮度网格与 64 位差分哈希。 */
internal object TaskImageScreen {
    data class Frame(val width:Int,val height:Int,val cells:DoubleArray,val hash:Long){
        fun change(other:Frame,threshold:Int):Pair<Boolean,Boolean>{
            val count=cells.indices.count{abs(cells[it]-other.cells[it])>=12}
            return Pair(count>=threshold.coerceIn(1,288)||java.lang.Long.bitCount(hash xor other.hash)>=4,count>=72)
        }
    }
    fun frame(image:Bitmap,r:Rect):Frame{
        fun light(x:Double,y:Double):Double{
            val px=image.getPixel(r.left+(x*r.width()).toInt(),r.top+(y*r.height()).toInt())
            return Color.red(px)*.299+Color.green(px)*.587+Color.blue(px)*.114
        }
        val cells=DoubleArray(288){i->
            var sum=0.0
            for(y in 0..3)for(x in 0..3)sum+=light((i%12+(x+.5)/4)/12,(i/12+(y+.5)/4)/24)
            sum/16
        }
        var hash=0L
        for(y in 0..7){
            var previous=0.0
            for(x in 0..8){
                val next=light((x+.5)/9,(y+.5)/8)
                if(x>0&&next>previous)hash=hash or (1L shl (y*8+x-1))
                previous=next
            }
        }
        return Frame(image.width,image.height,cells,hash)
    }

    /** 只接受无障碍服务已脱敏的快照，不访问原节点。 */
    fun read(nodes:JSONArray,w:Int,h:Int,ocr:()->List<String>):String{
        val rows=List(minOf(nodes.length(),800)){nodes.getJSONArray(it)}
        val parents=rows.map{it.optInt(4,-1)}.toSet()
        var named=0
        var clickable=0
        var labeled=0
        var large=false
        val text=buildList{
            rows.forEachIndexed{i,row->
                val obj=row.optJSONObject(6)?:return@forEachIndexed
                val value=obj.optString("text")
                if(value.isNotEmpty())add(value)
                val has=value.isNotBlank()||obj.optString("desc").isNotBlank()
                if(has)named++
                if(obj.optBoolean("clickable")){clickable++;if(has)labeled++}
                if(!has&&i in parents&&(row.getInt(2)-row.getInt(0)).toLong()*(row.getInt(3)-row.getInt(1))>=w.toDouble()*h*.15)large=true
            }
        }.joinToString("\n").trim()
        val good=named>=8&&labeled*2>=clickable&&!large
        if(good&&text.isNotEmpty())return text
        val cjk=text.any{it in '一'..'鿿'}
        val extra=ocr().map{it.trim()}.distinct().filter{line->
            line.length>=2&&!text.contains(line)&&!line.matches(Regex("""[\p{Punct}\s]+"""))&&
                !(cjk&&line.matches(Regex("""[A-Za-z0-9\s.,:;!?+\-*/=]+""")))
        }
        return if(good&&extra.size<3)text else (listOf(text)+extra).filter{it.isNotBlank()}.joinToString("\n")
    }
}
