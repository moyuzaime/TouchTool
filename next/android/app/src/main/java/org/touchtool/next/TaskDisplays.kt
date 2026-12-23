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
    private fun defaultId(c:Context)=defaults(c)?.getString("DISPLAY_DEFAULT_ID","").orEmpty()
    private fun auto(c:Context)=defaults(c)?.getInt("TASK_DISPLAY_MODE",0)==1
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
        fun launch(initial:Boolean){
            if(app.isEmpty())return
            check(TaskStore.isolated==null)
            if(Build.VERSION.SDK_INT<30)throw IllegalStateException("需要 Android 11 或以上版本")
            check(id>0&&virtual.display.isValid)
            val intent=context.packageManager.getLaunchIntentForPackage(app)?:error("无法启动")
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
            check(active.owner==null){"${cfg.optString("name")} 正由其他任务或窗口控制"}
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
    fun displayId(id:Long)=jobs[id]?.id?:Display.DEFAULT_DISPLAY
    private fun message(e:Exception)=when(e){
        is SecurityException->"系统拒绝虚拟屏操作，请检查权限"
        is IllegalStateException,is IllegalArgumentException->e.message?:"虚拟屏操作失败"
        else->"虚拟屏操作失败"
    }

    fun request(context:Context){
        val input=runCatching{JSONObject(Bridge.task(6))}.getOrNull()?:return
        val reply=handle(context,input)
        Bridge.task(7,reply.toString())
        RustView.refreshAll()
    }
    internal fun handle(c:Context,input:JSONObject):JSONObject{
        val main=metrics(c)
        val reply=JSONObject().put("width",main.widthPixels).put("height",main.heightPixels)
            .put("global","主屏").put("global_preview",globalPreview(c)).put("global_profile","跟随主屏")
        val configs=try{configs()}catch(_:Exception){return reply.put("error","虚拟屏配置读取失败")}
        val global=defaultId(c)
        val profile=defaults(c)?.getString("TASK_DISPLAY_PROFILE","").orEmpty()
        if(profile.isNotEmpty())runCatching{
            val dim=size(c,JSONObject().put("profile",profile))
            reply.put("global_profile","${dim.width}×${dim.height}@${dim.dpi}")
        }
        reply.put("global",when{
            global.isNotEmpty()->configs.find{it.optString("id")==global}?.optString("name")?:"指定屏幕已缺失"
            auto(c)->"自动分配虚拟屏"
            else->"主屏"
        })
        val id=input.optString("id")
        val index=configs.indexOfFirst{it.getString("id")==id}
        try{
            when(input.optString("op")){
                "refresh"->Unit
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
                    check(s!=null&&s.owner==null){"屏幕状态已变化，请刷新后重试"}
                    s.close()
                }
                "preview"->show(c,screens[id]?:error("屏幕已关闭"),false)
                else->error("未知虚拟屏操作")
            }
        }catch(e:Exception){reply.put("error",message(e))}
        return reply.put("screens",JSONArray(configs.map{
            val s=screens[it.getString("id")]
            val state=when{
                s?.owner!=null->"任务运行中"
                s!=null->"已启动"
                it.optBoolean("autoStart",true)->"按需启动"
                else->"已关闭"
            }
            JSONObject(it.toString()).put("state",state).put("running",s!=null)
        }))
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
