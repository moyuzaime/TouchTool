package org.touchtool.next

import android.app.KeyguardManager
import android.content.Context
import android.hardware.*
import android.media.AudioManager
import android.os.SystemClock
import org.json.JSONObject
import kotlin.math.acos
import kotlin.math.sqrt

/** 按已启用的卡片挑选硬件，服务退出时注销；不访问应用窗口。 */
internal class TriggerSensors(
    host:Context, plans:List<JSONObject>, private val emit:(String,JSONObject)->Unit
): SensorEventListener {
    private val manager=host.getSystemService(SensorManager::class.java)
    private val audio=host.getSystemService(AudioManager::class.java)
    private val keyguard=host.getSystemService(KeyguardManager::class.java)
    private val enabled=plans.mapNotNull { it.optInt("sensor",-1).takeIf { v->v in 0..3 } }.toSet()
    private val flip=TaskEventMath.Flip()
    private val rules=plans.filter{it.optString("kind")=="INVERT_START"}.map{ plan->
        val limits=plan.getJSONArray("limits")
        plan to TaskEventMath.Invert(plan.getInt("angle"),LongArray(6){limits.getLong(it)})
    }
    private val gravity=1 in enabled || rules.isNotEmpty()
    private val filtered=DoubleArray(3){Double.NaN}
    private val fallback:Boolean
    private val last=LongArray(4){-2000}
    private var lastRingCheck=-500L
    private var ringing=false

    init {
        fallback=gravity && !listen(Sensor.TYPE_GRAVITY)
        if (fallback||0 in enabled)listen(Sensor.TYPE_ACCELEROMETER)
        if(2 in enabled)listen(Sensor.TYPE_PROXIMITY,SensorManager.SENSOR_DELAY_NORMAL)
        if(3 in enabled)listen(Sensor.TYPE_LIGHT,SensorManager.SENSOR_DELAY_NORMAL)
    }

    private fun listen(kind:Int,rate:Int=SensorManager.SENSOR_DELAY_GAME):Boolean {
        val sensor=manager.getDefaultSensor(kind) ?: return false
        return runCatching{manager.registerListener(this,sensor,rate)}.getOrDefault(false)
    }

    fun close()=manager.unregisterListener(this)
    fun screen(on:Boolean) { if(on) rules.forEach { it.second.screen(SystemClock.elapsedRealtime()) } }

    override fun onAccuracyChanged(sensor:Sensor?,accuracy:Int)=Unit

    override fun onSensorChanged(event:SensorEvent){
        val a=event.values
        val now=SystemClock.elapsedRealtime()
        fun send(type:Int,v:Double,direction:Int=0) {
            if(!v.isFinite() || now-last[type]<(if(type==3)2000 else 1000))return
            last[type]=now
            emit("SENSOR_START",JSONObject().put("type",type).put("value",v).put("direction",direction)
                .put("scope",keyguard.isKeyguardLocked))
        }
        when(event.sensor.type){
            Sensor.TYPE_LIGHT->{if(a[0]>=1f)send(3,a[0].toDouble());return}
            Sensor.TYPE_PROXIMITY->{if(a[0]<5f || a[0]<event.sensor.maximumRange/2)send(2,a[0].toDouble());return}
            Sensor.TYPE_ACCELEROMETER->{
                val v=sqrt((a[0]*a[0]+a[1]*a[1]+a[2]*a[2]).toDouble())
                if(0 in enabled && v>=8)send(0,v)
                if(!fallback)return
                for(i in 0..2)filtered[i]=if(filtered[i].isNaN())a[i].toDouble() else filtered[i]+(a[i]-filtered[i])*0.25
            }
            Sensor.TYPE_GRAVITY->for(i in 0..2)filtered[i]=a[i].toDouble()
            else->return
        }
        if(1 in enabled) {
            val mask=flip.sample(filtered[2],now)
            if(mask!=0)send(1,filtered[2],mask)
        }
        if(rules.isEmpty()||SystemClock.elapsedRealtimeNanos()-event.timestamp>300000000L)return
        val magnitude=sqrt(filtered.sumOf { it*it })
        if(magnitude !in 9.80665*0.75..9.80665*1.25)return
        if(now-lastRingCheck>=500){ringing=audio.mode==AudioManager.MODE_RINGTONE;lastRingCheck=now}
        if(ringing)return
        val deg=Math.toDegrees(acos((-filtered[1]/magnitude).coerceIn(-1.0,1.0)))
        TaskSensors.invert(deg,null)
        for((plan,rule) in rules){
            val signal=rule.sample(deg,now)
            if(signal!=0)TaskSensors.invert(deg,signal==2)
            if(signal!=0)emit("INVERT_START",JSONObject().put("task",plan.getLong("task")).put("entry",plan.getInt("entry"))
                .put("value",deg).put("wake",signal==2).put("scope",keyguard.isKeyguardLocked))
        }
    }
}
