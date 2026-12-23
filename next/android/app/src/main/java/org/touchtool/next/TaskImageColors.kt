package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

internal object TaskImageColors {
    private fun rgb(text:String):IntArray{
        val c=text.substringBefore('@').trim('(',')').split(',').map{it.trim().toInt()}.toIntArray()
        require(c.size==3&&c.all{it in 0..255})
        return c
    }
    private fun lab(c:IntArray):DoubleArray{
        val (r,g,b)=c.map{val s=it/255.0;if(s<=0.04045)s/12.92 else ((s+0.055)/1.055).pow(2.4)}
        val l=Math.cbrt(0.4122214708*r+0.5363325363*g+0.0514459929*b)
        val m=Math.cbrt(0.2119034982*r+0.6806995451*g+0.1073969566*b)
        val s=Math.cbrt(0.0883024619*r+0.2817188376*g+0.6299787005*b)
        return doubleArrayOf(0.2104542553*l+0.793617785*m-0.0040720468*s,
            1.9779984951*l-2.428592205*m+0.4505937099*s,0.0259040371*l+0.7827717662*m-0.808675766*s)
    }
    fun equal(args:JSONArray):Boolean{
        val a=rgb(args.getString(0))
        val b=rgb(args.getString(1))
        val delta=DoubleArray(3){abs(a[it]-b[it]).toDouble()}
        val limit=args.optInt(2,5).coerceAtLeast(0)
        val metric=args.optString(3)
        val dist=when(metric){
            "完全相同","0"->if(a.contentEquals(b))0.0 else 255.0
            "RGB 距离","2"->sqrt(delta.sumOf{it*it}/3)
            "RGB 加权","3"->(delta[0]*2+delta[1]*4+delta[2]*3)/9
            "色相","色相+饱和度","4","5"->{
                fun hsv(v:IntArray)=FloatArray(3).also{Color.RGBToHSV(v[0],v[1],v[2],it)}
                val x=hsv(a)
                val y=hsv(b)
                val hue=abs(x[0]-y[0]).toDouble()
                val h=if(x[1]==0f||y[1]==0f)delta.max() else min(hue,360-hue)*255/180
                if(metric=="色相"||metric=="4")h else h*0.7+abs(x[1]-y[1])*255*0.3
            }
            "OkLab 感知","6"->{
                val x=lab(a)
                val y=lab(b)
                min(255.0,sqrt(x.indices.sumOf{(x[it]-y[it]).pow(2)})/0.75*255)
            }
            else->delta.max()
        }
        return dist<=limit
    }
    private data class Dot(val x:Int,val y:Int,val color:Int)
    // 与原生多点查找保持相同的首色密度分界、负偏移及扫描顺序。
    fun pattern(b:Bitmap,args:JSONArray,area:Rect):JSONObject{
        val hits=JSONArray()
        val out=JSONObject().put("匹配区域",hits).put("branch",1).put("匹配数量",0)
        val dots=runCatching{args.getString(1).lines().filter{it.isNotBlank()}.mapIndexed{i,line->
            val fields=line.trim().split(Regex("[,，\\s]+"))
            val value=fields[if(i==0)fields.lastIndex else 2].removePrefix("#")
            require(value.length==6||value.length==8)
            Dot(if(i==0)0 else fields[0].toInt(),if(i==0)0 else fields[1].toInt(),value.takeLast(6).toInt(16))
        }}.getOrNull()?:return out
        if(dots.isEmpty())return out
        val tol=args.optInt(2,10).coerceIn(0,255)
        val limit=if(args.optBoolean(4,true))50 else 1
        val left=dots.minOf{it.x}
        val right=dots.maxOf{it.x}
        val top=dots.minOf{it.y}
        val bottom=dots.maxOf{it.y}
        val w=area.width()
        val h=area.height()
        if(right.toLong()-left>=w||bottom.toLong()-top>=h)return out
        val px=IntArray(w*h)
        b.getPixels(px,0,w,area.left,area.top,w,h)
        fun fits(c:Int,q:Int,strict:Boolean):Boolean{
            val r=abs(Color.red(c)-Color.red(q))
            val g=abs(Color.green(c)-Color.green(q))
            val blue=abs(Color.blue(c)-Color.blue(q))
            return if(strict)maxOf(r,g,blue)<=tol else (r+g+blue)/3<=tol
        }
        val dense=dots.size>1&&px.count{fits(it,dots[0].color,true)}>4096
        search@for(y in -top until h-bottom)for(x in -left until w-right){
            if(dots.indices.all{i->val d=dots[i];fits(px[(y+d.y)*w+x+d.x],d.color,i==0||dense)}){
                val r=Rect(x+left,y+top,x+right+1,y+bottom+1)
                r.offset(area.left,area.top)
                hits.put(TaskImages.area(b.width,r))
                if(hits.length()>=limit)break@search
            }
        }
        return out.put("branch",if(hits.length()>0)0 else 1).put("匹配数量",hits.length())
    }
}
