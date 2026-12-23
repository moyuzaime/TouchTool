package org.touchtool.next

import android.app.AlarmManager
import android.app.KeyguardManager
import android.bluetooth.BluetoothDevice
import android.content.*
import android.net.*
import android.net.wifi.WifiManager
import android.os.*
import android.view.InputDevice
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/** 仅服务在线且有对应启用卡时订阅。窗口切换仅使用包名、类名及屏幕标识。 */
internal object TaskTriggers {
    private val main = Handler(Looper.getMainLooper())
    private var app:Context? = null
    private var current:Subscriptions? = null
    private val pending = Runnable { configure() }
    private val timers = mutableMapOf<String, AlarmManager.OnAlarmListener>()
    private val held = mutableMapOf<Pair<Int,Int>,List<Runnable>>()

    fun start(context:Context) {
        if (TaskStore.isolated!=null) return
        stop()
        app=context.applicationContext
        // 服务冷启动时可能还没有 Activity，首次绑定负责加载磁盘上的任务。
        val window=Bridge.attach(1,1,0)
        if (window>0) Bridge.release(window)
        configure()
    }

    fun stop() {
        windowEvents(false)
        TaskServer.close()
        main.removeCallbacks(pending)
        current?.close()
        current=null
        val host=app ?: return
        val alarms=host.getSystemService(AlarmManager::class.java)
        timers.values.forEach { alarms.cancel(it) }
        timers.clear()
        held.values.flatten().forEach(main::removeCallbacks)
        held.clear()
        app=null
        Bridge.task(12,"""{"kind":"RESET"}""")
    }

    fun refresh() {
        main.removeCallbacks(pending)
        main.postDelayed(pending,120)
    }

    /** 没有应用切换触发器时不订阅系统窗口变化。 */
    private fun windowEvents(on:Boolean){
        if(!on)TaskSensors.resetWindows()
        val service=ScreenSampleService.active?:return
        val info=service.serviceInfo?:return
        val flag=android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val types=if(on)info.eventTypes or flag else info.eventTypes and flag.inv()
        if(types!=info.eventTypes){
            info.eventTypes=types
            service.serviceInfo=info
        }
    }
    private fun configure() {
        val context=app ?: return
        val raw=Bridge.task(11)
        if (raw==current?.raw) return
        val source=JSONArray(raw)
        val plans=List(source.length()){source.getJSONObject(it)}
        windowEvents(plans.any{it.optString("kind") in setOf("APPLICATION_START","APPLICATION_QUIT_START")})
        TaskServer.configure(context,plans)
        current?.close()
        current=null
        held.values.flatten().forEach(main::removeCallbacks)
        held.clear()
        val scheduled=plans.filter{it.getString("kind") in setOf("TIME_START","COUNTDOWN_START","SUNRISE_SUNSET_START","CRON_TRIGGER")}.associateBy{it.toString()}
        val manager=context.getSystemService(AlarmManager::class.java)
        for (name in timers.keys.toList()) if (name !in scheduled) timers.remove(name)?.let { manager.cancel(it) }
        for ((name,plan) in scheduled) if(name !in timers) schedule(manager,name,plan)
        if (plans.isNotEmpty()) {
            val active=Subscriptions(context,raw,plans)
            current=active
            active.connect()
        }
    }

    /** 精确闹钟使用当前进程监听器，不申请权限，不代替用户修改授权。 */
    private fun schedule(manager:AlarmManager,name:String,plan:JSONObject) {
        val now=System.currentTimeMillis()
        val context=app ?: return
        val key="${plan.getLong("task")}:${plan.getInt("entry")}"
        val prefs=context.getSharedPreferences("trigger-fires",Context.MODE_PRIVATE)
        val next=when {
            plan.has("duration")->now+plan.getLong("duration")
            plan.has("cron")->{
                val zone=if(plan.getBoolean("utc"))TimeZone.getTimeZone("UTC") else TimeZone.getDefault()
                runCatching{
                    TaskEventMath.Cron(plan.getString("cron"),zone).next(now,prefs.getLong(key,0),plan.getBoolean("catchUp"))
                }.getOrElse{return}
            }
            plan.getString("kind")=="SUNRISE_SUNSET_START"->{
                val lm=context.getSystemService(android.location.LocationManager::class.java)
                val location=listOf(android.location.LocationManager.NETWORK_PROVIDER,android.location.LocationManager.GPS_PROVIDER)
                    .firstNotNullOfOrNull { provider->try{lm.getLastKnownLocation(provider)}catch(_:SecurityException){null}catch(_:IllegalArgumentException){null} } ?: return
                TaskEventMath.solar(now,location.latitude,location.longitude,plan.getInt("type")==0,plan.getInt("offset"))
            }
            else -> {
            val utc=Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply{timeInMillis=plan.getLong("date")}
            val local=Calendar.getInstance().apply{
                timeInMillis=plan.getLong("time")
                set(utc[Calendar.YEAR],utc[Calendar.MONTH],utc[Calendar.DAY_OF_MONTH])
                set(Calendar.SECOND,0)
                set(Calendar.MILLISECOND,0)
            }
            TaskEventMath.nextAlarm(local.timeInMillis,plan.getLong("period"),now)
            }
        }
        if (next<now) return
        val listener=object:AlarmManager.OnAlarmListener {
            override fun onAlarm() {
                if(timers[name]!==this)return
                if(plan.has("cron"))prefs.edit().putLong(key,System.currentTimeMillis()).apply()
                event(plan.getString("kind"),JSONObject().put("task",plan.getLong("task")).put("entry",plan.getInt("entry")).put("next",next))
                if(plan.optLong("period")>0 || plan.has("cron") || plan.has("offset")) schedule(manager,name,plan)
            }
        }
        runCatching {
            manager.setExact(AlarmManager.RTC_WAKEUP,next,"TouchTool",listener,main)
            timers[name]=listener
        }
    }

    // 调用方必须先通过 ShortcutBridge 校验应用签发的令牌，不能传入外部 URI 参数。
    fun shortcut(verified:String):Boolean {
        if(app==null || ScreenSampleService.active==null)return false
        val payload=runCatching{JSONObject(verified)}.getOrNull() ?: return false
        val task=payload.optLong("launch",-1)
        val entry=payload.optInt("card",-1)
        if(task<=0 || entry<0)return false
        event("OUT_CALL_START",JSONObject().put("task",task).put("entry",entry))
        return true
    }

    // 数据只交给当前已启用的同类启动卡，回写执行器时已在主线程。
    fun listening(kind:String)=current?.has(kind)==true && ScreenSampleService.active!=null
    fun event(kind:String, data:JSONObject) {
        if(Looper.myLooper()!=Looper.getMainLooper()){main.post { event(kind,data) };return}
        val host=app ?: return
        if(current?.has(kind)!=true || ScreenSampleService.active==null) return
        val jobs=JSONArray(Bridge.task(12,data.put("kind",kind).toString()))
        repeat(jobs.length()){TaskRunner.launch(host,jobs.getJSONObject(it))}
    }

    // 网络请求先关联所有本次运行，再启动任务，保证并行任务的首个响应生效。
    fun network(kind:String,data:JSONObject,pending:TaskServer.Pending?) {
        val host=app ?: return
        if (!listening(kind)) return
        val jobs=JSONArray(Bridge.task(12,data.put("kind",kind).toString()))
        if (pending!=null) pending.attach(jobs)
        repeat(jobs.length()){TaskRunner.launch(host,jobs.getJSONObject(it))}
    }

    // 只接收当前 Activity 未被手柄配置弹窗消耗的按键，不拦截系统按键。
    fun key(e:KeyEvent) {
        val active=current ?: return
        if (e.repeatCount!=0) return
        val code=e.keyCode
        if(e.action==KeyEvent.ACTION_DOWN && code in intArrayOf(24,25,85,87,88)){
            event(if(code==24 || code==25)"VOLUME_KEY_START" else "MEDIA_BUTTON_START",JSONObject().put("code",code))
        }
        if (!active.has("GAMEPAD_START"))return
        val device=e.device ?: return
        if(device.name.startsWith("TouchTool Virtual Pad") ||
            (!device.supportsSource(InputDevice.SOURCE_GAMEPAD) && !device.supportsSource(InputDevice.SOURCE_JOYSTICK))) return
        val button=TaskEventMath.buttons[code] ?: return
        val id=e.deviceId to code
        held.remove(id)?.forEach(main::removeCallbacks)
        fun send(mode:Int,ms:Long=0L) {
            event("GAMEPAD_START",JSONObject().put("button",button.first).put("label",button.second)
                .put("mode",mode).put("hold",ms).put("name",device.name).put("descriptor",device.descriptor))
        }
        if(e.action==KeyEvent.ACTION_DOWN){
            send(0)
            held[id]=active.plans.filter{it.optString("button")==button.first && it.optInt("mode")==2}
                .map { it.getLong("threshold") }.distinct().map { ms->
                    Runnable { if (active===current)send(2,ms) }.also { main.postDelayed(it,ms) }
                }
        } else if(e.action==KeyEvent.ACTION_UP && !e.isCanceled) send(1)
    }

    private class Subscriptions(val host:Context,val raw:String,val plans:List<JSONObject>){
        private val kinds=plans.map{it.getString("kind")}.toSet()
        private val cleanup=mutableListOf<()->Unit>()
        private var sensors:TriggerSensors?=null
        fun has(name:String)=name in kinds
        fun close(){
            cleanup.forEach { runCatching(it) }
            cleanup.clear()
            sensors?.close()
        }
        private fun listen(filter:IntentFilter,block:(Intent)->Unit) {
            val receiver=object:BroadcastReceiver(){
                override fun onReceive(context:Context,intent:Intent) {
                    if (current===this@Subscriptions && !isInitialStickyBroadcast) runCatching{block(intent)}
                }
            }
            runCatching {
                if(Build.VERSION.SDK_INT>=33)host.registerReceiver(receiver,filter,Context.RECEIVER_EXPORTED)
                else host.registerReceiver(receiver,filter)
                cleanup.add{host.unregisterReceiver(receiver)}
            }
        }

        @Suppress("DEPRECATION")
        fun connect(){
            if(has("BATTERY_START"))listen(IntentFilter(Intent.ACTION_BATTERY_CHANGED)){i->
                val level=i.getIntExtra(BatteryManager.EXTRA_LEVEL,-1)
                val scale=i.getIntExtra(BatteryManager.EXTRA_SCALE,100)
                if(level>=0 && scale>0)event("BATTERY_START",JSONObject().put("percent",level*100/scale)
                    .put("state",(i.getIntExtra(BatteryManager.EXTRA_STATUS,1)-1).coerceIn(0,4)))
            }
            if(has("SCREEN_START")||has("INVERT_START"))listen(IntentFilter(Intent.ACTION_SCREEN_ON).apply{
                addAction(Intent.ACTION_SCREEN_OFF);addAction(Intent.ACTION_USER_PRESENT)
            }){i->
                val state=when(i.action){
                    Intent.ACTION_SCREEN_OFF -> 0
                    Intent.ACTION_SCREEN_ON -> if(host.getSystemService(KeyguardManager::class.java).isKeyguardLocked)1 else 2
                    else -> 2
                }
                sensors?.screen(i.action==Intent.ACTION_SCREEN_ON)
                event("SCREEN_START",JSONObject().put("state",state))
            }
            if(has("BLUETOOTH_START") && (Build.VERSION.SDK_INT<31 ||
                host.checkSelfPermission("android.permission.BLUETOOTH_CONNECT")==android.content.pm.PackageManager.PERMISSION_GRANTED)){
                listen(IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED).apply{addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)}){ i->
                    val d=i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return@listen
                    event("BLUETOOTH_START",JSONObject().put("address",d.address).put("name",d.name.orEmpty())
                        .put("active",i.action==BluetoothDevice.ACTION_ACL_CONNECTED))
                }
            }
            if(has("APPLICATION_INSTALLED_START"))listen(IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply{
                addAction(Intent.ACTION_PACKAGE_REMOVED); addDataScheme("package")
            }){ i->
                if(!i.getBooleanExtra(Intent.EXTRA_REPLACING,false))event("APPLICATION_INSTALLED_START",JSONObject()
                    .put("pkg",i.data?.schemeSpecificPart).put("type",if(i.action==Intent.ACTION_PACKAGE_ADDED)0 else 1))
            }
            val actions=plans.mapNotNull{it.optString("action").takeIf(String::isNotEmpty)}.toSet()
            if(actions.isNotEmpty()) listen(IntentFilter().apply{actions.forEach(::addAction)}){ i->
                if(i.action !in actions)return@listen
                val extras=JSONObject()
                i.extras?.let { bundle->for(k in bundle.keySet())bundle.get(k)?.let{extras.put(k,it.toString())} }
                event("BROADCAST_START",JSONObject().put("action",i.action).put("extras",extras))
            }
            if(has("NETWORK_START"))network()
            if(has("SENSOR_START")||has("INVERT_START")){
                sensors=TriggerSensors(host,plans) { kind,value->if(current===this)event(kind,value) }
            }
        }

        // 没有指定 WiFi 时完全不访问 SSID。系统不提供名称时过滤卡不命中。
        @Suppress("DEPRECATION")
        private fun network(){
            val cm=host.getSystemService(ConnectivityManager::class.java)
            val filtered=plans.any { it.optBoolean("filtered") }
            val callback=object:ConnectivityManager.NetworkCallback(){
                var prior=""
                private fun emit(caps:NetworkCapabilities?){
                    main.post {
                        if(current!==this@Subscriptions)return@post
                        val types=JSONArray()
                        val wifi=caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true
                        if(wifi)types.put("WIFI")
                        if(caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)==true)types.put("MOBILE")
                        if(caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)==true)types.put("VPN")
                        if(types.length()==0)types.put("NONE")
                        val data=JSONObject().put("states",types)
                        if (filtered && wifi)runCatching{data.put("ssid",host.getSystemService(WifiManager::class.java).connectionInfo?.ssid)}
                        val value=data.toString()
                        if(value==prior)return@post
                        prior=value
                        event("NETWORK_START",data)
                    }
                }
                override fun onCapabilitiesChanged(network:Network,caps:NetworkCapabilities)=emit(caps)
                override fun onLost(network:Network)=emit(null)
            }
            runCatching {
                cm.registerDefaultNetworkCallback(callback)
                cleanup.add{cm.unregisterNetworkCallback(callback)}
            }
        }
    }
}
