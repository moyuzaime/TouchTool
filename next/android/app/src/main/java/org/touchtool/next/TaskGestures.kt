package org.touchtool.next

import android.content.Context
import android.graphics.Point
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.*
import kotlin.random.Random

/** 复用取样页长轨迹分段和多指续接。非主屏不向主屏回放。 */
internal object TaskGestures {
    fun points(kind:String,a:JSONArray,out:JSONObject):JSONArray {
        val rows=JSONArray()
        fun point(n:Int):Point{
            val xy=a.getString(n).substringAfterLast('(').substringBefore(')').split(',')
            return Point(xy[0].trim().toInt(),xy[1].trim().toInt())
        }
        fun duration(n:Int):Long{
            val t=a.getString(n).split(',').map{it.toDouble().toLong().coerceIn(1,3600000)}
            return Random.nextLong(t.min(),t.max()+1)
        }
        fun add(t:Long,id:Int,p:Point,end:Int){rows.put(JSONArray(listOf(t,id,p.x,p.y,end)))}
        when(kind){
            "MULTI_TOUCH_GESTURE"->{
                val start=listOf(point(1),point(2))
                val x=(start[0].x+start[1].x)*.5
                val y=(start[0].y+start[1].y)*.5
                val rotate=a.getString(0)=="双指旋转"
                val angle=if(rotate)Math.toRadians(a.getDouble(5))else 0.0
                val scale=if(rotate)1.0 else max(.05,1+(if(a.getString(3)=="缩小")-1 else 1)*a.getDouble(4)/100)
                val time=duration(6)
                start.forEachIndexed{i,p->add(0,i,p,0)}
                start.forEachIndexed{i,p->
                    val q=Point((x+((p.x-x)*cos(angle)-(p.y-y)*sin(angle))*scale).roundToInt(),
                        (y+((p.x-x)*sin(angle)+(p.y-y)*cos(angle))*scale).roundToInt())
                    add(time,i,q,1)
                    out.put(if(i==0)"一指终点" else "二指终点","("+q.x+","+q.y+")")
                }
            }
            "TOUCH_POINT"->{
                val pos=point(0)
                val offset=a.optInt(2).coerceIn(0,10000)
                pos.offset(Random.nextInt(-offset,offset+1),Random.nextInt(-offset,offset+1))
                add(0,0,pos,0);add(duration(1),0,pos,1)
            }
            else->{
                val s=a.getString(0)
                val input=if(s.startsWith("["))JSONArray(s)else JSONObject(s).getJSONArray("points")
                val factor=a.optDouble(1,1.0).coerceIn(.001,1000.0)
                val offset=a.optInt(2).coerceIn(0,10000)
                val dx=Random.nextInt(-offset,offset+1)
                val dy=Random.nextInt(-offset,offset+1)
                repeat(input.length()){
                    val p=input.getJSONArray(it)
                    val ms=p.getLong(0)
                    add((if(kind=="TOUCH")ms/factor else ms*factor).roundToLong(),p.getInt(1),Point(p.getInt(2)+dx,p.getInt(3)+dy),p.getInt(4))
                }
            }
        }
        return rows
    }

    fun run(c:Context,kind:String,a:JSONArray,display:Int,id:Long,out:JSONObject){
        require(display==0)
        val service=requireNotNull(ScreenSampleService.active)
        val rows=points(kind,a,out)
        val metrics=c.resources.displayMetrics
        val done=CountDownLatch(1)
        var ok=false
        fun active()=TaskRunner.valid(id)&&service===ScreenSampleService.active
        Handler(Looper.getMainLooper()).post{
            if(!SampleGesture.replay(service,rows,Point(metrics.widthPixels,metrics.heightPixels),::active,{done.countDown()},{ok=true},kind=="TOUCH_POINT"))done.countDown()
        }
        val end=android.os.SystemClock.elapsedRealtime()+rows.getJSONArray(rows.length()-1).getLong(0)+5000
        while(!done.await(100,TimeUnit.MILLISECONDS))check(active()&&android.os.SystemClock.elapsedRealtime()<end)
        check(ok)
    }
}

internal object TaskSpeech {
    // 每次发音独立持有引擎，回调后释放，阻塞发音随当前任务取消。
    fun say(c:Context,text:String,wait:Boolean,id:Long){
        val ready=CountDownLatch(1)
        var status=TextToSpeech.ERROR
        val engine=TextToSpeech(c){status=it;ready.countDown()}
        val done=CountDownLatch(1)
        val closed=java.util.concurrent.atomic.AtomicBoolean()
        fun release(){if(closed.compareAndSet(false,true)){engine.shutdown();done.countDown()}}
        try{
            check(ready.await(5,TimeUnit.SECONDS)&&status==TextToSpeech.SUCCESS&&TaskRunner.valid(id))
            engine.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
                override fun onStart(utteranceId:String)=Unit
                override fun onDone(utteranceId:String)=release()
                @Deprecated("平台回调") override fun onError(utteranceId:String)=release()
            })
            check(engine.speak(text,TextToSpeech.QUEUE_FLUSH,null,id.toString())==TextToSpeech.SUCCESS)
            Handler(Looper.getMainLooper()).postDelayed({release()},180000)
            if(wait)while(!done.await(100,TimeUnit.MILLISECONDS))check(TaskRunner.valid(id))
        }catch(e:Exception){release();throw e}
    }
}