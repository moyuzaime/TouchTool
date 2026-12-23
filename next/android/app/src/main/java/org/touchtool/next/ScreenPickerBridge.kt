package org.touchtool.next

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.ActivityManager
import android.content.*
import android.content.res.Configuration
import android.graphics.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.util.Base64
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** 不订阅事件。仅在用户点取样时为当前浮窗提供单帧图像或控件边界。 */
class ScreenSampleService : AccessibilityService() {
    companion object {
        internal var active: ScreenSampleService? = null
            private set
    }
    override fun onServiceConnected() { active = this; TaskTriggers.start(this) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if(event?.eventType==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)TaskSensors.window(event)
    }
    override fun onInterrupt() = Unit
    override fun onDestroy() {
        if (active === this) {
            TaskTriggers.stop()
            ScreenPickerBridge.close()
            active = null
        }
        super.onDestroy()
    }

    // 只在用户请求取样时冻结当前窗口，密码和敏感子树不参与检索或存档。
    internal fun boundsTree(redacted: MutableList<Rect>? = null, boundsOnly: Boolean = false, targets: MutableList<Rect>? = null, displayId:Int = 0): JSONArray {
        val nodes = JSONArray()
        fun visit(info: AccessibilityNodeInfo, parent: Int, index: Int, depth: Int, inherited: String) {
            try {
                val b = Rect()
                info.getBoundsInScreen(b)
                val input = info.inputType and 0xfff
                if (info.isPassword || input in intArrayOf(0x81,0x91,0xe1,0x12) ||
                    (Build.VERSION.SDK_INT >= 34 && info.isAccessibilityDataSensitive) || depth > 96) {
                    redacted?.add(b)
                    return
                }
                // 区域与取图的轻点吸附只需要可用控件边界，不读取文本及标识。
                if (boundsOnly) {
                    if (info.isVisibleToUser && info.isEnabled && (info.isClickable || info.isLongClickable || info.isEditable)) {
                        nodes.put(JSONArray().put(b.left).put(b.top).put(b.right).put(b.bottom).put(-1))
                    }
                    for (i in 0 until info.childCount) {
                        if (nodes.length()>=4096) break
                        info.getChild(i)?.let { visit(it,-1,0,depth+1,"") }
                    }
                    return
                }
                val id = info.viewIdResourceName?.takeIf { it.isNotEmpty() }?.let { "[id=$it]" } ?: inherited
                val own = nodes.length()
                val item = JSONObject()
                    .put("clazz",info.className?.toString().orEmpty()).put("index",index)
                    .put("package",info.packageName?.toString())
                    .put("resourceName",info.viewIdResourceName)
                    .put("scrollable",info.isScrollable)
                    .put("hint",if (Build.VERSION.SDK_INT >= 26) info.hintText?.toString() else null)
                    .put("actionCount",info.actionList.size).put("windowId",info.windowId)
                    .put("inputType",info.inputType)
                    .put("id",info.viewIdResourceName)
                    .put("text",info.text?.take(4096)?.toString())
                    .put("desc",info.contentDescription?.take(4096)?.toString())
                    .put("usable",info.isEnabled && (info.isClickable || info.isLongClickable || info.isEditable))
                    .put("visible",info.isVisibleToUser)
                    .put("clickable",info.isClickable).put("longClickable",info.isLongClickable)
                    .put("editable",info.isEditable).put("checkable",info.isCheckable)
                    .put("checked",info.isChecked).put("focusable",info.isFocusable)
                    .put("focused",info.isFocused).put("selected",info.isSelected).put("enabled",info.isEnabled)
                nodes.put(JSONArray().put(b.left).put(b.top).put(b.right).put(b.bottom).put(parent)
                    .put("${info.className}$id[$index]").put(item))
                for (i in 0 until info.childCount) {
                    check(nodes.length() < 4096)
                    info.getChild(i)?.let { visit(it, own, i + 1, depth + 1, id) }
                }
            } finally { if (Build.VERSION.SDK_INT < 33) info.recycle() }
        }
        // 一次取样只纳入任务屏当前应用的窗口。系统栏、输入法和其他应用即使覆盖目标也须遮蔽。
        val snapshot = when {
            displayId==0 -> windows
            Build.VERSION.SDK_INT>=30 -> windowsOnAllDisplays[displayId].orEmpty()
            else -> return nodes
        }
        val activeRoot = if(displayId==0)rootInActiveWindow else snapshot.firstOrNull {
            it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && (it.isActive || it.isFocused)
        }?.root
        if(activeRoot==null) {
            if(Build.VERSION.SDK_INT<33)snapshot.forEach{it.recycle()}
            return nodes
        }
        val owner = activeRoot.packageName?.toString()
        val id = activeRoot.windowId
        var count = 0
        try {
            for (win in snapshot.sortedByDescending { it.id == id }) {
                val rect = Rect().also { win.getBoundsInScreen(it) }
                val root = if (win.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) win.root else null
                if (root == null || owner.isNullOrEmpty() || root.packageName?.toString() != owner) {
                    redacted?.add(rect)
                    if (root != null && Build.VERSION.SDK_INT < 33) root.recycle()
                    continue
                }
                targets?.add(rect)
                visit(root,-1,count++,0,"")
            }
            if (snapshot.isEmpty()) {
                // 没有窗口边界时只提供树检索，不导出未经筛选的截图。
                visit(activeRoot,-1,0,0,"")
            }
        } finally {
            if (Build.VERSION.SDK_INT < 33) {
                if (snapshot.isNotEmpty()) activeRoot.recycle()
                snapshot.forEach { it.recycle() }
            }
        }
        return nodes
    }

    @android.annotation.TargetApi(30)
    internal fun capture(displayId:Int=Display.DEFAULT_DISPLAY,done: (Bitmap?) -> Unit) {
        takeScreenshot(displayId, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val snapshot = result.hardwareBuffer.use { buffer ->
                    val bmp = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                    try { bmp?.copy(Bitmap.Config.ARGB_8888, false) } finally { bmp?.recycle() }
                }
                done(snapshot)
            }
            override fun onFailure(errorCode: Int) { done(null) }
        })
    }
}

internal object ScreenPickerBridge {
    private const val TRACE = "TASK_GESTURE_TRACE"
    fun traceEnabled(context: Context) = context.getSharedPreferences("settings",Context.MODE_PRIVATE).getBoolean(TRACE,false)
    fun setTrace(context: Context, enabled: Boolean) {
        context.getSharedPreferences("settings",Context.MODE_PRIVATE).edit().putBoolean(TRACE,enabled).apply()
    }

    /** 仅显示已由用户请求并获系统接受的手势。独立透明层不接收输入。 */
    internal class TraceLayer(context:Context,points:JSONArray,private val tint:Int): View(context) {
        private var playTime=0
        private var animator: android.animation.ValueAnimator?=null
        private val rows=List(points.length()){i->IntArray(5){j->points.getJSONArray(i).getInt(j)}}
        val bounds=Rect(rows.minOf{it[2]}-20,rows.minOf{it[3]}-20,rows.maxOf{it[2]}+20,rows.maxOf{it[3]}+20)
        val duration=rows.last()[0].coerceAtLeast(1)
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            color=tint
            strokeWidth=10f
            strokeCap=Paint.Cap.ROUND
            strokeJoin=Paint.Join.ROUND
            style=Paint.Style.STROKE
        }
        private val origin=IntArray(2)
        // 同指针相邻两帧之间线性插值，多指手势各自维护起点。
        internal fun render(canvas:Canvas,time:Int) {
            val prev=mutableMapOf<Int,IntArray>()
            if (rows.all { it[2]==rows[0][2] && it[3]==rows[0][3] }) {
                canvas.drawCircle(rows[0][2].toFloat(),rows[0][3].toFloat(),10f,paint)
                return
            }
            for (row in rows) {
                val last=prev.put(row[1],row)?:continue
                if (last[0]>time) continue
                val f=((time-last[0]).toFloat()/(row[0]-last[0]).coerceAtLeast(1)).coerceIn(0f,1f)
                val x=last[2].toFloat()
                val y=last[3].toFloat()
                canvas.drawLine(x,y,x+(row[2]-x)*f,y+(row[3]-y)*f,paint)
                if(row[4]!=0) prev.remove(row[1])
            }
        }
        // 首帧挂载后开始，沿用 Android 动画时长缩放，离开窗口立即取消。
        fun start(finished:()->Unit) {
            animator=android.animation.ValueAnimator.ofInt(0,duration).apply {
                duration=this@TraceLayer.duration.toLong()
                interpolator=android.view.animation.LinearInterpolator()
                addUpdateListener {
                    playTime=it.animatedValue as Int
                    invalidate()
                }
                addListener(object: android.animation.AnimatorListenerAdapter(){
                    override fun onAnimationEnd(animation:android.animation.Animator) {
                        if(isAttachedToWindow) animate().alpha(0f).withEndAction { finished() }
                    }
                })
                start()
            }
        }
        override fun onDetachedFromWindow(){
            animator?.removeAllListeners()
            animator?.cancel()
            animator=null
            animate().cancel()
            super.onDetachedFromWindow()
        }
        override fun onDraw(canvas:Canvas) {
            getLocationOnScreen(origin)
            canvas.save()
            canvas.translate(-origin[0].toFloat(),-origin[1].toFloat())
            render(canvas,playTime)
            canvas.restore()

        }
    }
    external fun frame(event: String): String

    // 使用与面板相同的 Android 字体和实际像素宽度，保留原始识别文本作为整行点击值。
    internal fun layoutOcrRows(hits:JSONArray,density:Float,image:Boolean) {
        val width=((if(image)226 else 218)*density).toInt().coerceAtLeast(1)
        val paint=android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply{textSize=14f*density}
        for(i in 0 until hits.length()){
            val row=hits.optJSONObject(i) ?: continue
            val value=row.optString("text")
            if(value.isEmpty())continue
            val layout=android.text.StaticLayout.Builder.obtain(value,0,value.length,paint,width)
                .setIncludePad(false).build()
            val lines=JSONArray()
            for(j in 0 until layout.lineCount){
                val line=value.substring(layout.getLineStart(j),layout.getLineEnd(j)).trimEnd('\r','\n')
                val measured=kotlin.math.ceil(paint.measureText(line)/density).toInt()+2
                lines.put(JSONArray().put(line).put(measured))
            }
            row.put("visualLines",lines)
        }
    }
    private var current: Panel? = null
    fun close() { current?.finish("") }
    fun result(code: Int, result: Int, data: Intent?): Boolean {
        if (code != NodeSampleArchive.EXPORT && code != NodeSampleArchive.IMPORT) return false
        current?.documentResult(code, if (result == Activity.RESULT_OK) data?.data else null)
        return true
    }
    fun open(context: Context, request: String, done: (String) -> Unit) {
        val activity = context as? Activity
        val data = runCatching { JSONObject(request) }.getOrNull()
        if (activity == null || data == null || current != null) { done(""); return }
        val service = ScreenSampleService.active
        val kind = data.getString("kind")
        val capture = kind == "PinColor" || kind == "PinImage"
        if (capture && Build.VERSION.SDK_INT < 30) {
            Toast.makeText(context, "屏幕截图需要 Android 11 或更高版本", Toast.LENGTH_LONG).show()
            done("")
            return
        }
        if (service == null && (capture || kind.startsWith("PinNode") || !Settings.canDrawOverlays(context))) {
            val accessibility = capture || kind.startsWith("PinNode")
            Toast.makeText(context, if (accessibility) "请启用点击助手无障碍服务后再选择" else "请允许显示悬浮窗后再选择", Toast.LENGTH_LONG).show()
            done("")
            val settings = if (accessibility) Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                else Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName))
            runCatching { context.startActivity(settings) }
            return
        }
        val panel = Panel(activity, service, data, done)
        current = panel
        runCatching { panel.start() }.onFailure { panel.fail() }
    }

    // 动作执行只允许独占选区或控件浮窗，任务取消不能误关用户的针脚编辑浮窗。
    internal fun runtime(service:ScreenSampleService,kind:String,id:Long,display:Display,done:(String)->Unit) {
        if(current!=null || service!==ScreenSampleService.active || !TaskRunner.valid(id) ||
            kind !in setOf("PinArea","PinNodePathString")){done("");return}
        if(!display.isValid || (display.displayId!=0 && Build.VERSION.SDK_INT<30)){done("");return}
        val data=JSONObject().put("kind",kind).put("run",id).put("display",display.displayId)
        val panel=runCatching {
            val screen=if(display.displayId==0)service else
                service.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,null)
            Panel(null,service,data,done,screen)
        }.getOrElse{done("");return}
        current=panel
        runCatching { panel.start() }.onFailure {panel.finish("")}
    }

    internal fun cancelRuntime(id:Long) {
        current?.takeIf{it.request.optLong("run",-1)==id}?.finish("")
    }

    internal class Panel(val host: Activity?, val service: ScreenSampleService?, val request: JSONObject,
                        val done: (String) -> Unit, target:Context?=null) : View(requireNotNull(target ?: service ?: host)) {
        private val taskDisplay=if(host==null)request.optInt("display") else 0
        val wm = context.getSystemService(WindowManager::class.java)
        val d = resources.displayMetrics.density
        val kind = request.getString("kind")
        val main = Handler(Looper.getMainLooper())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val size = Point()
        val origin = IntArray(2)
        val lp = WindowManager.LayoutParams().apply {
            type = if (service != null) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                else if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else WindowManager.LayoutParams.TYPE_PHONE
            format = PixelFormat.TRANSLUCENT
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        var preview: Bitmap? = null
        private var captureRegion: JSONArray? = null
        var shot: Bitmap? = null
        var items = JSONArray()
        private var transition: android.animation.ValueAnimator? = null
        private var sheetShift:Float?=null
        private var leaving: View? = null
        internal var opening = ""
        internal var fraction = 1f
        // 系统菜单由触发控件的矩形展开，节点抽屉从屏幕底部入场。滚动和搜索不重播。
        private fun marker(data:JSONArray,kind:String):Int =
            (0 until data.length()).firstOrNull {data.getJSONArray(it).optString(0)==kind} ?: -1
        private fun replaceItems(next:JSONArray) {
            val oldPopup=marker(items,"popup")
            val oldSheet=marker(items,"sheet")
            val popup=marker(next,"popup")
            val sheet=marker(next,"sheet")
            val delta=if(oldSheet>=0 && sheet>=0) items.getJSONArray(oldSheet).getInt(2)-next.getJSONArray(sheet).getInt(2) else 0
            val dragging=sheet>=0 && next.getJSONArray(sheet).optBoolean(5)
            if (dragging && opening=="sheet") clearMotion()
            val entering=when{
                popup>=0 && oldPopup<0->"popup"
                sheet>=0 && (oldSheet<0 || (!dragging && delta!=0))->"sheet"
                else->""
            }
            if(entering.isNotEmpty()){
                clearMotion()
                opening=entering
                sheetShift=if(delta==0)null else delta.toFloat()
                fraction=0f
                transition=android.animation.ValueAnimator.ofFloat(0f,1f).apply {
                    duration=if(entering=="popup")250L else 512L
                    interpolator=android.view.animation.LinearInterpolator()
                    addUpdateListener { fraction=it.animatedValue as Float; invalidate() }
                    start()
                }
            } else if (shown && ((oldPopup>=0 && popup<0)||(oldSheet>=0 && sheet<0))) {
                clearMotion()
                val index=if(oldPopup>=0)oldPopup else oldSheet
                val commands=JSONArray()
                for(i in index+1 until items.length()) commands.put(items.getJSONArray(i))
                val header=items.getJSONArray(index)
                runCatching { leaveLayer(header,commands) }
            }
            items=next
        }
        private fun clearMotion(){
            transition?.cancel()
            transition=null
            fraction=1f
            opening=""
            leaving?.let { v->
                v.animate().cancel()
                runCatching { wm.removeViewImmediate(v) }
            }
            leaving=null
        }
        // 退出只保留菜单/抽屉指令，不持有或复制屏幕画面。浮层不接收点击且在下次取样前立即释放。
        private fun leaveLayer(header:JSONArray,commands:JSONArray) {
            val rect=Rect(header.getInt(1),header.getInt(2),header.getInt(3),header.getInt(4))
            val ghost=object:View(context){
                override fun onDraw(canvas:Canvas){
                    canvas.translate(-rect.left.toFloat(),-rect.top.toFloat())
                    drawItems(canvas,commands)
                }
            }
            val params=WindowManager.LayoutParams(rect.width(),rect.height(),lp.type,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT)
            params.gravity=Gravity.START or Gravity.TOP
            params.x=rect.left
            params.y=rect.top
            wm.addView(ghost,params)
            leaving=ghost
            val motion=ghost.animate()
            if(header.getString(0)=="popup") motion.alpha(0f).setDuration(300)
            else motion.translationY(rect.height().toFloat()).setDuration(512).setInterpolator(android.view.animation.DecelerateInterpolator(2.5f))
            motion.withEndAction {
                if(leaving===ghost) {
                    leaving=null
                    runCatching { wm.removeViewImmediate(ghost) }
                }
            }.start()
        }
        private val revealCurve=android.view.animation.PathInterpolator(0f,0f,.2f,1f)
        private val sheetCurve=android.view.animation.DecelerateInterpolator(2.5f)
        internal fun enterLayer(canvas:Canvas,header:JSONArray) {
            if(opening!=header.getString(0) || fraction>=1f)return
            if(opening=="sheet") {
                val dy=(sheetShift?:(header.getInt(4)-header.getInt(2)).toFloat())*(1f-sheetCurve.getInterpolation(fraction))
                canvas.translate(0f,dy)
                return
            }
            val f=revealCurve.getInterpolation(fraction)
            val alpha=(255f*(.1f+.9f*(fraction*2.5f).coerceAtMost(1f))).roundToInt()
            fun mix(i:Int):Float=header.getInt(i)*f+header.getInt(i+4)*(1f-f)
            val box=RectF(mix(1),mix(2),mix(3),mix(4))
            canvas.saveLayerAlpha(box,alpha)
            canvas.clipRect(box)
            canvas.translate(box.centerX()-(header.getInt(1)+header.getInt(3))/2f,
                box.centerY()-(header.getInt(2)+header.getInt(4))/2f)
        }
        var full = false
        var shown = false
        private var detachBack: (() -> Unit)? = null
        // 仅全屏取样/菜单接收系统返回。点击空白录入手势前也能取消。
        private fun syncBack() {
            if (!full) {
                detachBack?.invoke()
                detachBack = null
                return
            }
            if (detachBack!=null) return
            isFocusableInTouchMode = true
            requestFocus()
            if (Build.VERSION.SDK_INT >= 33) {
                val back = findOnBackInvokedDispatcher() ?: return
                val callback = android.window.OnBackInvokedCallback {
                    if (current===this && full) dispatch(event("back"))
                }
                back.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,callback)
                detachBack={ back.unregisterOnBackInvokedCallback(callback) }
            }
        }
        override fun dispatchKeyEvent(key: KeyEvent): Boolean {
            if (full && key.keyCode==KeyEvent.KEYCODE_BACK) {
                if (key.action==KeyEvent.ACTION_UP && !key.isCanceled) dispatch(event("back"))
                return true
            }
            return super.dispatchKeyEvent(key)
        }
        private var trace:TraceLayer?=null
        private fun removeTrace() {
            trace?.let {
                it.animate().cancel()
                runCatching { wm.removeViewImmediate(it) }
            }
            trace=null
        }
        private fun showTrace(points:JSONArray) {
            if (!traceEnabled(context) || service==null) return
            removeTrace()
            val layer=TraceLayer(context,points,0xff00a9c7.toInt())
            val box=layer.bounds
            val params=WindowManager.LayoutParams(box.width(),box.height(),lp.type,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,PixelFormat.TRANSLUCENT)
            params.gravity=Gravity.TOP or Gravity.START
            params.x=box.left
            params.y=box.top
            if(Build.VERSION.SDK_INT>=28) params.layoutInDisplayCutoutMode=lp.layoutInDisplayCutoutMode
            wm.addView(layer,params)
            trace=layer
            layer.post { if (trace===layer) layer.start { if(trace===layer)removeTrace() } }
        }
        var busy = false
        var previousX = 0
        var previousY = 0
        var panelX = 0
        var panelY = 0
        var editor: EditText? = null
        var zoom = false
        private var matchedRgb = -1
        private var regions = emptyList<Rect>()
        private var visibleAreas = 0..Int.MAX_VALUE
        private var pendingColor = false
        // 仅在取色松手后对同一张冻结截图计算色块，过期结果直接丢弃。
        private fun matchColor(result: JSONObject) {
            val frame = shot ?: return
            val rgb = result.optInt("rgb")
            val range = result.optJSONArray("range") ?: return
            visibleAreas = range.getInt(0)..range.getInt(1)
            if (zoom || pendingColor || matchedRgb == rgb) return
            pendingColor = true
            val value = "(${rgb shr 16},${rgb shr 8 and 255},${rgb and 255})"
            val similarity = request.optJSONArray("test")?.optJSONObject(0)?.optJSONObject("fields")
                ?.optJSONObject("相似度")?.optString("value")?.toIntOrNull() ?: 100
            val copy = frame.copy(Bitmap.Config.ARGB_8888,false) ?: run { pendingColor=false; return }
            Thread({
                val boxes = runCatching {
                    val rows = RecognitionBridge.colors(copy,value,similarity)
                    List(rows.length()) {
                        val box = rows.getJSONArray(it)
                        Rect(box.getInt(0),box.getInt(1),box.getInt(2),box.getInt(3))
                    }
                }.getOrDefault(emptyList())
                copy.recycle()
                main.post {
                    pendingColor = false
                    if (current !== this || !full) return@post
                    if (shot===frame) {
                        matchedRgb=rgb
                        regions=boxes
                        val areas=boxes.map { it.width()*it.height() }
                        dispatch(event("colors").put("rgb",rgb).put("lo",areas.minOrNull()?:0).put("hi",areas.maxOrNull()?:0))
                    } else dispatch(event("colors").put("rgb",-1))
                }
            },"picker-color").start()
        }
        var focusX = 0
        var focusY = 0
        var treeSnapshot = JSONArray()
        var documentCode = 0
        val timeout = Runnable { finish("") }
        fun measureScreen() { wm.defaultDisplay.getRealSize(size) }
        fun start() {
            measureScreen()
            val init = event("init").put("test",request.optJSONArray("test")).put("models",JSONArray(OcrBridge.models())).put("canPlay",request.optBoolean("canPlay")).put("kind", kind).put("d", d.toDouble())
                .put("dark", resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
            if (kind == "PinImage") {
                val imageData=runCatching { JSONObject(request.optString("value")) }.getOrNull()
                captureRegion=imageData?.optJSONArray("captureRegion")?.takeIf { it.length()==4 }
                val png=imageData?.optString("png")?.takeIf{it.isNotEmpty()}
                if (png != null) {
                    val bytes = Base64.decode(png, Base64.NO_WRAP)
                    preview = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            } else init.put("value", request.optString("value"))
            dispatch(init.put("direct",host==null))
            host?.moveTaskToBack(true)
        }
        fun event(name: String) = JSONObject().put("op",name).put("w",size.x).put("h",size.y)
        fun fail() {
            Toast.makeText(context, "无法获取取样画面，请检查授权或切换到允许截图的页面", Toast.LENGTH_LONG).show()
            finish("")
        }
        fun removePanel() {
            clearMotion()
            detachBack?.invoke()
            detachBack=null
            if (shown) runCatching { wm.removeViewImmediate(this) }
            shown = false
        }
        fun finish(reply: String) {
            if (current !== this) return
            current = null
            removeTrace()
            main.removeCallbacksAndMessages(null)
            removeEditor()
            removePanel()
            shot?.recycle()
            preview?.recycle()
            matched.forEach{it.recycle()}
            work.set(true)
            frame(event("release").toString())
            done(reply)
            val host=host ?: return
            if (!host.isDestroyed && !host.isFinishing) runCatching {
                host.getSystemService(ActivityManager::class.java).appTasks.firstOrNull { it.taskInfo?.id == host.taskId }?.moveToFront()
            }
        }
        private fun dispatch(input: JSONObject) {
            if (current !== this) return
            main.removeCallbacks(timeout)
            main.postDelayed(timeout, 300_000)
            val result = JSONObject(frame(input.toString()))
            when (result.getString("op")) {
                "cancel" -> finish("")
                "region" -> dispatch(event("full"))
                "benchStop" -> { work.set(true);busy=false;dispatch(event("tested").put("error","取消")) }
                "recognize" -> recognize(result,input.optString("op")=="touch" && input.optInt("a")==MotionEvent.ACTION_UP)
                "testEdit" -> edit(0,0,result)
                "save" -> {
                    if(host==null){
                        val record=treeSnapshot.optJSONArray(result.optInt("index",-1))?.optJSONObject(6)
                        result.put("package",record?.optString("package")).put("window",record?.optInt("windowId"))
                        finish(result.toString())
                        return
                    }
                    request.put("applied",result.optJSONObject("applied"))
                    if (kind != "PinImage") request.put("value",result.getString("value"))
                    finish(request.toString())
                }
                "pasteArea" -> {
                    val data=context.getSystemService(ClipboardManager::class.java).primaryClip
                    val value=if(data!=null && data.itemCount>0)data.getItemAt(0).text?.toString().orEmpty() else ""
                    dispatch(event("parameter").put("name","查找区域").put("value",value))
                }
                "copy" -> context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("颜色",result.getString("value")))
                "sample" -> sample()
                "play" -> {
                    // 仅本次按下播放按钮并松开才回放；自动刷新和恢复页面不触发。
                    if (input.optString("op") == "touch" && input.optInt("a") == MotionEvent.ACTION_UP && request.optBoolean("canPlay")) {
                        // 回放期间浮窗不接收任何点击，防止轨迹再次按下播放键。
                        busy = true
                        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        wm.updateViewLayout(this,lp)
                        fun restoreTouch() {
                            if (current!==this) return
                            busy=false
                            lp.flags=lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                            if (shown) runCatching { wm.updateViewLayout(this,lp) }.onFailure { fail() }
                        }
                        val orientation = wm.defaultDisplay.rotation
                        val accepted = service != null && SampleGesture.replay(service, result.getJSONArray("points"),size,
                            {current===this && busy && orientation==wm.defaultDisplay.rotation && service===ScreenSampleService.active},::restoreTouch,pointTap=kind=="PinPoint")
                        if (accepted) runCatching { showTrace(result.getJSONArray("points")) } else restoreTouch()
                        if (!accepted) Toast.makeText(context,"无法回放，请检查无障碍服务和手势范围",Toast.LENGTH_SHORT).show()
                    }
                }
                "export" -> document(NodeSampleArchive.EXPORT)
                "import" -> document(NodeSampleArchive.IMPORT)
                "search" -> search(result.getString("text"),result.getInt("y"))
                "pixel" -> shot?.let {
                    val rgb = it.getPixel(result.getInt("x"),result.getInt("y"))
                    dispatch(event("pixel").put("pixel",rgb))
                }
                "crop" -> crop(result.getJSONArray("rect"))
                "edit" -> edit(result.getInt("index"),result.getInt("value"),anchor=result.optJSONArray("anchor"))
                "swap" -> {
                    panelY = (size.y - lp.height - panelY).coerceAtLeast(0)
                    move()
                }
                "drag" -> {
                    val x = input.getInt("rawX")
                    val y = input.getInt("rawY")
                    panelX += x - previousX
                    panelY += y - previousY
                    previousX = x
                    previousY = y
                    move()
                }
                "draw" -> {
                    replaceItems(result.getJSONArray("items"))
                    full = result.getBoolean("full")
                    lp.flags = if(full) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                        else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    zoom = result.optBoolean("zoom")
                    if (kind=="PinColor") {
                        if (!full || zoom) { matchedRgb=-1; regions=emptyList() }
                        else if (!result.optBoolean("choice")) matchColor(result)
                    }
                    focusX = result.optInt("x")
                    focusY = result.optInt("y")
                    if (!result.optBoolean("tree") && kind.startsWith("PinNode")) removeEditor()
                    if (!full) { shot?.recycle(); shot = null; treeSnapshot=JSONArray() }
                    lp.width = result.getInt("w")
                    lp.height = result.getInt("h")
                    // 原浮窗的默认锚点和屏幕重力均为中心，仅在首次展示时定位。
                    if (input.optString("op") == "init") {
                        panelX = (size.x - lp.width) / 2
                        panelY = (size.y - lp.height) / 2
                    }
                    move()
                    if (!shown) { wm.addView(this,lp); shown = true }
                    syncBack()
                    invalidate()
                }
            }
        }
        private fun move() {
            lp.x = if (full) 0 else panelX.coerceIn(0,(size.x-lp.width).coerceAtLeast(0))
            lp.y = if (full) 0 else panelY.coerceIn((32*d).toInt(),(size.y-lp.height-48*d).toInt().coerceAtLeast((32*d).toInt()))
            if (shown && (width != lp.width || height != lp.height || !full)) wm.updateViewLayout(this,lp)
        }
        // 先撤下预览，再请求一次取样，避免截图里包含浮窗本身。
        private fun sample() {
            removePanel()
            main.postDelayed({
                if (current !== this) return@postDelayed
                if(host==null && (!TaskRunner.valid(request.optLong("run")) || service!==ScreenSampleService.active ||
                    wm.defaultDisplay.displayId!=taskDisplay || !wm.defaultDisplay.isValid)) { finish("");return@postDelayed }
                measureScreen()
                val e = event("full")
                runCatching {
                    if ((kind=="PinArea" || kind=="PinImage") && service!=null) {
                        e.put("nodes",service.boundsTree(boundsOnly=true,displayId=taskDisplay))
                    }
                    when (kind) {
                        "PinPoint","PinArea","PinTouchPath" -> {
                            if (Build.VERSION.SDK_INT >= 30 && service!=null) service.capture(taskDisplay) { bitmap ->
                                if (current!==this) { bitmap?.recycle(); return@capture }
                                if (bitmap!=null && bitmap.width==size.x && bitmap.height==size.y) {
                                    shot=bitmap
                                    e.put("frozen",true)
                                } else bitmap?.recycle()
                                runCatching { dispatch(e) }.onFailure { fail() }
                            } else dispatch(e)
                        }
                        "PinImage","PinColor" -> if (Build.VERSION.SDK_INT >= 30) requireNotNull(service).capture { bitmap ->
                            if (current !== this) { bitmap?.recycle(); return@capture }
                            if (bitmap == null || bitmap.width != size.x || bitmap.height != size.y) {
                                bitmap?.recycle(); fail()
                            } else {
                                shot = bitmap
                                runCatching { dispatch(e) }.onFailure { fail() }
                            }
                        }
                        "PinNodePathString","PinNodePathTextString" -> {
                            val masks = mutableListOf<Rect>()
                            val sampler = requireNotNull(service)
                            val targets = mutableListOf<Rect>()
                            val nodes = sampler.boundsTree(masks, targets=targets,displayId=taskDisplay)
                            if (nodes.length()==0) { fail(); return@postDelayed }
                            treeSnapshot = nodes
                            e.put("nodes",nodes)
                            if (Build.VERSION.SDK_INT >= 30) sampler.capture(taskDisplay) { bitmap ->
                                if (current !== this) { bitmap?.recycle(); return@capture }
                                if (bitmap != null && bitmap.width==size.x && bitmap.height==size.y) {
                                    if (targets.isNotEmpty()) shot = NodeSampleArchive.mask(bitmap,targets,masks)
                                    bitmap.recycle()
                                } else bitmap?.recycle()
                                runCatching { dispatch(e) }.onFailure { fail() }
                            } else dispatch(e)
                        }
                        else -> dispatch(e)
                    }
                }.onFailure { fail() }
            },300)
        }
        // 只保留用户确认的裁剪结果。PNG 编码移出 UI 线程。
        private fun crop(rect: JSONArray) {
            val source = shot ?: return
            val x = rect.getInt(0)
            val y = rect.getInt(1)
            val part = Bitmap.createBitmap(source,x,y,rect.getInt(2)-x,rect.getInt(3)-y)
            val owned = if (part === source) source.copy(Bitmap.Config.ARGB_8888,false) else part
            busy = true
            Thread({
                val output = runCatching {
                    val bytes = ByteArrayOutputStream()
                    check(owned.compress(Bitmap.CompressFormat.PNG,100,bytes))
                    val thumb = Bitmap.createScaledBitmap(owned,16,16,true)
                    val pixels = JSONArray()
                    for (j in 0 until 16) for (i in 0 until 16) pixels.put(thumb.getPixel(i,j) and 0xffffff)
                    if (thumb !== owned) thumb.recycle()
                    JSONObject().put("captureRegion",rect).put("pixels",pixels).put("png",Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP)).toString()
                }
                main.post {
                    busy = false
                    if (current !== this || output.isFailure) {
                        owned.recycle()
                        if (current === this) fail()
                    } else {
                        preview?.recycle()
                        preview = owned
                        captureRegion=rect
                        boxes=JSONArray()
                        request.put("value",output.getOrThrow())
                        dispatch(event("cropped"))
                    }
                }
            },"TouchSample").start()
        }

        @Suppress("DEPRECATION")
        private fun document(code: Int) {
            val host=host ?: return
            if (code == NodeSampleArchive.EXPORT && shot == null) {
                Toast.makeText(context,"未能取得截图，无法导出控件树",Toast.LENGTH_SHORT).show()
                return
            }
            documentCode = code
            removeEditor()
            removePanel()
            val intent = if (code==NodeSampleArchive.EXPORT)
                Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,"控件树.ttl")
            else Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            intent.addCategory(Intent.CATEGORY_OPENABLE)
            runCatching {
                host.getSystemService(ActivityManager::class.java).appTasks.firstOrNull { it.taskInfo?.id == host.taskId }?.moveToFront()
                host.startActivityForResult(intent,code)
            }.onFailure { documentResult(code,null) }
        }
        fun documentResult(code: Int, uri: Uri?) {
            val host=host ?: return
            if (current !== this || documentCode!=code) return
            documentCode=0
            if (uri==null) { host.moveTaskToBack(true); dispatch(event("refresh")); return }
            val snapshot=shot
            val nodes=treeSnapshot
            val dimensions=Point(size)
            Thread({
                val loaded=runCatching {
                    if (code==NodeSampleArchive.EXPORT) {
                        NodeSampleArchive.save(host.contentResolver,uri,requireNotNull(snapshot),nodes)
                        null
                    } else NodeSampleArchive.load(host.contentResolver,uri,dimensions)
                }
                main.post {
                    val imported=loaded.getOrNull()
                    if (current!==this) { imported?.first?.recycle();return@post }
                    host.moveTaskToBack(true)
                    if (loaded.isFailure) Toast.makeText(context,"无法读写控件树文件",Toast.LENGTH_SHORT).show()
                    if (imported!=null) {
                        shot?.recycle()
                        shot=imported.first
                        treeSnapshot=imported.second
                        dispatch(event("full").put("nodes",treeSnapshot))
                    } else dispatch(event("refresh"))
                }
            },"TouchNodeFile").start()
        }
        private fun removeEditor() {
            editor?.let { runCatching { wm.removeViewImmediate(it) } }
            editor = null
        }
        // 搜索框只收集输入，层级、过滤和滚动由 Rust 对冻结快照处理。
        private fun search(initial: String, top: Int) {
            removeEditor()
            val input = EditText(context)
            input.setText(initial)
            input.setSelection(initial.length)
            input.hint = "搜索"
            input.setSingleLine()
            input.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            val params = WindowManager.LayoutParams((size.x-236*d).toInt().coerceAtLeast(1),(48*d).toInt(),lp.type,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT)
            params.x = (44*d).toInt()
            params.y = top+(4*d).toInt()
            params.gravity = lp.gravity
            params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            input.addTextChangedListener(object:android.text.TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) = Unit
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) = Unit
                override fun afterTextChanged(s:android.text.Editable?) {
                    if (editor === input) dispatch(event("search").put("text",s.toString()))
                }
            })
            input.setOnEditorActionListener { _,_,_ -> removeEditor(); true }
            input.setOnTouchListener { _,motion -> if (motion.action==MotionEvent.ACTION_OUTSIDE) removeEditor(); false }
            wm.addView(input,params)
            editor=input
            input.requestFocus()
        }
        // 预览仅保留一张缩略图，测试完成后立即释放全分辨率截图。
        private var matched=emptyList<Bitmap>()
        private var work=java.util.concurrent.atomic.AtomicBoolean(false)
        private var boxes=JSONArray()
        private fun recognize(cfg:JSONObject,tap:Boolean){
            val orientation=resources.configuration.orientation
            val rotation=wm.defaultDisplay.rotation
            val displaySize=Point(size.x,size.y)
            work.set(true)
            val task=java.util.concurrent.atomic.AtomicBoolean(false)
            work=task
            val ocr=cfg.optString("name")=="OCR 测试"
            val liveOcr=ocr && tap && cfg.optBoolean("touch") && cfg.optJSONObject("ocrAnchor")!=null
            if (liveOcr && kind=="PinImage" && captureRegion!=null) cfg.put("rect",captureRegion)
            val previous=boxes.optJSONArray(cfg.optInt("selected",0))
            val bench=cfg.optBoolean("bench")
            if(kind=="PinImage")cfg.put("captureRegion",captureRegion)
            var attempted=false
            busy=true
            removeEditor()
            removePanel()
            var captureStart=0L
            fun submit(bitmap:Bitmap?,tree:JSONArray?=null){
                if(bitmap!=null && captureStart>0)cfg.put("captureNs",System.nanoTime()-captureStart)
                if(current!==this){bitmap?.recycle();return}
                if(bitmap!=null && (size.x!=bitmap.width || size.y!=bitmap.height)){bitmap.recycle();fail();return}
                val start=SystemClock.uptimeMillis()
                fun progress(n:Int){
                    if(current!==this || task.get())return
                    busy=false
                    dispatch(event("tested").put("progress",n).put("runs",cfg.optInt("runs")))
                }
                if(bench)progress(0)
                RecognitionBridge.run(cfg,bitmap,preview,tree,task::get,::progress){ result->
                    if(current!==this || task.get()){bitmap?.recycle();return@run}
                    matched.forEach{it.recycle()}
                    boxes=result.optJSONArray("hits")?:JSONArray()
                    if(ocr)layoutOcrRows(boxes,d,kind=="PinImage")
                    matched=when {
                        bitmap==null -> emptyList()
                        ocr && kind=="PinArea" -> {
                            // 仅保留用户选取部分的低分辨率副本，不缓存整张截图。
                            val r=cfg.getJSONArray("rect")
                            val src=Rect(r.getInt(0),r.getInt(1),r.getInt(2),r.getInt(3))
                            if(!src.intersect(0,0,bitmap.width,bitmap.height))emptyList()
                            else {
                                val factor=minOf(1f,240*d/src.width(),96*d/src.height())
                                val thumb=Bitmap.createBitmap((src.width()*factor).toInt().coerceAtLeast(1),
                                    (src.height()*factor).toInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888)
                                Canvas(thumb).drawBitmap(bitmap,src,Rect(0,0,thumb.width,thumb.height),Paint(Paint.FILTER_BITMAP_FLAG))
                                result.put("areaImage",true)
                                listOf(thumb)
                            }
                        }
                        cfg.optString("name") in setOf("找图测试","颜色测试") -> thumbnails(bitmap,boxes)
                        else -> emptyList()
                    }
                    bitmap?.recycle()
                    var completed=false
                    fun complete(){
                        if(completed || current!==this || task.get())return
                        completed=true
                        busy=false
                        dispatch(result.put("elapsed",SystemClock.uptimeMillis()-start))
                    }
                    val selected=RecognitionBridge.locate(boxes,previous)
                    result.put("selected",selected.coerceAtLeast(0))
                    val hit=if (ocr) RecognitionBridge.liveOcrBox(boxes,cfg.optJSONObject("ocrAnchor")) else boxes.optJSONArray(selected)
                    if(tap && cfg.optBoolean("touch") && ((previous!=null && selected<0) || (ocr && hit==null))){
                        result.put("error","当前目标已变化，已取消试点")
                    }
                    if(tap && !bench && service!=null && cfg.optBoolean("touch") && (!ocr || liveOcr) &&
                        hit!=null && current===this && service===ScreenSampleService.active &&
                        !attempted && orientation==resources.configuration.orientation &&
                        rotation==wm.defaultDisplay.rotation && displaySize==size){
                        attempted=true
                        val x=(hit.getInt(0)+hit.getInt(2))/2
                        val y=(hit.getInt(1)+hit.getInt(3))/2
                        val points=JSONArray().put(JSONArray(listOf(0,0,x,y,0))).put(JSONArray(listOf(50,0,x,y,1)))
                        if(x in 0 until size.x && y in 0 until size.y && SampleGesture.replay(service,points,size,{current===this && busy && rotation==wm.defaultDisplay.rotation},::complete,{
                            result.put("clicked",true)
                            if(ocr)result.put("clickedBounds",hit)
                            showTrace(points)
                        },pointTap=true)){
                            main.postDelayed({complete()},1500)
                            return@run
                        }
                        result.put("error","点击失败")
                    }
                    complete()
                }
            }
            main.postDelayed({
                if(current!==this || task.get())return@postDelayed
                if(kind=="PinImage" && preview==null){
                    busy=false
                    dispatch(event("tested").put("error","请先选取图片"))
                    return@postDelayed
                }
                runCatching{
                    when{
                        kind.startsWith("PinNode")->submit(null,requireNotNull(service).boundsTree())
                        kind=="PinImage" && ocr && !liveOcr->submit(null)
                        service!=null && Build.VERSION.SDK_INT>=30->{
                            captureStart=System.nanoTime()
                            service.capture{ if(it==null){if(current===this)fail()}else submit(it) }
                        }
                        else->{busy=false;dispatch(event("tested").put("error","无法获取取样画面，请检查授权"))}
                    }
                }.onFailure{fail()}
            },160)
        }

        private fun thumbnails(frame:Bitmap,hits:JSONArray):List<Bitmap> {
            if(hits.length() !in 1..100)return emptyList()
            val density=if(hits.length()==1)d else minOf(2f,kotlin.math.sqrt(500000f/hits.length()/(112*76)))
            val padding=(16*density+.5f).toInt()
            return List(hits.length()){i->
                val a=hits.getJSONArray(i)
                val src=Rect(a.getInt(0),a.getInt(1),a.getInt(2),a.getInt(3))
                src.inset(-padding,-padding)
                src.intersect(0,0,frame.width,frame.height)
                val scale=minOf(1f,112*density/src.width(),76*density/src.height())
                val width=(src.width()*scale+.5f).toInt().coerceAtLeast(1)
                val height=(src.height()*scale+.5f).toInt().coerceAtLeast(1)
                Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).also{thumb->
                    Canvas(thumb).drawBitmap(frame,src,Rect(0,0,width,height),Paint(Paint.FILTER_BITMAP_FLAG))
                }
            }
        }
        private fun drawMatch(canvas:Canvas,bounds:RectF,selected:Int){
            val b=matched.getOrNull(selected)?:return
            val matrix=Matrix()
            matrix.setRectToRect(RectF(0f,0f,b.width.toFloat(),b.height.toFloat()),bounds,Matrix.ScaleToFit.CENTER)
            canvas.drawBitmap(b,matrix,null)
        }
        // Rust 提供点击字段的实际边界，横向排列或面板滚动后仍原位编辑。
        private fun edit(index: Int, initial: Int, parameter:JSONObject?=null, anchor:JSONArray?=parameter?.optJSONArray("anchor")) {
            removeEditor()
            val input = EditText(context)
            input.gravity = Gravity.CENTER
            input.inputType = if (parameter==null) android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED else android.text.InputType.TYPE_CLASS_NUMBER
            input.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            val multiline=parameter?.optString("name").orEmpty() in listOf("控件身份","控件路径")
            if(multiline){
                input.inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                input.imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                input.gravity=Gravity.START or Gravity.TOP
                input.isVerticalScrollBarEnabled=true
            } else if (parameter?.optString("name")=="文本") {
                input.inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            input.setText(parameter?.optString("value") ?: initial.toString())
            if (multiline) input.setSelection(input.length()) else input.selectAll()
            input.textSize=13f
            val dark=resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES
            input.setTextColor(if (dark) Color.WHITE else Color.BLACK)
            input.background=android.graphics.drawable.GradientDrawable().apply {
                cornerRadius=12*d
                setColor(if(dark) 0xff29282e.toInt() else 0xfff7f7f7.toInt())
                setStroke((1.5f*d).roundToInt(),if(dark) 0xffd0bcff.toInt() else 0xff6750a4.toInt())
            }
            input.setPadding((4*d).toInt(),(2*d).toInt(),(4*d).toInt(),(2*d).toInt())
            val left=anchor?.optInt(0) ?: (8*d).toInt()
            val top=anchor?.optInt(1) ?: (46*d).toInt()
            val width=((anchor?.optInt(2) ?: lp.width)-left).coerceAtLeast((36*d).toInt())
            val height=((anchor?.optInt(3) ?: (top+42*d).toInt())-top).coerceAtLeast(((if(multiline)80 else 36)*d).toInt())
            val params = WindowManager.LayoutParams(width,height,lp.type,WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT)
            params.x=(lp.x+left).coerceIn(0,(size.x-width).coerceAtLeast(0))
            params.y=(lp.y+top).coerceIn(0,(size.y-height).coerceAtLeast(0))
            params.gravity = lp.gravity
            params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            fun commit() {
                if (editor !== input) return
                removeEditor()
                if(parameter!=null)dispatch(event("parameter").put("name",parameter.getString("name")).put("value",input.text.toString()))
                else dispatch(event("edit").put("index",index).put("value",input.text.toString().toIntOrNull() ?: 0))
            }
            if (parameter==null) input.addTextChangedListener(object:android.text.TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) = Unit
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) = Unit
                override fun afterTextChanged(s:android.text.Editable?) {
                    if (editor===input) dispatch(event("edit").put("index",index).put("value",s.toString().toIntOrNull()?:0))
                }
            })
            if(!multiline)input.setOnEditorActionListener { _,_,_ -> commit(); true }
            input.setOnTouchListener { _,motion -> if (motion.action==MotionEvent.ACTION_OUTSIDE) commit(); false }
            wm.addView(input,params)
            editor = input
            input.requestFocus()
        }
        override fun onConfigurationChanged(config: Configuration) {
            super.onConfigurationChanged(config)
            measureScreen()
            // 旧帧仅能在原方向裁剪，旋转后回到预览，由用户重新选择。
            removeEditor()
            dispatch(event(if (full) "rotate" else "resize"))
        }
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (busy) return true
            getLocationOnScreen(origin)
            val x = e.rawX.toInt()
            val y = e.rawY.toInt()
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                previousX = x
                previousY = y
            }
            val input = event("touch").put("panelX",lp.x).put("panelY",lp.y).put("held",e.eventTime-e.downTime).put("a",e.actionMasked).put("rawX",x).put("rawY",y)
                .put("x",if(full)x else e.x.toInt()).put("y",if(full)y else e.y.toInt())
            if (full && kind=="PinColor") shot?.let {
                input.put("pixel",it.getPixel(x.coerceIn(0,it.width-1),y.coerceIn(0,it.height-1)))
            }
            if (full && kind=="PinTouchPath") {
                val points = JSONArray()
                for (i in 0 until e.pointerCount) {
                    val end = (e.actionMasked==MotionEvent.ACTION_UP || e.actionMasked==MotionEvent.ACTION_POINTER_UP) && e.actionIndex==i
                    val history=e.historySize-1
                    val px=if(history>=0)e.getHistoricalX(i,history) else e.getX(i)
                    val py=if(history>=0)e.getHistoricalY(i,history) else e.getY(i)
                    points.put(JSONArray().put(e.getPointerId(i)).put(px.toInt()+origin[0]).put(py.toInt()+origin[1]).put(if(end)1 else 0))
                }
                input.put("points",points).put("t",e.eventTime-e.downTime).put("time",e.eventTime)
            }
            runCatching { dispatch(input) }.onFailure { fail() }
            return true
        }
        private fun color(rgb: Int) = rgb or Color.BLACK
        private fun drawPath(canvas: Canvas, data: JSONArray) {
            val pts = data.getJSONArray(1)
            val bounds = data.optJSONArray(3)
            if (pts.length()==0) return
            val paths = mutableMapOf<Int,Path>()
            val all = Path()
            val extent = RectF()
            for (i in 0 until pts.length()) {
                val a = pts.getJSONArray(i)
                val id = a.getInt(1)
                val x = a.getInt(2).toFloat()
                val y = a.getInt(3).toFloat()
                if (i==0) extent.set(x,y,x,y) else extent.union(x,y)
                val path = paths.getOrPut(id) { Path().apply { moveTo(x,y) } }
                path.lineTo(x,y)
                if (a.getInt(4)!=0) { all.addPath(path); paths.remove(id) }
            }
            paths.values.forEach { all.addPath(it) }
            if (bounds!=null) {
                // TouchPathView 采用固定 5px 线宽，单轴轨迹不会沿另一轴放大。
                val width=(bounds.getInt(2)-bounds.getInt(0)-10).coerceAtLeast(1)
                val height=(bounds.getInt(3)-bounds.getInt(1)-10).coerceAtLeast(1)
                val scale=minOf(if(extent.width()==0f)1f else width/extent.width(),
                    if(extent.height()==0f)1f else height/extent.height())
                val matrix=Matrix()
                matrix.setScale(scale,scale)
                matrix.postTranslate(bounds.getInt(0)+width/2f-extent.centerX()*scale,
                    bounds.getInt(1)+height/2f-extent.centerY()*scale)
                all.transform(matrix)
            }
            p.color=color(data.getInt(2))
            p.style=Paint.Style.STROKE
            p.strokeWidth=if(bounds==null)10f else 5f
            p.strokeCap=Paint.Cap.ROUND
            p.strokeJoin=Paint.Join.ROUND
            canvas.drawPath(all,p)
        }
        // 平台仅栅格化 Rust 布局命令。全屏坐标包含系统栏和刘海偏移。
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (full) {
                getLocationOnScreen(origin)
                canvas.translate(-origin[0].toFloat(),-origin[1].toFloat())
                shot?.let {
                    canvas.save()
                    if (zoom) {
                        canvas.translate(size.x/2f,size.y/2f)
                        canvas.scale(8f,8f)
                        canvas.translate(-focusX-0.5f,-focusY-0.5f)
                    }
                    canvas.drawBitmap(it,0f,0f,null)
                    canvas.restore()
                }
            }
            if (full && !zoom && kind=="PinColor" && regions.isNotEmpty()) {
                val layer=canvas.saveLayer(null,null)
                canvas.drawColor(0x80000000.toInt())
                val reveal=Paint().apply { xfermode=PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
                for (r in regions) if (r.width()*r.height() in visibleAreas) canvas.drawRect(r,reveal)
                canvas.restoreToCount(layer)
            }
            drawItems(canvas,items)
        }
        private fun drawItems(canvas:Canvas,items:JSONArray) {
            val saved=canvas.save()
            for (i in 0 until items.length()) {
                val a=items.getJSONArray(i)
                fun f(index: Int)=a.getInt(index).toFloat()
                if (a.getString(0)=="path") { drawPath(canvas,a); continue }
                val x=f(1)
                val y=f(2)
                p.style=Paint.Style.FILL
                p.strokeWidth=d
                when (a.getString(0)) {
                    "sheet","popup"->enterLayer(canvas,a)
                    "offset" -> canvas.translate(x,y)
                    "fill","box"->{
                        if (a.getString(0)=="box") p.style=Paint.Style.STROKE
                        p.color=color(a.getInt(5))
                        canvas.drawRoundRect(x,y,f(3),f(4),f(6)*d,f(6)*d,p)
                    }
                    "text"->{
                        p.textSize=f(4)*d
                        p.color=color(a.getInt(5))
                        p.textAlign=Paint.Align.CENTER
                        val value=a.getString(3)
                        val width=f(6)
                        val n=p.breakText(value,true,width,null)
                        canvas.drawText(value.take(n),x,y-(p.ascent()+p.descent())/2,p)
                    }
                    "icon"->{
                        val name=a.getString(3)
                        val res=actionIcons[name] ?: Bridge.icons[name] ?: continue
                        val icon=resources.getDrawable(res,null).mutate()
                        icon.setTint(color(a.getInt(4)))
                        icon.setBounds((x-12*d).toInt(),(y-12*d).toInt(),(x+12*d).toInt(),(y+12*d).toInt())
                        icon.draw(canvas)
                    }
                    "cross"->{
                        p.color=color(a.getInt(3))
                        canvas.drawCircle(x,y,3*d,p)
                        canvas.drawLine(x,0f,x,size.y.toFloat(),p)
                        canvas.drawLine(0f,y,size.x.toFloat(),y,p)
                    }
                    "mask"->{
                        p.color=0x66000000
                        canvas.drawRect(0f,0f,size.x.toFloat(),y,p)
                        canvas.drawRect(0f,f(4),size.x.toFloat(),size.y.toFloat(),p)
                        canvas.drawRect(0f,y,x,f(4),p)
                        canvas.drawRect(f(3),y,size.x.toFloat(),f(4),p)
                    }
                    "match"->drawMatch(canvas,RectF(x,y,f(3),f(4)),a.getInt(5))
                    "image"->preview?.let {
                        val matrix=Matrix()
                        matrix.setRectToRect(RectF(0f,0f,it.width.toFloat(),it.height.toFloat()),RectF(x,y,f(3),f(4)),Matrix.ScaleToFit.CENTER)
                        canvas.drawBitmap(it,matrix,null)
                    }
                }
            }
            canvas.restoreToCount(saved)
        }
    }
}
