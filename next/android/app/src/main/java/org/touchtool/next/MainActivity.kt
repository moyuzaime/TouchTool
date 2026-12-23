package org.touchtool.next

import android.app.*
import android.content.*
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.Toast

/** 与 test 的 MainApplication 使用同一内存压力阈值，覆盖没有 Activity 的取样时段。 */
class TouchApplication : Application() {
    override fun onCreate(){
        super.onCreate()
        TaskStore.init(this)
        Thread {
            val summary=TaskLlmConfig.summary(this)
            Handler(mainLooper).post { Bridge.task(22,summary) }
        }.start()
    }
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level:Int) {
        super.onTrimMemory(level)
        if(level>=ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)RecognitionBridge.trim()
    }
}

internal const val MODEL_MANAGER_LINK = "tt://open_tool?model_manager"

// 显式 Intent 也须匹配完整链接，额外参数、片段及其他工具不进入模型管理。
internal fun Intent?.opensModelManager(): Boolean =
    this != null && action == Intent.ACTION_VIEW && type == null && dataString == MODEL_MANAGER_LINK

/** 只处理 Android 平台请求；页面路由和命中由 Rust 决定。 */
class MainActivity : Activity() {
    private lateinit var page: RustView
    override fun onStop(){
        super.onStop()
        TaskStore.checkpoint()
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // 目录扫描与推理串行，启动时不阻塞首帧。
        val app=applicationContext
        OcrBridge.worker.execute {
            OcrBridge.init(app)
            val list=ModelStore(app).list()
            runOnUiThread {
                if(!isDestroyed && !isFinishing) {
                    Bridge.modelResult(list)
                    RustView.refreshAll()
                }
            }
        }
        page = RustView(this,0)
        page.setOnApplyWindowInsetsListener { view, insets ->
            val p = if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                intArrayOf(i.left,i.top,i.right,i.bottom)
            } else intArrayOf(0,0,0,0)
            val lp = view.layoutParams as ViewGroup.MarginLayoutParams
            if (lp.leftMargin != p[0] || lp.topMargin != p[1] || lp.rightMargin != p[2] || lp.bottomMargin != p[3]) {
                lp.setMargins(p[0],p[1],p[2],p[3])
                view.layoutParams = lp
            }
            insets
        }
        setContentView(page)
        handleEntry(intent)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { goBack() }
        }
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        handleEntry(intent)
    }
    private fun handleEntry(intent:Intent?) {
        if (intent.opensModelManager()) {
            page.openModelManager()
            return
        }
        // 只向已验证过随机令牌的、本应用创建的快捷方式开放任务执行。
        ShortcutBridge.launch(intent)?.let { if(!TaskTriggers.shortcut(it))page.openShortcut(it) }
    }
    // 模型页只将文件选择、剪贴板和私有目录访问交给系统。
    fun copyModelText(text:String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("",text))
        if(Build.VERSION.SDK_INT<33)Toast.makeText(this,"已复制",Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    fun requestModels(payload:String,uri:Uri?=null) {
        val req=org.json.JSONObject(payload)
        val op=req.getString("op")
        if(op=="copy")return copyModelText(req.getString("text"))
        if(op=="import" && uri==null) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type="application/zip"
            },5091)
            return
        }
        if(uri!=null)Toast.makeText(this,"正在导入模型…",Toast.LENGTH_SHORT).show()
        val app=applicationContext
        OcrBridge.worker.execute {
            val store=ModelStore(app)
            val result=runCatching {
                when(op) {
                    "import"->requireNotNull(app.contentResolver.openInputStream(requireNotNull(uri))).use(store::install)
                    "save"->store.save(req)
                    "delete"->store.delete(req.getString("id"))
                }
                if(op!="list")OcrBridge.init(app)
                store.list()
            }
            runOnUiThread {
                if(isDestroyed || isFinishing)return@runOnUiThread
                val msg=when {
                    result.isFailure && op=="import"->"模型导入失败"
                    result.isFailure->"操作失败"
                    op=="import"->"模型导入成功"
                    op=="save"->"OCR 参数已保存"
                    else->null
                }
                if(msg!=null)Toast.makeText(this,msg,Toast.LENGTH_SHORT).show()
                result.onSuccess { page.applyResult(Bridge.modelResult(it)) }
            }
        }
    }

    private var pendingField:org.json.JSONObject?=null
    // 铃声、文档由系统选择。仅在 RESULT_OK 后读用户选中的 URI。
    @Suppress("DEPRECATION")
    internal fun pickField(request:String){
        val req=org.json.JSONObject(request)
        val code=req.getInt("command")
        val value=req.optString("initial")
        pendingField=req
        try{
            val picker=when(code){
                32->Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER).apply{
                    putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TYPE,android.media.RingtoneManager.TYPE_ALL)
                    if(value.isNotEmpty())putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,Uri.parse(value))
                }
                33->Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                else->{
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("链接",value))
                    finishField(req)
                    return
                }
            }
            startActivityForResult(picker,700+code)
        }catch(_:ActivityNotFoundException){finishField(req)}
    }
    private fun finishField(req:org.json.JSONObject){
        pendingField=null
        page.applyResult(Bridge.fieldResult(req.toString()))
    }
    @Deprecated("系统选择结果")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        if(BlueprintCapture.result(this,requestCode,resultCode,data))return
        if(requestCode==5091){
            if(resultCode==RESULT_OK)data?.data?.let {requestModels("""{"op":"import"}""",it)}
            return
        }
        if(ScreenPickerBridge.result(requestCode,resultCode,data))return
        if(ShortcutBridge.result(this,requestCode,resultCode,data))return
        val req=pendingField
        if(req==null || requestCode!=req.getInt("command")+700){
            super.onActivityResult(requestCode,resultCode,data);return
        }
        if(resultCode!=RESULT_OK){finishField(req);return}
        val resolver=contentResolver
        Thread{
            runCatching{
                if(requestCode==732){
                    val uri=data?.getParcelableExtra<Uri>(android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
                    val title=uri?.let{android.media.RingtoneManager.getRingtone(this,it)?.getTitle(this)}
                    req.put("value",uri?.toString().orEmpty()).put("label",title.orEmpty())
                }else{
                    data?.data?.let {uri->
                        resolver.openInputStream(uri)?.bufferedReader()?.use{req.put("value",it.readText())}
                    }
                }
            }
            runOnUiThread{finishField(req)}
        }.start()
    }
    private fun goBack() {
        if (Bridge.action(0,-9) == 0) finish() else page.applyResult(16)
    }
    // 33 及以上已在 onCreate 注册系统手势回调，此处只供旧版本。
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Deprecated("旧系统返回键")
    override fun onBackPressed() = goBack()
    override fun onResume() { super.onResume(); TaskConnections.resume(this); page.refresh() }
    override fun onPause() { TaskConnections.pause(this); super.onPause() }
    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        page.requestApplyInsets()
        page.refresh()
    }
}

// 只有用户操作可以启动计时服务或请求系统授权。
internal fun platform(context: Context, command: Int) {
    val intent = Intent(context,CounterService::class.java)
    when(command) {
        10,12 -> {
            if (command == 12 && !Settings.canDrawOverlays(context)) {
                context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
            intent.putExtra("overlay",command==12)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }
        11 -> context.stopService(intent)
        13 -> context.startService(intent.setAction("close"))
    }
}

/** 计时实例不依赖 Activity，可由通知停止。 */
class CounterService : Service() {
    private val overlays = mutableListOf<RustView>()
    private val wm get() = getSystemService(WindowManager::class.java)
    override fun onBind(i:Intent?) = null
    override fun onCreate(){
        super.onCreate()
        val channel = "rust_p0_timer"
        val manager = getSystemService(NotificationManager::class.java)
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(channel,"原型计时",NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this,channel)
        } else Notification.Builder(this)
        val stop = PendingIntent.getService(this,1,Intent(this,CounterService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        val show = PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)
        startForeground(101,builder.setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("点击助手 · P0 计时中")
            .setContentIntent(show).addAction(android.R.drawable.ic_media_pause,"停止",stop).build())
        Bridge.action(0,-1)
        RustView.refreshAll()
    }
    override fun onStartCommand(intent:Intent?,flags:Int,id:Int):Int{
        when(intent?.action){
            "stop" -> stopSelf()
            "close" -> closeWindows()
            else -> if (intent?.getBooleanExtra("overlay",false)==true && overlays.isEmpty() && Settings.canDrawOverlays(this)) {
                try {
                    for (role in 1..2) {
                        val view = RustView(this,role)
                        val d = resources.displayMetrics.density
                        val type = if(Build.VERSION.SDK_INT>=26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
                        val lp = WindowManager.LayoutParams((148*d).toInt(), (52*d).toInt(), type,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT)
                        lp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
                        lp.x = (8*d).toInt()
                        lp.y = ((role*64-96)*d).toInt()
                        wm.addView(view,lp)
                        overlays.add(view)
                    }
                    Bridge.action(0,-3)
                    RustView.refreshAll()
                } catch (_:WindowManager.BadTokenException) { overlayFailure() }
                  catch (_:SecurityException) { overlayFailure() }
            }
        }
        return START_NOT_STICKY
    }
    private fun overlayFailure(){
        closeWindows()
        Toast.makeText(this,"无法打开悬浮窗，请检查系统权限",Toast.LENGTH_SHORT).show()
    }
    private fun closeWindows(){
        overlays.forEach { wm.removeViewImmediate(it) }
        overlays.clear()
        Bridge.action(0,-4)
        RustView.refreshAll()
    }
    override fun onDestroy(){
        Bridge.action(0,-2)
        closeWindows()
        super.onDestroy()
    }
}
