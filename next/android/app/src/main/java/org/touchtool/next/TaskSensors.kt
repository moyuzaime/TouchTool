package org.touchtool.next

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/** 蓝图中的单次等待和屏幕操作。只使用用户已授权的系统 API，任务停止即解除监听。 */
@Suppress("DEPRECATION")
internal object TaskSensors {
    private val kinds=listOf("加速度","磁力","陀螺仪","光线","距离","重力","线性加速度","旋转矢量","环境温度","气压","湿度","方向","计步")
    private val types=intArrayOf(Sensor.TYPE_ACCELEROMETER,Sensor.TYPE_MAGNETIC_FIELD,Sensor.TYPE_GYROSCOPE,
        Sensor.TYPE_LIGHT,Sensor.TYPE_PROXIMITY,Sensor.TYPE_GRAVITY,Sensor.TYPE_LINEAR_ACCELERATION,
        Sensor.TYPE_ROTATION_VECTOR,Sensor.TYPE_AMBIENT_TEMPERATURE,Sensor.TYPE_PRESSURE,Sensor.TYPE_RELATIVE_HUMIDITY,
        Sensor.TYPE_ORIENTATION,Sensor.TYPE_STEP_COUNTER)
    private val rates=intArrayOf(SensorManager.SENSOR_DELAY_FASTEST,SensorManager.SENSOR_DELAY_GAME,
        SensorManager.SENSOR_DELAY_UI,SensorManager.SENSOR_DELAY_NORMAL)
    private val settingNames=listOf("屏幕亮度","自动亮度","屏幕超时","自动旋转","字体缩放","震动反馈","触摸音效","震动响铃","指针速度",
        "24 小时制","铃声","通知铃声","自动日期时间","勿扰模式","飞行模式","充电时常亮","窗口动画缩放","过渡动画缩放","动画时长缩放","默认输入法")
    private val settingKeys=listOf(Settings.System.SCREEN_BRIGHTNESS,Settings.System.SCREEN_BRIGHTNESS_MODE,
        Settings.System.SCREEN_OFF_TIMEOUT,Settings.System.ACCELEROMETER_ROTATION,Settings.System.FONT_SCALE,
        Settings.System.HAPTIC_FEEDBACK_ENABLED,Settings.System.SOUND_EFFECTS_ENABLED,Settings.System.VIBRATE_ON,
        "pointer_speed",Settings.System.TIME_12_24,Settings.System.RINGTONE,Settings.System.NOTIFICATION_SOUND,
        Settings.Global.AUTO_TIME,"zen_mode",Settings.Global.AIRPLANE_MODE_ON,Settings.Global.STAY_ON_WHILE_PLUGGED_IN,
        Settings.Global.WINDOW_ANIMATION_SCALE,Settings.Global.TRANSITION_ANIMATION_SCALE,
        Settings.Global.ANIMATOR_DURATION_SCALE,Settings.Secure.DEFAULT_INPUT_METHOD)
    private data class Current(val pkg:String,val activity:String,val window:Int)
    private val windows=ConcurrentHashMap<Int,Current>()
    private data class Angle(val degrees:Double,val wake:Boolean,val at:Long)
    @Volatile private var angle=Angle(180.0,false,0L)

    fun resetWindows(){windows.clear()}
    fun window(event:AccessibilityEvent?){
        if(event?.eventType!=AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)return
        val pkg=event.packageName?.toString()?:return
        val cls=event.className?.toString()?:return
        if(cls.startsWith("android.widget.")||cls.startsWith("android.view."))return
        val screen=if(Build.VERSION.SDK_INT>=33)event.displayId else Display.DEFAULT_DISPLAY
        if(!TaskTriggers.listening("APPLICATION_START")&&!TaskTriggers.listening("APPLICATION_QUIT_START"))return
        val old=windows.put(screen,Current(pkg,cls,event.windowId))
        if(old?.pkg==pkg&&old.activity==cls)return
        fun send(kind:String,p:String,c:String)=TaskTriggers.event(kind,JSONObject().put("pkg",p).put("activity",c).put("display",screen))
        if(old!=null)send("APPLICATION_QUIT_START",old.pkg,old.activity)
        send("APPLICATION_START",pkg,cls)
    }

    fun invert(deg:Double,wake:Boolean?){
        if(deg.isFinite())angle=Angle(deg,wake?:angle.wake,SystemClock.elapsedRealtime())
    }
    private fun index(value:String,items:List<String>,fallback:Int=0):Int{
        val position=value.toIntOrNull()?:items.indexOf(value)
        return if(position in items.indices)position else fallback
    }
    private fun error(message:String)=JSONObject().put("error",message)
    fun run(c:Context,kind:String,a:JSONArray,p:JSONObject,display:Int,id:Long):JSONObject{
        val service=ScreenSampleService.active?:return error("无障碍服务未开启")
        if(!TaskRunner.valid(id))return error("任务已停止")
        fun arg(i:Int,key:String)=p.optString(key,a.optString(i))
        return when(kind){
            "WAIT_IN_APPLICATION"->waitApp(service,display,id,a)
            "SENSOR_WATCH"->watch(c,id,a)
            "INVERT_STATE"->state(c,id,arg(0,"翻转角度"))
            "SWITCH_SCREEN","SCREEN_OFF"->{
                if(display!=Display.DEFAULT_DISPLAY)return error("系统屏幕操作仅适用于主屏")
                if(kind=="SWITCH_SCREEN"&&arg(0,"开关").let{it=="true"||it=="1"})wake(c)
                else{
                    val mode=index(arg(0,"模式"),listOf("自动（优先只熄屏）","只熄屏（需 root）","强制锁屏"))
                    if(kind=="SCREEN_OFF"&&mode==1)return error("只熄屏需要已授权的特权通道")
                    if(Build.VERSION.SDK_INT<28)return error("当前系统不支持无障碍锁屏")
                    if(!service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN))return error("系统拒绝锁屏操作")
                    JSONObject().put("是否成功",true)
                }
            }
            "SYSTEM_SETTING"->setting(c,a,display)
            else->error("未知系统动作")
        }
    }

    // “通用”启用时其余应用和活动为排除条件；空活动列表覆盖该包的全部界面。
    internal fun contains(apps:JSONArray,pkg:String,activity:String):Boolean{
        if(pkg.isBlank())return false
        var common=false
        var match=false
        for(i in 0 until apps.length()){
            val app=apps.optJSONObject(i)?:continue
            val key=app.optString("pkg")
            if(key=="top.bogey.common"){common=true;continue}
            if(key!=pkg)continue
            val classes=app.optJSONArray("classes")
            if(classes==null||classes.length()==0||(0 until classes.length()).any{classes.optString(it)==activity})match=true
        }
        return if(common)!match else match
    }
    private fun waitApp(service:ScreenSampleService,display:Int,id:Long,a:JSONArray):JSONObject{
        val timeout=a.optLong(0,3000).coerceIn(0,Int.MAX_VALUE.toLong())
        val interval=a.optLong(1,100).coerceIn(1,Int.MAX_VALUE.toLong())
        val apps=runCatching{JSONArray(a.optString(2).ifEmpty{"[]"})}.getOrElse{return error("应用或界面列表无效")}
        val end=SystemClock.elapsedRealtime()+timeout
        if(display!=0&&Build.VERSION.SDK_INT<30)return error("当前系统无法获取指定屏幕的应用")
        do{
            if(!TaskRunner.valid(id)||ScreenSampleService.active!==service)break
            val node=if(display==0)service.rootInActiveWindow else if(Build.VERSION.SDK_INT>=30){
                service.windowsOnAllDisplays[display]?.firstOrNull{it.type==AccessibilityWindowInfo.TYPE_APPLICATION&&(it.isActive||it.isFocused)}?.root
            }else null
            if(node!=null){
                val pkg=node.packageName?.toString().orEmpty()
                val activity=windows[display]?.takeIf{it.pkg==pkg&&it.window==node.windowId}?.activity.orEmpty()
                node.recycle()
                if(contains(apps,pkg,activity))return JSONObject().put("branch",0)
            }
            val now=SystemClock.elapsedRealtime()
            if(now>=end)break
            val next=minOf(end,now+interval)
            while(TaskRunner.valid(id)){
                val remaining=next-SystemClock.elapsedRealtime()
                if(remaining<=0)break
                Thread.sleep(minOf(remaining,50))
            }
        }while(SystemClock.elapsedRealtime()<=end)
        return JSONObject().put("branch",1)
    }

    internal fun reached(values:FloatArray,threshold:Float)=threshold<=0f||values.any{abs(it)>=threshold}
    private data class Sample(val data:FloatArray,val accuracy:Int)
    private fun sample(c:Context,id:Long,sensor:Sensor,rate:Int,threshold:Float,timeout:Long):Sample?{
        val manager=c.getSystemService(SensorManager::class.java)
        val result=AtomicReference<Sample?>()
        val arrived=CountDownLatch(1)
        val listener=object:SensorEventListener{
            override fun onAccuracyChanged(sensor:Sensor?,accuracy:Int)=Unit
            override fun onSensorChanged(event:SensorEvent){
                if(result.get()!=null||!event.values.all{it.isFinite()}||!reached(event.values,threshold))return
                if(result.compareAndSet(null,Sample(event.values.clone(),event.accuracy)))arrived.countDown()
            }
        }
        try{
            check(manager.registerListener(listener,sensor,rate,Handler(Looper.getMainLooper())))
            val end=SystemClock.elapsedRealtime()+timeout
            while(TaskRunner.valid(id)&&ScreenSampleService.active!=null){
                val remaining=end-SystemClock.elapsedRealtime()
                if(remaining<=0||arrived.await(minOf(remaining,50),TimeUnit.MILLISECONDS))break
            }
            return result.get()
        }finally{manager.unregisterListener(listener)}
    }
    private fun watch(c:Context,id:Long,a:JSONArray):JSONObject{
        val type=types[index(a.optString(0),kinds)]
        val rate=rates[index(a.optString(2),listOf("最高","较高","普通","省电"),3)]
        val duration=a.optLong(3,30).coerceIn(0,Int.MAX_VALUE.toLong())*1000L
        val result=JSONObject().put("branch",1).put("采样值",JSONArray()).put("精度",0)
        if(type==Sensor.TYPE_STEP_COUNTER&&Build.VERSION.SDK_INT>=29&&c.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)!=PackageManager.PERMISSION_GRANTED)
            return result.put("warning","计步需要身体活动权限")
        val sensor=c.getSystemService(SensorManager::class.java).getDefaultSensor(type)
            ?:return result.put("warning","设备没有此传感器")
        val chosen=try{sample(c,id,sensor,rate,a.optDouble(1,0.0).toFloat(),duration)}
            catch(_:SecurityException){return result.put("warning","系统拒绝读取此传感器")}
            catch(_:IllegalStateException){return result.put("warning","传感器注册失败")}
        return if(chosen==null)result else result.put("branch",0).put("精度",chosen.accuracy).put("采样值",JSONArray(chosen.data.toList()))
    }
    internal fun degrees(values:FloatArray):Double{
        if(values.size<3)return 180.0
        val magnitude=sqrt(values.take(3).sumOf{it.toDouble()*it})
        if(magnitude !in 9.80665*0.75..9.80665*1.25)return 180.0
        return Math.toDegrees(acos((-values[1]/magnitude).coerceIn(-1.0,1.0)))
    }
    private fun state(c:Context,id:Long,threshold:String):JSONObject{
        val limit=intArrayOf(30,40,55)[index(threshold,listOf("严格（30°）","适中（40°）","宽松（55°）"),1)]
        if(SystemClock.elapsedRealtime()-angle.at>300||angle.at==0L){
            val manager=c.getSystemService(SensorManager::class.java)
            val gravity=manager.getDefaultSensor(Sensor.TYPE_GRAVITY)?:manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val fresh=gravity?.let{runCatching{sample(c,id,it,SensorManager.SENSOR_DELAY_GAME,0f,300)}.getOrNull()}
            invert(fresh?.let{degrees(it.data)}?:180.0,null)
        }
        val current=angle
        return JSONObject().put("是否倒立",current.degrees<=limit).put("亮屏触发",current.wake).put("偏离角度",current.degrees)
    }
    @SuppressLint("WakelockTimeout")
    private fun wake(c:Context):JSONObject{
        val power=c.getSystemService(PowerManager::class.java)
        if(!power.isInteractive){
            val lock=power.newWakeLock(PowerManager.FULL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,c.packageName+":Screen")
            try{lock.acquire(1000)}finally{if(lock.isHeld)lock.release()}
        }
        return JSONObject()
    }
    // 设置项采用原版固定映射，绝不把用户输入拼成 Shell 命令。
    internal fun settingValue(index:Int,value:String):String?=when(index){
        4,8,16,17,18->value.toFloatOrNull()?.takeIf{it.isFinite()}?.toString()
        9,10,11,19->value.takeIf{it.isNotEmpty()}
        in settingKeys.indices->value.toIntOrNull()?.toString()
        else->null
    }
    private fun setting(c:Context,a:JSONArray,display:Int):JSONObject{
        if(display!=Display.DEFAULT_DISPLAY)return error("系统设置仅适用于主屏")
        val item=index(a.optString(0),settingNames,-1)
        val channel=index(a.optString(2),listOf("自动","系统 API","Shell（root/Shizuku）"),-1)
        if(item<0||channel<0)return error("设置项或写入通道无效")
        if(channel==2)return error("Shell 通道不可用（root/Shizuku 未就绪）")
        val value=settingValue(item,a.optString(1))?:return error("设置值无效")
        if(item>=12)return error("该设置项需要额外系统授权")
        if(!Settings.System.canWrite(c))return error("无系统设置写入权限（WRITE_SETTINGS）")
        val ok=try{Settings.System.putString(c.contentResolver,settingKeys[item],value)}
            catch(_:SecurityException){false}catch(_:IllegalArgumentException){false}
        return if(ok)JSONObject()else error("系统拒绝写入此设置项")
    }
}
