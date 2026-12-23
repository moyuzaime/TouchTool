package org.touchtool.next

import android.app.KeyguardManager
import android.content.*
import android.os.*
import android.widget.Toast
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.Executors

/** 执行队列不占用绘制线程。停止后移除等待回调，丢弃已经在途的结果。 */
internal object TaskRunner {
    private val worker = Executors.newFixedThreadPool(4)
    private val running=java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    private val manualRuns=java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    fun manual(id:Long)=manualRuns.contains(id)
    fun valid(id:Long)=running.contains(id)
    private val timeLocal=object:ThreadLocal<java.text.SimpleDateFormat>(){
        override fun initialValue()=java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS",java.util.Locale.ROOT)
    }
    private val main = Handler(Looper.getMainLooper())
    private val active = mutableMapOf<Long, Runnable>()

    private fun finish(id:Long) {
        manualRuns.remove(id)
        running.remove(id)
        TaskNodes.clear(id)
        TaskSockets.close(id)
        TaskServer.finish(id)
        active.remove(id)?.let { main.removeCallbacks(it) }
        TaskDisplays.finish(id)
        RustView.refreshAll()
    }

    fun toggle(context:Context) {
        val job=JSONObject(Bridge.task(1,if(ScreenSampleService.active!=null)"1" else "0"))
        if(job.has("run"))manualRuns.add(job.getLong("run"))
        launch(context,job)
    }

    // 手动与外部事件共用同一调度器和终止回收逻辑。
    fun launch(context:Context,job:JSONObject){
        if(Looper.myLooper()!=Looper.getMainLooper()){
            main.post{launch(context,job)}
            return
        }
        job.optJSONArray("stops")?.let{ ids->repeat(ids.length()){finish(ids.getLong(it))} }
        if(job.has("hint")) Toast.makeText(context,job.getString("hint"),Toast.LENGTH_SHORT).show()
        if(job.has("stop"))finish(job.getLong("stop"))
        if(!job.has("run"))return
        val id=job.getLong("run")
        running.add(id)
        TaskEffects.app=context.applicationContext
        val service=ScreenSampleService.active
        val error=TaskDisplays.begin(context,job)
        val display=context.getSystemService(android.hardware.display.DisplayManager::class.java)
            .getDisplay(TaskDisplays.displayId(id))
        val metrics=display?.let{context.createDisplayContext(it).resources.displayMetrics}?:context.resources.displayMetrics
        val request=JSONObject().put("run",id).put("display",TaskDisplays.displayId(id)).put("width",metrics.widthPixels).put("height",metrics.heightPixels)
        if(error!=null)request.put("error",error)
        val tick=object:Runnable {
            override fun run() {
                if(active[id]!==this)return
                if(service!==ScreenSampleService.active)request.put("error","无障碍服务已关闭")
                request.put("display",TaskDisplays.displayId(id))
                worker.execute {
                    val event=runCatching {
                        val now=Calendar.getInstance()
                        request.put("time",timeLocal.get()!!.format(now.time)).put("时间戳",now.timeInMillis).put("年",now[Calendar.YEAR])
                            .put("月",now[Calendar.MONTH]+1).put("日",now[Calendar.DAY_OF_MONTH])
                            .put("星期",now[Calendar.DAY_OF_WEEK]).put("时",now[Calendar.HOUR_OF_DAY])
                            .put("分",now[Calendar.MINUTE]).put("秒",now[Calendar.SECOND]).put("毫秒",now[Calendar.MILLISECOND])
                        val power=context.getSystemService(PowerManager::class.java)
                        val locked=context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
                        request.put("锁屏状态",if(!power.isInteractive)"息屏" else if(locked)"锁屏" else "已解锁")
                            .put("是否竖屏",(metrics.heightPixels>metrics.widthPixels).toString())
                            .put("分辨率","${metrics.widthPixels}(0,0,${metrics.widthPixels},${metrics.heightPixels})")
                        val battery=context.getSystemService(BatteryManager::class.java)
                        request.put("电量",battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).toString())
                        val state=battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS)
                        request.put("状态",listOf("未知","未知","充电中","放电中","未充电","充满了").getOrNull(state)?:"未知")
                        JSONObject(Bridge.task(2,request.toString()))
                    }.getOrElse {
                        Bridge.task(2,JSONObject().put("run",id).put("error","任务执行异常").toString())
                        JSONObject()
                    }
                    main.post {
                        if(active[id]!==this)return@post
                        if(event.length()==0){finish(id);return@post}
                        runCatching {
                            if(event.has("switch")){TaskTriggers.refresh();RustView.refreshAll()}
                            event.optJSONArray("stops")?.let{stops->repeat(stops.length()){finish(stops.getLong(it))}}
                            event.optJSONObject("variable")?.let{TaskTriggers.event("VARIABLE_CHANGE_START",it)}
                            if(event.has("toast")||event.has("log")){
                                Toast.makeText(context,event.optString("toast",event.optString("log")),
                                    if(event.optBoolean("long"))Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
                            }
                            if(event.has("clipboard"))context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("",event.getString("clipboard")))
                        }.onFailure { request.put("error","系统动作失败") }
                        main.postDelayed(this,event.optLong("delay"))
                    }
                }
            }
        }
        active[id]=tick
        main.post(tick)
    }
}