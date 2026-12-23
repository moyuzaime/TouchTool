package org.touchtool.next

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/** 窗口与输入法由系统管理，日志层级、选择、搜索和绘制指令均由 Rust 维护。 */
internal object TaskLogWindow {
    private var current: LogPanel? = null

    fun show(context: Context, refresh: () -> Unit) {
        current?.dismiss(false)
        val service = ScreenSampleService.active
        val app = context.applicationContext
        val hosts = mutableListOf<Pair<Context, Int>>()
        if (service != null) hosts.add(service to WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        if (Build.VERSION.SDK_INT >= 26 && Settings.canDrawOverlays(app)) {
            hosts.add(app to WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        }
        if (context is Activity) hosts.add(context to WindowManager.LayoutParams.TYPE_APPLICATION_PANEL)
        for ((host,type) in hosts) {
            val panel = LogPanel(host,type,refresh)
            if (panel.attach()) {
                current = panel
                refresh()
                return
            }
        }
        // 系统无法挂载时保留已打开的蓝图内日志面板。
        refresh()
    }

    private class LogPanel(host:Context, type:Int, private val refresh:()->Unit):FrameLayout(host) {
        private val wm = host.getSystemService(WindowManager::class.java)
        private val input = host.getSystemService(InputMethodManager::class.java)
        private val d get() = resources.displayMetrics.density
        private fun dp(n:Int)=(n*d).roundToInt()
        private val params=WindowManager.LayoutParams(dp(320),dp(400),type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply {
            gravity=Gravity.TOP or Gravity.START
            softInputMode=WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            if (host is Activity) token=host.window.decorView.windowToken
        }
        private val brush=Paint(Paint.ANTI_ALIAS_FLAG).apply {textAlign=Paint.Align.CENTER}
        private var scene=JSONObject()
        private var closed=false
        private var folded=false
        private var expandedW=dp(320)
        private var expandedH=dp(400)
        private var editor:EditText?=null
        private val poll=object:Runnable{
            override fun run(){
                if(closed || !isAttachedToWindow)return
                send("poll")
                if(!closed)postDelayed(this,if(folded)500L else 160L)
            }
        }
        private var downX=0f
        private var downY=0f
        private var previousY=0f
        private var startX=0
        private var startY=0
        private var startW=0
        private var startH=0
        private var pressed=-1
        private var drag=false
        private var resize=false
        private var list=false
        private val slop=ViewConfiguration.get(host).scaledTouchSlop

        fun attach():Boolean {
            setWillNotDraw(false)
            val dm=resources.displayMetrics
            params.x=(dm.widthPixels-params.width)/2
            params.y=(dm.heightPixels-params.height)/2
            clamp()
            if(runCatching{wm.addView(this,params)}.isFailure)return false
            send("show")
            postDelayed(poll,160)
            return true
        }
        private fun clamp(){
            val dm=resources.displayMetrics
            val maxH=(dm.heightPixels*0.8f).roundToInt()
            params.width=if(folded)dp(36)else expandedW.coerceAtLeast(dp(168)).coerceAtMost(dm.widthPixels)
            params.height=if(folded)dp(36)else expandedH.coerceAtLeast(dp(168)).coerceAtMost(maxH)
            params.x=params.x.coerceIn(0,(dm.widthPixels-params.width).coerceAtLeast(0))
            params.y=params.y.coerceIn(0,(dm.heightPixels-params.height).coerceAtLeast(0))
        }
        private fun relayout(){
            clamp()
            if(!closed)runCatching{wm.updateViewLayout(this,params)}.onFailure{dismiss()}
        }
        override fun onConfigurationChanged(newConfig:Configuration){
            super.onConfigurationChanged(newConfig)
            if(!closed){relayout();send("draw")}
        }
        fun dismiss(notify:Boolean=true){
            if(closed)return
            closed=true
            removeCallbacks(poll)
            if(current===this)current=null
            if(notify)Bridge.task(20,"""{"op":"close"}""")
            runCatching{wm.removeViewImmediate(this)}
        }
        override fun onDetachedFromWindow(){
            removeCallbacks(poll)
            if(!closed && current===this){
                current=null
                closed=true
                Bridge.task(20,"""{"op":"close"}""")
            }
            super.onDetachedFromWindow()
        }
        private fun send(op:String,extra:JSONObject=JSONObject()){
            if(closed)return
            val dark=resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES
            val event=extra.put("op",op).put("w",params.width/d).put("h",params.height/d)
                .put("dark",dark).put("version",scene.optLong("version",-1))
            val result=Bridge.task(20,event.toString())
            if(result.isEmpty())return
            scene=JSONObject(result)
            if(scene.optBoolean("close")){dismiss(false);return}
            if(scene.optBoolean("folded")!=folded){
                folded=!folded
                relayout()
                send("draw")
                return
            }
            when(scene.optInt("action")){
                14->showEditor()
                106->runCatching{
                    val share=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,scene.optString("text"))
                    context.startActivity(Intent.createChooser(share,null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                112->context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("日志",scene.optString("text")))
                114->{
                    refresh()
                    runCatching{context.startActivity(Intent(context,MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))}
                }
            }
            invalidate()
        }
        private fun hideEditor(){
            val field=editor?:return
            editor=null
            input.hideSoftInputFromWindow(field.windowToken,0)
            removeView(field)
            params.flags=params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            relayout()
        }
        private fun showEditor(){
            hideEditor()
            params.flags=params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            relayout()
            val field=object:androidx.appcompat.widget.AppCompatEditText(context){
                override fun onKeyPreIme(keyCode:Int,event:KeyEvent):Boolean{
                    if(keyCode==KeyEvent.KEYCODE_BACK && event.action==KeyEvent.ACTION_UP){hideEditor();return true}
                    return super.onKeyPreIme(keyCode,event)
                }
            }
            editor=field
            field.apply{
                setSingleLine(true)
                imeOptions=EditorInfo.IME_ACTION_SEARCH
                textSize=14f
                val night=resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES
                setBackgroundColor(if(night)0xff1a1a1a.toInt() else 0xfff7f7f7.toInt())
                setTextColor(if(night)Color.WHITE else Color.BLACK)
                hint="搜索"
                setPadding(dp(4),0,dp(4),0)
                setText(scene.optString("query"))
                setSelection(length())
                setOnEditorActionListener{_,_,_->hideEditor();send("click",JSONObject().put("hit",8305));true}
                addTextChangedListener(object:TextWatcher{
                    override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
                    override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){}
                    override fun afterTextChanged(s:Editable?){if(editor===field)send("edit",JSONObject().put("text",s.toString()))}
                })
            }
            addView(field,LayoutParams((params.width-dp(124)).coerceAtLeast(dp(32)),dp(34),Gravity.START or Gravity.BOTTOM).apply{
                leftMargin=dp(16)
                bottomMargin=dp(37)
            })
            field.requestFocus()
            field.post{if(editor===field)input.showSoftInput(field,InputMethodManager.SHOW_IMPLICIT)}
        }
        private fun nodeAt(x:Float,y:Float):Int{
            val nodes=scene.optJSONArray("nodes")?:return -1
            for(i in nodes.length()-1 downTo 0){
                val row=nodes.getJSONArray(i)
                val l=row.n(1)
                val t=row.n(2)
                if(x>=l&&x<l+row.n(3)&&y>=t&&y<t+row.n(4))return row.getInt(0)
            }
            return -1
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e:MotionEvent):Boolean{
            when(e.actionMasked){
                MotionEvent.ACTION_DOWN->{
                    hideEditor()
                    pressed=nodeAt(e.x,e.y)
                    downX=e.rawX;downY=e.rawY;previousY=downY
                    startX=params.x;startY=params.y;startW=params.width;startH=params.height
                    drag=false
                    resize=!folded&&!scene.optBoolean("tasks")&&e.x>=width-dp(36)&&e.y>=height-dp(36)
                    list=!folded&&(scene.optBoolean("tasks")||e.y>=dp(36)&&e.y<height-dp(72))
                }
                MotionEvent.ACTION_MOVE->{
                    val dx=e.rawX-downX
                    val dy=e.rawY-downY
                    if(!drag && abs(dx)<slop && abs(dy)<slop)return true
                    drag=true
                    if(resize){
                        expandedW=startW+dx.roundToInt()
                        expandedH=startH+dy.roundToInt()
                        relayout()
                        send("draw")
                    }else if(list)send("scroll",JSONObject().put("dy",(e.rawY-previousY)/d))
                    else{params.x=startX+dx.roundToInt();params.y=startY+dy.roundToInt();relayout()}
                    previousY=e.rawY
                }
                MotionEvent.ACTION_UP->if(!drag&&pressed>0&&pressed==nodeAt(e.x,e.y))send("click",JSONObject().put("hit",pressed))
                MotionEvent.ACTION_CANCEL->pressed=-1
            }
            return true
        }
        private fun JSONArray.n(i:Int)=getDouble(i).toFloat()*d
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas)
            val items=scene.optJSONArray("items")?:return
            for(i in 0 until items.length()){
                val item=items.getJSONArray(i)
                val l=item.n(0)
                val t=item.n(1)
                val r=RectF(l,t,l+item.n(2),t+item.n(3))
                if(r.isEmpty)continue
                val size=item.n(6)
                val text=item.getString(7)
                val color=item.getInt(5) or Color.BLACK
                brush.color=color
                if(size==0f)canvas.drawRoundRect(r,item.n(4),item.n(4),brush)
                else if(size<0f){
                    val icon=actionIcons[text]?:Bridge.icons[text]?:continue
                    val drawable=context.getDrawable(icon)?.mutate()?:continue
                    drawable.setTint(color)
                    drawable.setBounds(r.left.toInt(),r.top.toInt(),r.right.toInt(),r.bottom.toInt())
                    drawable.draw(canvas)
                }else{
                    brush.textSize=size
                    val end=brush.breakText(text,true,r.width(),null)
                    canvas.drawText(text,0,end,r.centerX(),r.centerY()-(brush.ascent()+brush.descent())/2,brush)
                }
            }
        }
    }
}
