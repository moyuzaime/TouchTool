package org.touchtool.next

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.media.ImageReader
import android.os.*
import android.provider.Settings
import android.util.AtomicFile
import android.util.DisplayMetrics
import android.view.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** 配置编号长期有效，系统 displayId 只在会话存活时有效。所有租约在主线程串行变更。 */
@Suppress("DEPRECATION")
internal object TaskDisplays {
    private val handler=Handler(Looper.getMainLooper())
    private val screens=linkedMapOf<String,Session>()
    private val jobs=mutableMapOf<Long,Session>()
    private var preview:Preview?=null
    // 默认值与 SettingKeys 一致。仪表进程不读取用户全局屏幕设置。
    private fun defaults(c:Context)=if(TaskStore.isolated==null)c.getSharedPreferences("settings",Context.MODE_PRIVATE) else null
    private fun globalPreview(c:Context)=defaults(c)?.getBoolean("TASK_DISPLAY_PREVIEW",false)==true
    private fun defaultId(c:Context)=if(TaskStore.isolated!=null)testDefault else defaults(c)?.getString("DISPLAY_DEFAULT_ID","").orEmpty()
    private fun auto(c:Context)=if(TaskStore.isolated!=null)testMode==2 else defaults(c)?.getInt("TASK_DISPLAY_MODE",0)==1
    private val file get()=AtomicFile(File(TaskStore.directory,"screens.json"))
    private fun configs():MutableList<JSONObject>{
        val input=try{file.openRead()}catch(_:java.io.FileNotFoundException){return mutableListOf()}
        val rows=input.bufferedReader().use { JSONArray(it.readText()) }
        return MutableList(rows.length()){rows.getJSONObject(it)}
    }
    private fun persist(list:List<JSONObject>){
        val target=file
        val stream=target.startWrite()
        try{
            stream.write(JSONArray(list).toString().toByteArray())
            target.finishWrite(stream)
        }catch(e:Exception){target.failWrite(stream);throw e}
    }
    private fun metrics(c:Context)=DisplayMetrics().also {
        c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
    }
    data class Size(val width:Int,val height:Int,val dpi:Int)
    internal fun size(c:Context,cfg:JSONObject):Size {
        val p=cfg.optString("profile").ifEmpty{defaults(c)?.getString("TASK_DISPLAY_PROFILE","").orEmpty()}.takeIf { it.isNotEmpty() }?.let{JSONObject(it)}
        val main=metrics(c)
        val follow=p==null||p.optInt("mode")==0
        val w=if(follow)main.widthPixels else p!!.getInt("width")
        val h=if(follow)main.heightPixels else p!!.getInt("height")
        val d=if(follow)main.densityDpi else p!!.getInt("dpi")
        require(follow || (w in 240..7680 && h in 240..7680 && d in 72..640)){"屏幕尺寸或 DPI 超出范围"}
        return when(cfg.optInt("orientation")){
            1->Size(maxOf(w,h),minOf(w,h),d)
            2->Size(minOf(w,h),maxOf(w,h),d)
            else->Size(w,h,d)
        }
    }
    private class Session(val context:Context,val key:String,var cfg:JSONObject,val size:Size,
                          val reader:ImageReader,val virtual:VirtualDisplay,val named:Boolean){
        var owner:Long?=null
        var expire:Runnable?=null
        var wake:PowerManager.WakeLock?=null
        var foreground=false
        val id get()=virtual.display.displayId
        fun cancelTimer(){expire?.let{handler.removeCallbacks(it)};expire=null}
        fun hasWindows():Boolean{
            if(Build.VERSION.SDK_INT>=30){
                val windows=ScreenSampleService.active?.windowsOnAllDisplays?.get(id)
                if(windows!=null)return windows.any{it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION}
            }
            return cfg.optString("app").isNotEmpty()
        }
        fun schedule(){
            cancelTimer()
            if(owner!=null)return
            val life=cfg.optInt("lifetime")
            if(life==0){if(!named)close();return}
            val minutes=if(life==1)5 else cfg.optInt("minutes",5).coerceIn(1,120)
            val timer=object:Runnable{
                override fun run(){
                    if(expire!==this || owner!=null || screens[key]!==this@Session)return
                    if(life==1 && hasWindows())handler.postDelayed(this,60_000) else close()
                }
            }
            expire=timer
            handler.postDelayed(timer,minutes*60_000L)
        }
        val app=cfg.optString("app")
        private var heartbeat:Runnable?=null
        // 原版“活性触摸”是定时重新唤起当前屏内应用，并不模拟点击。
        fun launch(initial:Boolean,pkg:String=app){
            if(pkg.isEmpty())return
            check(TaskStore.isolated==null)
            if(Build.VERSION.SDK_INT<30)throw IllegalStateException("需要 Android 11 或以上版本")
            check(id>0&&virtual.display.isValid)
            val intent=context.packageManager.getLaunchIntentForPackage(pkg)?:error("无法启动")
            val options=ActivityOptions.makeBasic().setLaunchDisplayId(id)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if(initial)intent.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            check(context.getSystemService(ActivityManager::class.java).isActivityStartAllowedOnDisplay(context,id,intent))
            context.startActivity(intent,options.toBundle())
        }
        fun keep(){
            val setting=defaults(context)
            val keep=cfg.optInt("activityKeep",-1).takeIf{it>=0}?:setting?.getInt("TASK_DISPLAY_ACTIVITY_KEEP",0)?:0
            when(keep){
                1->{
                    if(Build.VERSION.SDK_INT<30)throw IllegalStateException("需要 Android 11 或以上版本")
                    context.startForegroundService(Intent(context,DisplayKeepService::class.java))
                    foreground=true
                }
                2,3->{
                    if(keep==3){
                        wake=context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"TouchTool:VirtualDisplay")
                        wake?.setReferenceCounted(false)
                        wake?.acquire(120*60_000L)
                    }
                    val period=(setting?.getInt("TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL",5)?:5).coerceIn(1,60)*60_000L
                    val action=object:Runnable{
                        override fun run(){
                            if(heartbeat!==this||owner==null||screens[key]!==this@Session)return
                            runCatching{wake?.acquire(120*60_000L);launch(false)}
                            handler.postDelayed(this,period)
                        }
                    }
                    heartbeat=action
                    handler.postDelayed(action,period)
                }
            }
        }
        fun unkeep(){
            heartbeat?.let{handler.removeCallbacks(it)};heartbeat=null
            wake?.let{if(it.isHeld)it.release()};wake=null
            if(foreground){
                foreground=false
                if(screens.values.none{it.foreground})context.stopService(Intent(context,DisplayKeepService::class.java))
            }
        }
        fun close(){
            cancelTimer()
            unkeep()
            owner?.let{jobs.remove(it)}
            if(preview?.session===this)preview?.dismiss()
            if(screens[key]===this)screens.remove(key)
            runCatching{virtual.release()}
            reader.close()
        }
    }
    // 普通应用不声明 TRUSTED，独占档只请求可用的独立焦点；普通兼容回退仍禁止镜像主屏。
    // DisplayFlags.of 中的 SUPPORTS_TOUCH、DESTROY_CONTENT_ON_REMOVAL 等位未列入 SDK 的 @IntDef。
    @android.annotation.SuppressLint("WrongConstant")
    private fun create(c:Context,key:String,cfg:JSONObject,named:Boolean):Session{
        if(Build.VERSION.SDK_INT<30)throw IllegalStateException("需要 Android 11 或以上版本")
        check(screens.size<3){"虚拟屏已达并发上限（3 块）"}
        val dim=size(c,cfg)
        val (w,h,d)=dim
        val manager=c.getSystemService(DisplayManager::class.java)
        val name=cfg.optString("name","点击助手")
        val destroy=!named&&cfg.optInt("lifetime")==0
        val base=DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or (if(destroy)256 else 0)
        var flags=base or 64
        if(Build.VERSION.SDK_INT>=33){
            flags=flags or 8192
            if((cfg.optInt("flags",-1).takeIf{it>=0}?:defaults(c)?.getInt("TASK_DISPLAY_FLAGS_PRESET",1))==2)flags=flags or 16384 or 65536
        }
        val reader=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,2)
        reader.setOnImageAvailableListener({r->runCatching{r.acquireLatestImage()?.close()}},handler)
        val display=try{
            val systemRate=Build.VERSION.SDK_INT>=37&&listOf(Build.MANUFACTURER,Build.BRAND).any{it.lowercase() in setOf("xiaomi","redmi","poco")}
            val preferred=if(Build.VERSION.SDK_INT>=34&&!systemRate)runCatching{
                manager.createVirtualDisplay(VirtualDisplayConfig.Builder(name,w,h,d).setSurface(reader.surface)
                    .setFlags(flags).setRequestedRefreshRate(30f).build())
            }.getOrNull() else null
            preferred ?: runCatching{manager.createVirtualDisplay(name,w,h,d,reader.surface,flags)}.getOrNull()
                ?: manager.createVirtualDisplay(name,w,h,d,reader.surface,base) ?: error("创建虚拟屏失败")
        }catch(e:Throwable){reader.close();throw e}
        val s=Session(c.applicationContext,key,cfg,dim,reader,display,named)
        screens[key]=s
        try{s.launch(true)}catch(_:Exception){s.close();error("默认应用启动失败，请检查应用或修改屏幕配置")}
        return s
    }
    private fun obtain(c:Context,cfg:JSONObject,named:Boolean,manual:Boolean):Session{
        val key=cfg.getString("id")
        val active=screens[key]
        if(active!=null){
            check(active.owner==null&&key !in pending){"${cfg.optString("name")} 正由其他任务或窗口控制"}
            active.cancelTimer()
            return active
        }
        check(manual||cfg.optBoolean("autoStart",true)){"${cfg.optString("name")} 未启动"}
        val app=cfg.optString("app")
        check(app.isEmpty()||screens.values.none{it.owner!=null&&it.cfg.optString("app")==app}){"默认应用正在其他屏幕使用"}
        return create(c,key,cfg,named)
    }
    fun begin(context:Context,job:JSONObject):String? {
        val requested=job.optInt("mode")
        val target=if(requested==0)defaultId(context) else job.optString("display")
        val mode=if(requested!=0)requested else when{target.isNotEmpty()->3;auto(context)->2;else->1}
        if(mode==1)return null
        return try{
            val run=job.getLong("run")
            check(run !in jobs){"任务已在运行"}
            val named=mode==3
            val cfg=if(named)configs().firstOrNull{it.optString("id")==target}?:error("指定虚拟屏不存在，请重新选择")
            else {
                val setting=defaults(context)
                val profile=job.optString("profile").ifEmpty{setting?.getString("TASK_DISPLAY_PROFILE","").orEmpty()}
                val life=job.optInt("life",-1)
                val duration=if(life<0)setting?.getInt("TASK_DISPLAY_KEEP_ALIVE_MINUTES",5)?:5 else job.optInt("minutes",5)
                val prefix="task:$profile#"
                val available=screens.values.filter{!it.named&&it.owner==null}
                val key=available.lastOrNull{it.key.startsWith(prefix)}?.key?:available.firstOrNull()?.key
                    ?:(0..3).firstNotNullOf{n->"$prefix$n".takeIf{it !in screens}}
                JSONObject().put("id",key).put("profile",profile).put("lifetime",life.takeIf{it in 0..2}?:setting?.getInt("TASK_DISPLAY_KEEP_ALIVE_MODE",0)?:0)
                    .put("minutes",duration)
            }
            val s=obtain(context,cfg,named,false)
            s.cfg=cfg
            try{s.keep()}catch(e:Exception){s.schedule();throw e}
            s.owner=run;jobs[run]=s
            if(globalPreview(context)&&job.optBoolean("preview",true)&&preview==null)runCatching{show(context,s,true)}
            null
        }catch(e:Exception){message(e)}
    }
    fun finish(id:Long){
        val s=jobs.remove(id)?:return
        if(preview?.session===s&&preview?.automatic==true)preview?.dismiss()
        s.unkeep();s.owner=null;s.schedule()
    }
    /** 工作线程等待平台回调，租约变更始终串行到主线程。 */
    private fun <T> awaitDisplay(start:((T)->Unit)->Unit):T{
        val reply=java.util.concurrent.CompletableFuture<T>()
        handler.post{
            if(!reply.isDone)try{start{reply.complete(it)}}catch(e:Exception){reply.completeExceptionally(e)}
        }
        return try{reply.get(15,java.util.concurrent.TimeUnit.SECONDS)}finally{reply.cancel(false)}
    }

    /** 按应用、任务号、源屏共同确认移动，失败时释放本次临时租约。 */
    fun action(context:Context,kind:String,args:JSONArray,displayId:Int,id:Long):JSONObject{
        fun result(success:Boolean,text:String)=JSONObject().put("branch",if(success)0 else 1).put("结果说明",text)
        check(Looper.myLooper()!=Looper.getMainLooper())
        if(TaskStore.isolated!=null)return result(false,"测试环境禁止跨应用操作")
        if(!TaskRunner.valid(id))return result(false,"任务已停止")
        val index=when(kind){"WAIT_FREEFORM"->2;"CAST_APP"->0;else->1}
        val pkg=TaskConnections.firstPkg(args.optString(index))
        val main=kind=="MOVE_APP_DISPLAY"&&args.optString(0) in setOf("主屏","0","")
        if(kind=="HOME_TAKEOVER")return result(false,"无法确认直接返回桌面的应用及原任务位置")
        if(main&&(args.optString(2)=="1"||args.optString(2).startsWith("停放")))return result(false,"无法保证恢复原应用")
        if((kind!="MOVE_APP_DISPLAY"&&pkg.isEmpty())||pkg==context.packageName)return result(false,"请指定应用")
        var acquired=false
        var success=false
        try{
            val service=awaitDisplay<ITaskDisplays?>{TaskDisplayAccess.service(context,it)}
                ?:return result(false,"请先连接 Shizuku")
            fun list(vararg ids:Int)=awaitDisplay<List<TaskDisplayWindows.Window>?>{TaskDisplayAccess.windows(service,ids,it)}
                ?:error("无法读取屏幕窗口")
            if(kind=="WAIT_FREEFORM"){
                val deadline=SystemClock.elapsedRealtime()+args.optInt(0,3000).coerceAtLeast(0)
                do{
                    if(!TaskRunner.valid(id))return result(false,"任务已停止")
                    val w=list(0).firstOrNull{it.top}
                    if(w?.pkg==pkg&&w.freeform)return result(true,"已进入小窗")
                    val left=deadline-SystemClock.elapsedRealtime()
                    if(left<=0)break
                    val wake=SystemClock.elapsedRealtime()+minOf(left,args.optLong(1,100).coerceAtLeast(10))
                    while(TaskRunner.valid(id)&&SystemClock.elapsedRealtime()<wake)
                        Thread.sleep((wake-SystemClock.elapsedRealtime()).coerceIn(1,100))
                }while(true)
                return result(false,"等待小窗超时")
            }
            if(kind!="CAST_APP"&&kind!="MOVE_APP_DISPLAY")return result(false,"未知屏幕动作")
            if(main&&displayId==0)return result(false,"任务已在主屏")
            val source=if(main)displayId else 0
            val from=list(source).firstOrNull{if(pkg.isBlank())it.top else it.pkg==pkg}
            if(kind!="CAST_APP"&&from==null)return result(false,"未找到目标应用窗口")
            val target=awaitDisplay<Int>{done->
                check(TaskRunner.valid(id)&&displayId(id)==displayId){"任务屏幕已变化"}
                if(!main&&displayId==0){
                    val job=JSONObject().put("run",id).put("mode",2).put("life",1)
                    begin(context,job)?.let{error(it)}
                    acquired=true
                }
                done(if(main)0 else displayId(id))
            }
            if(kind=="CAST_APP"){
                awaitDisplay<Unit>{done->
                    val session=jobs[id]?:error("未找到任务屏幕")
                    check(TaskRunner.valid(id)&&session.id==target)
                    session.launch(true,pkg)
                    done(Unit)
                }
                val deadline=SystemClock.elapsedRealtime()+2000
                do{
                    if(list(target).any{it.pkg==pkg&&it.task>0}){success=true;break}
                    Thread.sleep(100)
                }while(SystemClock.elapsedRealtime()<deadline)
            }else{
                success=awaitDisplay<Boolean>{
                    check(TaskRunner.valid(id)&&displayId(id)==if(main)displayId else target)
                    TaskDisplayAccess.move(service,requireNotNull(from),target,it)
                }
                if(success&&main)awaitDisplay<Unit>{finish(id);it(Unit)}
            }
            return result(success,if(success)"已确认目标应用窗口" else "未确认移动成功")
        }catch(e:InterruptedException){
            Thread.currentThread().interrupt()
            return result(false,"任务已停止")
        }catch(e:Exception){
            return result(false,e.cause?.message?:e.message?:"屏幕操作失败")
        }finally{
            if(acquired&&!success)handler.post{finish(id)}
        }
    }
    fun displayId(id:Long)=jobs[id]?.id?:Display.DEFAULT_DISPLAY
    private fun message(e:Exception)=when(e){
        is SecurityException->"系统拒绝虚拟屏操作，请检查权限"
        is IllegalStateException,is IllegalArgumentException->e.message?:"虚拟屏操作失败"
        else->"虚拟屏操作失败"
    }

    private var sequence=0L
    private var testDefault=""
    private var testMode=1
    private val pending=mutableSetOf<String>()
    private fun windows():Map<Int,String> = buildMap {
        put(Display.DEFAULT_DISPLAY,"")
        for((id,s) in screens)if(s.virtual.display.isValid)put(s.id,id)
    }
    private fun label(c:Context,pkg:String):String=runCatching{
        c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg,0)).toString()
    }.getOrDefault(pkg)
    // 普通模式只显示系统无障碍通道公开的可见应用，不把窗口编号当作系统任务编号。
    private fun visible(c:Context,ids:Set<Int>):List<TaskDisplayWindows.Window>{
        if(Build.VERSION.SDK_INT<30||TaskStore.isolated!=null)return emptyList()
        val list=ScreenSampleService.active?.windowsOnAllDisplays?:return emptyList()
        val rows=mutableListOf<TaskDisplayWindows.Window>()
        for(id in ids){
            for(win in list[id].orEmpty()){
                if(win.type!=android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION)continue
                val node=runCatching{win.root}.getOrNull()?:continue
                val pkg=try{node.packageName?.toString()}finally{node.recycle()}
                if(!pkg.isNullOrBlank()&&pkg!=c.packageName)rows.add(TaskDisplayWindows.Window(id,-1,pkg,true))
            }
        }
        return rows.distinctBy{it.display to it.pkg}
    }
    private fun row(c:Context,w:TaskDisplayWindows.Window,key:String)=JSONObject()
        .put("id",key).put("task",w.task).put("pkg",w.pkg).put("name",label(c,w.pkg)).put("top",w.top)
    private fun describe(c:Context,reply:JSONObject,items:List<TaskDisplayWindows.Window>,connected:Boolean):JSONObject{
        val ids=windows()
        val apps=JSONArray()
        for(item in items){
            val key=ids[item.display]?:continue
            apps.put(row(c,item,key))
        }
        return reply.put("apps",apps).put("connected",connected)
    }
    private fun metadata(o:JSONObject):JSONObject{
        val key=o.getString("id")
        val s=screens[key]
        val owner=s?.owner?.let{"任务 #$it"}?:if(key in pending)"应用管理" else ""
        val state=when{
            owner.isNotEmpty()->"任务中"
            s!=null->"已启动"
            o.optBoolean("autoStart",true)->"按需启动"
            else->"已关闭"
        }
        return JSONObject(o.toString()).put("state",state).put("running",s!=null)
            .put("owner",owner).put("controlled",owner.isNotEmpty()).put("display",s?.id?:-1)
    }
    private fun release(keys:Set<String>){
        pending.removeAll(keys)
        for(key in keys)screens[key]?.schedule()
    }
    // 只在确认的屏幕和应用上操作；搬运时持有源屏和目的屏，直到核实结果。
    fun request(context:Context){
        val raw=Bridge.task(6)
        val input=runCatching{JSONObject(raw)}.getOrNull()?:return
        val op=input.optString("op")
        val id=input.optString("id")
        val pkg=input.optString("pkg")
        val from=input.optString("from")
        val serial=++sequence
        val changes=op=="move"||op=="launch"
        val query=JSONObject().put("op","refresh")
        val reply=handle(context,if(changes)query else input)
        val known=windows()
        fun current()=serial==sequence&&Bridge.task(6)==raw
        fun publish(result:JSONObject){
            if(!current())return
            Bridge.task(7,result.toString())
            RustView.refreshAll()
        }
        if(reply.has("error")){publish(reply);return}
        if(op=="appInfo"){publish(reply);return}
        TaskDisplayAccess.service(context){service->
            if(!current())return@service
            fun proceed(rows:List<TaskDisplayWindows.Window>?){
                if(!current())return
                val items=rows?:visible(context,known.keys)
                val connected=service!=null&&rows!=null
                describe(context,reply,items,connected)
                if(!changes){publish(reply);return}
                val keys=if(op=="move")setOf(from,id)else setOf(id)
                try{
                    check(TaskStore.isolated==null){"测试环境不可操作应用"}
                    check(pkg.isNotEmpty()&&pkg!=context.packageName){"请选择其他应用"}
                    check(keys.all{it in known.values&&it !in pending&&screens[it]?.owner==null}&&windows()==known){"屏幕已变化或正在使用，请刷新后重试"}
                    val target=screens[id]?.id?:Display.DEFAULT_DISPLAY
                    if(op=="launch"){
                        val s=screens[id]?:error("屏幕已关闭")
                        val existing=items.firstOrNull{it.pkg==pkg&&it.display!=s.id}
                        if(existing!=null){
                            val source=known.getValue(existing.display)
                            check(screens[source]?.owner==null&&source !in pending){"应用已在其他屏幕使用"}
                            check(connected){"应用已在其他屏幕使用，请先连接 Root 或 Shizuku"}
                            publish(reply.put("existing",row(context,existing,source)))
                            return
                        }
                        s.launch(items.none{it.pkg==pkg},pkg)
                        s.schedule()
                    }else{
                        check(connected&&service!=null){"请先连接 Root 或 Shizuku"}
                        check(from!=id){"应用已在目标屏幕"}
                        val task=input.optInt("task",-1)
                        val match=items.singleOrNull{it.pkg==pkg&&known[it.display]==from&&it.task==task&&task>0}
                            ?:error("原应用窗口已变化")
                        pending.addAll(keys)
                        keys.forEach{screens[it]?.cancelTimer()}
                        TaskDisplayAccess.move(service,match,target){ok->
                            release(keys)
                            if(!current())return@move
                            if(!ok)publish(reply.put("error","未确认移动成功，请刷新窗口列表"))
                            else TaskDisplayAccess.windows(service,windows().keys.toIntArray()){updated->
                                publish(describe(context,handle(context,query),updated.orEmpty(),updated!=null))
                            }
                        }
                        return
                    }
                    if(service==null){
                        publish(describe(context,reply,visible(context,known.keys),false))
                    }else{
                        val deadline=SystemClock.elapsedRealtime()+2000L
                        fun verify(){
                            if(!current())return
                            TaskDisplayAccess.windows(service,known.keys.toIntArray()){updated->
                                if(updated?.any{it.pkg==pkg&&it.display==target&&it.top}==true)
                                    publish(describe(context,reply,updated,true))
                                else if(SystemClock.elapsedRealtime()>=deadline)publish(reply.put("error","目标屏幕未确认应用窗口"))
                                else handler.postDelayed({verify()},150)
                            }
                        }
                        verify()
                    }
                }catch(e:Exception){publish(reply.put("error",message(e)))}
            }
            if(service==null)proceed(null)
            else TaskDisplayAccess.windows(service,known.keys.toIntArray(),::proceed)
        }
    }
    internal fun handle(c:Context,input:JSONObject):JSONObject{
        val main=metrics(c)
        val reply=JSONObject().put("width",main.widthPixels).put("height",main.heightPixels)
            .put("global","主屏").put("global_preview",globalPreview(c)).put("global_profile","跟随主屏")
        val configs=try{configs()}catch(_:Exception){return reply.put("error","虚拟屏配置读取失败")}
        var global=defaultId(c)
        val profile=defaults(c)?.getString("TASK_DISPLAY_PROFILE","").orEmpty()
        if(profile.isNotEmpty())runCatching{
            val dim=size(c,JSONObject().put("profile",profile))
            reply.put("global_profile","${dim.width}×${dim.height}@${dim.dpi}")
        }
        val id=input.optString("id")
        val index=configs.indexOfFirst{it.getString("id")==id}
        try{
            when(input.optString("op")){
                "refresh"->Unit
                "release"->{
                    val idle=screens.values.filter{!it.named&&it.owner==null&&it.key !in pending&&!it.hasWindows()}
                    idle.forEach{it.close()}
                    reply.put("released",idle.size)
                }
                "global"->{
                    val mode=input.getInt("mode")
                    require(mode in 1..3&& (mode!=3||index>=0)){"指定虚拟屏不存在，请重新选择"}
                    val selected=if(mode==3)id else ""
                    if(TaskStore.isolated!=null){testDefault=selected;testMode=mode}
                    else require(defaults(c)!!.edit().putString("DISPLAY_DEFAULT_ID",selected)
                        .putInt("TASK_DISPLAY_MODE",if(mode==2)1 else 0).commit()){"默认屏幕保存失败"}
                    global=defaultId(c)
                }
                "appInfo"->{
                    val app=input.getString("pkg")
                    check(TaskStore.isolated==null&&app.isNotEmpty()&&app!=c.packageName){"请选择其他应用"}
                    c.packageManager.getApplicationInfo(app,0)
                    c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.fromParts("package",app,null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                "save"->{
                    val name=input.optString("name").trim()
                    require(name.isNotEmpty()){"请输入屏幕名称"}
                    require(configs.none{it.optString("id")!=id&&it.optString("name")==name}){"名称已存在"}
                    check(id.isEmpty()||index>=0){"指定虚拟屏不存在，请重新选择"}
                    val key=id.ifEmpty {UUID.randomUUID().toString()}
                    val cfg=JSONObject().put("id",key).put("name",name).put("profile",input.optString("profile"))
                        .put("app",input.optString("app")).put("autoStart",input.optBoolean("autoStart",true))
                        .put("orientation",input.optInt("orientation").coerceIn(0,2))
                        .put("flags",input.optInt("flags",-1).coerceIn(-1,2))
                        .put("activityKeep",input.optInt("activityKeep",-1).coerceIn(-1,3))
                        .put("lifetime",input.optInt("lifetime").coerceIn(0,2))
                        .put("minutes",input.optInt("minutes",5).coerceIn(1,120))
                    size(c,cfg)
                    if(index>=0)configs[index]=cfg else configs.add(cfg)
                    persist(configs)
                    screens[key]?.let{it.cfg=cfg;it.schedule()}
                    if(input.optBoolean("start")&&screens[key]==null)obtain(c,cfg,true,true).schedule()
                    reply.put("savedId",key)
                }
                "delete"->{
                    check(index>=0){"指定虚拟屏不存在，请重新选择"}
                    check(id !in screens&&id!=global){"屏幕已启动或被设为默认屏幕"}
                    configs.removeAt(index)
                    persist(configs)
                }
                "start"->{
                    check(index>=0){"指定虚拟屏不存在，请重新选择"}
                    obtain(c,configs[index],true,true).schedule()
                }
                "stop"->{
                    val s=screens[id]
                    check(s!=null&&s.owner==null&&id !in pending){"屏幕状态已变化，请刷新后重试"}
                    s.close()
                }
                "preview"->show(c,screens[id]?:error("屏幕已关闭"),false)
                else->error("未知虚拟屏操作")
            }
        }catch(e:Exception){reply.put("error",message(e))}
        reply.put("global",when{
            global.isNotEmpty()->configs.find{it.optString("id")==global}?.optString("name")?:"指定屏幕已缺失"
            auto(c)->"自动分配虚拟屏"
            else->"主屏"
        })
        val temporary=screens.values.filter{!it.named}.map{
            val cfg=metadata(it.cfg)
            cfg.put("name","屏 "+it.id)
        }
        return reply.put("globalId",global).put("globalMode",when{global.isNotEmpty()->3;auto(c)->2;else->1})
            .put("screens",JSONArray(configs.map(::metadata))).put("temporary",JSONArray(temporary))
            .put("apps",JSONArray()).put("connected",false)
    }
    private fun show(c:Context,s:Session,automatic:Boolean){
        if(preview?.session===s)return
        check(Settings.canDrawOverlays(c)){"请先授予悬浮窗权限"}
        preview?.dismiss()
        val pane=Preview(c.applicationContext,s,automatic)
        pane.show()
        preview=pane
    }
    // 将同一个显示会话的输出切换到 TextureView，关闭预览时归还给离屏接收器。
    @android.annotation.TargetApi(30)
    private class Preview(val c:Context,val session:Session,val automatic:Boolean):TextureView.SurfaceTextureListener{
        val wm=c.getSystemService(WindowManager::class.java)
        val root=LinearLayout(c)
        val viewport=FrameLayout(c)
        val waiting=TextView(c)
        var surface:Surface?=null
        val metrics=TaskDisplays.metrics(c)
        fun dp(n:Int)=(n*metrics.density).toInt()
        val inset=dp(if(automatic)2 else 8)
        val header=dp(if(automatic)48 else 56)
        val lp=WindowManager.LayoutParams(0,0,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,PixelFormat.TRANSLUCENT).apply{
                gravity=Gravity.TOP or Gravity.START;x=dp(12);y=dp(72)
            }
        var width=metrics.widthPixels/2
        fun resize(newWidth:Int){
            val (w,h)=session.size
            val maxW=minOf(metrics.widthPixels,((metrics.heightPixels-header-inset)*w.toLong()/h).toInt()+2*inset).coerceAtLeast(dp(128))
            width=newWidth.coerceIn(dp(168).coerceAtMost(maxW),maxW)
            lp.width=width
            lp.height=header+if(viewport.visibility==View.VISIBLE)(width-2*inset)*h/w+inset else 0
            lp.x=lp.x.coerceIn(0,maxOf(0,metrics.widthPixels-lp.width))
            lp.y=lp.y.coerceIn(0,maxOf(0,metrics.heightPixels-lp.height))
            if(root.isAttachedToWindow)wm.updateViewLayout(root,lp)
        }
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        fun show(){
            val dark=c.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK==android.content.res.Configuration.UI_MODE_NIGHT_YES
            val ink=if(dark)0xffe6e0e9.toInt() else 0xff1d1b20.toInt()
            fun shape(color:Int,r:Int)=GradientDrawable().apply{setColor(color);cornerRadius=dp(r).toFloat()}
            root.orientation=LinearLayout.VERTICAL
            root.background=shape(if(dark)0xff211f26.toInt() else 0xfff3edf7.toInt(),if(automatic)14 else 26)
            root.setPadding(inset,0,inset,inset)
            root.elevation=dp(6).toFloat()
            val bar=LinearLayout(c).apply{gravity=Gravity.CENTER_VERTICAL}
            fun icon(id:Int,label:String,click:()->Unit)=ImageView(c).apply{
                setImageResource(id);setColorFilter(ink);contentDescription=label;setPadding(dp(7),dp(7),dp(7),dp(7))
                setOnClickListener{click()}
            }
            val title=TextView(c).apply{
                text=session.cfg.optString("name","虚拟屏")+" · "+session.id
                textSize=13f;setTextColor(ink);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
                gravity=Gravity.CENTER_VERTICAL
                setOnClickListener{
                    viewport.visibility=if(viewport.visibility==View.VISIBLE)View.GONE else View.VISIBLE
                    resize(width)
                }
                var x=0f;var y=0f;var left=0;var top=0
                setOnTouchListener{v,e->
                    when(e.actionMasked){
                        MotionEvent.ACTION_DOWN->{x=e.rawX;y=e.rawY;left=lp.x;top=lp.y}
                        MotionEvent.ACTION_MOVE->{lp.x=left+(e.rawX-x).toInt();lp.y=top+(e.rawY-y).toInt();resize(width)}
                        MotionEvent.ACTION_UP->if(kotlin.math.abs(e.rawX-x)+kotlin.math.abs(e.rawY-y)<dp(5))v.performClick()
                    }
                    true
                }
            }
            bar.addView(icon(R.drawable.icon_mobile,"虚拟屏"){title.performClick()},dp(32),dp(32))
            bar.addView(title,LinearLayout.LayoutParams(0,header,1f))
            bar.addView(icon(R.drawable.icon_zoom_in_map,"调整大小"){resize(if(width>=metrics.widthPixels*3/4)metrics.widthPixels/2 else metrics.widthPixels)},dp(34),dp(34))
            bar.addView(icon(R.drawable.icon_close,"关闭预览"){dismiss()},dp(34),dp(34))
            root.addView(bar,-1,header)
            viewport.background=shape(Color.BLACK,if(automatic)12 else 21)
            viewport.clipToOutline=true
            viewport.addView(TextureView(c).apply{surfaceTextureListener=this@Preview},-1,-1)
            waiting.text="等待画面";waiting.setTextColor(Color.WHITE);waiting.gravity=Gravity.CENTER
            viewport.addView(waiting,-1,-1)
            val scale=ScaleGestureDetector(c,object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
                override fun onScale(detector:ScaleGestureDetector):Boolean{resize((width*detector.scaleFactor).toInt());return true}
            })
            var start=0f;var base=0
            viewport.setOnTouchListener{v,e->
                scale.onTouchEvent(e)
                if(e.actionMasked==MotionEvent.ACTION_DOWN){
                    start=e.rawX;base=if(e.x>v.width-dp(32)&&e.y>v.height-dp(32))width else 0
                }else if(e.pointerCount>1)base=0
                else if(e.actionMasked==MotionEvent.ACTION_MOVE&&base!=0)resize(base+(e.rawX-start).toInt())
                true
            }
            root.addView(viewport,-1,-1)
            resize(width)
            wm.addView(root,lp)
        }
        fun dismiss(){
            if(preview===this)preview=null
            if(root.isAttachedToWindow)runCatching{wm.removeViewImmediate(root)}
            detach()
        }
        fun detach(){
            if(surface!=null){
                runCatching{session.virtual.surface=session.reader.surface}
                surface?.release()
                surface=null
            }
        }
        override fun onSurfaceTextureAvailable(texture:SurfaceTexture,w:Int,h:Int){
            texture.setDefaultBufferSize(session.size.width,session.size.height)
            surface=Surface(texture)
            runCatching{session.virtual.surface=surface}.onFailure{dismiss()}
        }
        override fun onSurfaceTextureSizeChanged(texture:SurfaceTexture,w:Int,h:Int)=Unit
        override fun onSurfaceTextureUpdated(texture:SurfaceTexture){waiting.visibility=View.GONE}
        override fun onSurfaceTextureDestroyed(texture:SurfaceTexture):Boolean{detach();return true}
    }
}

class DisplayKeepService:Service(){
    override fun onBind(intent:Intent?)=null
    override fun onCreate(){
        super.onCreate()
        if(Build.VERSION.SDK_INT<30){stopSelf();return}
        val id="task_display"
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(id,"虚拟屏保活",NotificationManager.IMPORTANCE_LOW))
        val n=Notification.Builder(this,id).setSmallIcon(R.drawable.icon_mobile).setContentTitle("点击助手 · 虚拟屏运行中").setOngoing(true).build()
        startForeground(203,n)
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int)=START_NOT_STICKY
}
