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
    override fun onServiceConnected() { active = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
    override fun onDestroy() {
        if (active === this) {
            ScreenPickerBridge.close()
            active = null
        }
        super.onDestroy()
    }

    // 不读取节点文字、描述或输入值。路径仅含原版的类名、控件 ID 和层级序号。
    internal fun boundsTree(): JSONArray {
        val nodes = JSONArray()
        fun visit(info: AccessibilityNodeInfo, parent: Int, index: Int, depth: Int, inherited: String) {
            try {
                if (nodes.length() >= 2048 || depth > 96 || info.isPassword) return
                val b = Rect()
                info.getBoundsInScreen(b)
                if (!info.isVisibleToUser || b.isEmpty) return
                val id = info.viewIdResourceName?.takeIf { it.isNotEmpty() }?.let { "[id=$it]" } ?: inherited
                val line = "${info.className}$id[$index]"
                val own = nodes.length()
                nodes.put(JSONArray().put(b.left).put(b.top).put(b.right).put(b.bottom).put(parent).put(line))
                for (i in 0 until info.childCount) {
                    if (nodes.length() >= 2048) break
                    info.getChild(i)?.let { visit(it, own, i + 1, depth + 1, id) }
                }
            } finally { if (Build.VERSION.SDK_INT < 33) info.recycle() }
        }
        rootInActiveWindow?.let { visit(it, -1, 0, 0, "") }
        return nodes
    }

    @android.annotation.TargetApi(30)
    internal fun capture(done: (Bitmap?) -> Unit) {
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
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
    external fun frame(event: String): String
    private var current: Panel? = null
    fun close() { current?.finish("") }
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

    private class Panel(val host: Activity, val service: ScreenSampleService?, val request: JSONObject,
                        val done: (String) -> Unit) : View(service ?: host) {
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
        var shot: Bitmap? = null
        var items = JSONArray()
        var full = false
        var shown = false
        var busy = false
        var previousX = 0
        var previousY = 0
        var panelX = 0
        var panelY = 0
        var editor: EditText? = null
        var zoom = false
        var focusX = 0
        var focusY = 0
        var playback = 0L
        val timeout = Runnable { finish("") }
        fun measureScreen() { wm.defaultDisplay.getRealSize(size) }
        fun start() {
            measureScreen()
            val init = event("init").put("kind", kind).put("d", d.toDouble())
                .put("dark", resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
            if (kind == "PinImage") {
                val png = runCatching { JSONObject(request.optString("value")).getString("png") }.getOrNull()
                if (png != null) {
                    val bytes = Base64.decode(png, Base64.NO_WRAP)
                    preview = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            } else init.put("value", request.optString("value"))
            panelX = ((size.x - 280*d)/2).toInt().coerceAtLeast(0)
            panelY = (size.y * .25f).toInt()
            dispatch(init)
            host.moveTaskToBack(true)
        }
        fun event(name: String) = JSONObject().put("op",name).put("w",size.x).put("h",size.y)
        fun fail() {
            Toast.makeText(context, "无法获取取样画面，请检查授权或切换到允许截图的页面", Toast.LENGTH_LONG).show()
            finish("")
        }
        fun removePanel() {
            if (shown) runCatching { wm.removeViewImmediate(this) }
            shown = false
        }
        fun finish(reply: String) {
            if (current !== this) return
            current = null
            main.removeCallbacksAndMessages(null)
            removeEditor()
            removePanel()
            shot?.recycle()
            preview?.recycle()
            frame(event("release").toString())
            done(reply)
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
                "save" -> {
                    if (kind != "PinImage") request.put("value",result.getString("value"))
                    finish(request.toString())
                }
                "copy" -> context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("颜色",result.getString("value")))
                "sample" -> { playback=0L; sample() }
                "play" -> { playback=SystemClock.uptimeMillis(); invalidate() }
                "search" -> search(result.getString("text"),result.getInt("y"))
                "pixel" -> shot?.let {
                    val rgb = it.getPixel(result.getInt("x"),result.getInt("y"))
                    dispatch(event("pixel").put("pixel",rgb))
                }
                "crop" -> crop(result.getJSONArray("rect"))
                "edit" -> edit(result.getInt("index"),result.getInt("value"))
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
                    items = result.getJSONArray("items")
                    full = result.getBoolean("full")
                    zoom = result.optBoolean("zoom")
                    focusX = result.optInt("x")
                    focusY = result.optInt("y")
                    if (!result.optBoolean("tree") && kind.startsWith("PinNode")) removeEditor()
                    if (!full) { shot?.recycle(); shot = null }
                    lp.width = result.getInt("w")
                    lp.height = result.getInt("h")
                    move()
                    if (!shown) { wm.addView(this,lp); shown = true }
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
                measureScreen()
                val e = event("full")
                runCatching {
                    when (kind) {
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
                            val nodes = requireNotNull(service).boundsTree()
                            if (nodes.length()==0) fail() else dispatch(e.put("nodes",nodes))
                        }
                        else -> dispatch(e)
                    }
                }.onFailure { fail() }
            },150)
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
                    JSONObject().put("pixels",pixels).put("png",Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP)).toString()
                }
                main.post {
                    busy = false
                    if (current !== this || output.isFailure) {
                        owned.recycle()
                        if (current === this) fail()
                    } else {
                        preview?.recycle()
                        preview = owned
                        request.put("value",output.getOrThrow())
                        dispatch(event("cropped"))
                    }
                }
            },"TouchSample").start()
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
            val params = WindowManager.LayoutParams((size.x-100*d).toInt(),(48*d).toInt(),lp.type,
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
        private fun edit(index: Int, initial: Int) {
            removeEditor()
            val input = EditText(context)
            input.setText(initial.toString())
            input.selectAll()
            input.gravity = Gravity.CENTER
            input.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            input.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            val count = when(kind) { "PinPoint" -> 2; "PinColor" -> 3; else -> 4 }
            val fieldWidth = (lp.width-20*d).toInt()/count
            val params = WindowManager.LayoutParams(fieldWidth,(42*d).toInt(),lp.type,WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT)
            params.x = lp.x+(10*d).toInt()+fieldWidth*index
            params.y = lp.y+(46*d).toInt()
            params.gravity = lp.gravity
            params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            fun commit() {
                if (editor !== input) return
                removeEditor()
                dispatch(event("edit").put("index",index).put("value",input.text.toString().toIntOrNull() ?: 0))
            }
            input.setOnEditorActionListener { _,_,_ -> commit(); true }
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
            if (full) dispatch(event("rotate")) else move()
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
            val input = event("touch").put("a",e.actionMasked).put("rawX",x).put("rawY",y)
                .put("x",if(full)x else e.x.toInt()).put("y",if(full)y else e.y.toInt())
            if (full && kind=="PinColor") shot?.let {
                input.put("pixel",it.getPixel(x.coerceIn(0,it.width-1),y.coerceIn(0,it.height-1)))
            }
            if (full && kind=="PinTouchPath") {
                val points = JSONArray()
                for (i in 0 until e.pointerCount) {
                    val end = (e.actionMasked==MotionEvent.ACTION_UP || e.actionMasked==MotionEvent.ACTION_POINTER_UP) && e.actionIndex==i
                    points.put(JSONArray().put(e.getPointerId(i)).put(e.getX(i).toInt()+origin[0]).put(e.getY(i).toInt()+origin[1]).put(if(end)1 else 0))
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
            val elapsed = if (playback>0 && bounds!=null) SystemClock.uptimeMillis()-playback else Long.MAX_VALUE
            val animating = elapsed < pts.getJSONArray(pts.length()-1).getLong(0)
            val extent = RectF()
            for (i in 0 until pts.length()) {
                val a = pts.getJSONArray(i)
                val id = a.getInt(1)
                val x = a.getInt(2).toFloat()
                val y = a.getInt(3).toFloat()
                if (i==0) extent.set(x,y,x,y) else extent.union(x,y)
                if (animating && a.getLong(0)>elapsed) continue
                val path = paths.getOrPut(id) { Path().apply { moveTo(x,y) } }
                path.lineTo(x,y)
                if (a.getInt(4)!=0) { all.addPath(path); paths.remove(id) }
            }
            paths.values.forEach { all.addPath(it) }
            if (bounds!=null) {
                val source = extent
                source.inset(-1f,-1f)
                val target = RectF(bounds.getInt(0).toFloat(),bounds.getInt(1).toFloat(),bounds.getInt(2).toFloat(),bounds.getInt(3).toFloat())
                val transform = Matrix()
                transform.setRectToRect(source,target,Matrix.ScaleToFit.CENTER)
                all.transform(transform)
            }
            p.color=color(data.getInt(2))
            p.style=Paint.Style.STROKE
            p.strokeWidth=3*d
            p.strokeCap=Paint.Cap.ROUND
            canvas.drawPath(all,p)
            // 只绘制浮窗内的轨迹，不分发触摸事件。
            if (animating) postInvalidateOnAnimation() else playback=0L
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
            for (i in 0 until items.length()) {
                val a=items.getJSONArray(i)
                fun f(index: Int)=a.getInt(index).toFloat()
                if (a.getString(0)=="path") { drawPath(canvas,a); continue }
                val x=f(1)
                val y=f(2)
                p.style=Paint.Style.FILL
                p.strokeWidth=d
                when (a.getString(0)) {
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
                    "image"->preview?.let {
                        val matrix=Matrix()
                        matrix.setRectToRect(RectF(0f,0f,it.width.toFloat(),it.height.toFloat()),RectF(x,y,f(3),f(4)),Matrix.ScaleToFit.CENTER)
                        canvas.drawBitmap(it,matrix,null)
                    }
                }
            }
        }
    }
}
