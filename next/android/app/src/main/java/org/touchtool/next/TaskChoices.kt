package org.touchtool.next

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/** 交互卡的系统悬浮窗。调用线程等待结果，主线程只负责窗口生命周期和用户操作。 */
internal object TaskChoices {
    private val main=Handler(Looper.getMainLooper())
    private val sticks=mutableMapOf<String,Panel>()
    private const val MATCH=-1
    private const val WRAP=-2
    internal data class Option(val index:Int,val text:String,val icon:String="")

    // 动态执行出口保留真实索引，普通列表跳过空对象，阻塞式选择按文本返回首个序号。
    internal fun options(kind:String,args:JSONArray,params:JSONObject):List<Option> {
        if(kind=="CHOICE_LOGIC"){
            val rows=params.optJSONArray("_choices")?:return emptyList()
            return (0 until rows.length()).map{index->
                val row=rows.getJSONObject(index)
                Option(row.getInt("branch"),row.optString("title"),row.optString("icon"))
            }
        }
        val objects=runCatching{JSONArray(args.optString(if(kind=="LIST_CHOICE")0 else 1))}.getOrNull()
            ?:return emptyList()
        return (0 until objects.length()).mapNotNull{i->
            if(kind=="LIST_CHOICE"&&objects.isNull(i))null
            else Option(i,if(objects.isNull(i))"" else objects.get(i).toString())
        }
    }
    internal fun selected(kind:String,options:List<Option>,pick:Option?,fallback:Int):JSONObject{
        val result=JSONObject().put("branch",if(pick==null)fallback else 0)
        when(kind){
            "CHOICE_LOGIC"->result.put("branch",pick?.index?:fallback)
            "LIST_CHOICE"->result.put("对象",pick?.text.orEmpty())
            "SELECTION_DIALOG"->result.put("选择结果",pick?.text.orEmpty())
                .put("选择序号",if(pick==null)-1 else options.indexOfFirst{it.text==pick.text})
        }
        return result
    }
    fun run(context:Context,kind:String,args:JSONArray,params:JSONObject,displayId:Int,id:Long):JSONObject {
        check(Looper.myLooper()!=Looper.getMainLooper())
        val done=CountDownLatch(1)
        var panel:Panel?=null
        var output=JSONObject().put("branch",1)
        val choices=if(kind in setOf("CHOICE_LOGIC","LIST_CHOICE","SELECTION_DIALOG"))options(kind,args,params) else emptyList()
        if(kind=="SELECTION_DIALOG"&&choices.isEmpty())return selected(kind,choices,null,1)
        main.post{
            if(!TaskRunner.valid(id)){done.countDown();return@post}
            try{
                if(kind=="CLOSE_STICK"){
                    if(args.optString(1).equals("true",true))sticks.values.toList().forEach{it.close()}
                    else sticks[args.optString(0)]?.close()
                    output=JSONObject().put("branch",0)
                    done.countDown()
                    return@post
                }
                val service=requireNotNull(ScreenSampleService.active)
                val display=requireNotNull(context.getSystemService(DisplayManager::class.java).getDisplay(displayId))
                val host=if(displayId==Display.DEFAULT_DISPLAY)service else service.createDisplayContext(display)
                val shown=Panel(host,kind,args,params,choices){value->output=value;done.countDown()}
                panel=shown
                shown.show()
            }catch(e:Exception){
                panel?.close()
                output=JSONObject().put("error","悬浮窗打开失败（"+e.javaClass.simpleName+"）")
                done.countDown()
            }
        }
        try{
            while(!done.await(100,TimeUnit.MILLISECONDS)){
                if(!TaskRunner.valid(id)||ScreenSampleService.active==null)return JSONObject().put("branch",1)
            }
            return output
        }finally{
            if(kind!="STICK"||!output.has("标志"))main.post{panel?.close()}
        }
    }

    private class Panel(
        val c:Context,val kind:String,val args:JSONArray,val params:JSONObject,
        val choices:List<Option>,val finish:(JSONObject)->Unit
    ){
        private val wm=c.getSystemService(WindowManager::class.java)
        private val metrics=c.resources.displayMetrics
        private val night=c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES
        private val ink=if(night)0xfff2f2f2.toInt() else 0xff1a1a1a.toInt()
        private val container=if(night)0xff323232.toInt() else 0xffececec.toInt()
        private val surface=if(night)0xff1a1a1a.toInt() else 0xfff7f7f7.toInt()
        private val root=LinearLayout(c).apply{orientation=LinearLayout.VERTICAL}
        private val title=text("",12)
        private val config=kind=="INPUT_CONFIG"
        private val sticker=kind=="STICK"
        private val list=kind=="LIST_CHOICE"
        private val tag=UUID.randomUUID().toString()
        private val key=if(list)"list" else if(config)"config" else "choice"
        private val pref=c.getSharedPreferences("choice-location",Context.MODE_PRIVATE)
        private val callback=Handler(Looper.getMainLooper())
        private val lp=WindowManager.LayoutParams(WRAP,WRAP,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or (if(config)0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE),
            PixelFormat.TRANSLUCENT).apply{
            gravity=Gravity.TOP or Gravity.START
            softInputMode=WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }
        private val values=mutableListOf<Pair<String,()->String>>()
        private var closed=false
        private var timer:TextView?=null
        private val caption=if(kind=="SELECTION_DIALOG")args.optString(0) else params.optString("_title")
        private val timeout=when(kind){
            "SELECTION_DIALOG"->args.optLong(2)*1000L
            "INPUT_CONFIG"->params.optLong("自动确认等待(ms)",args.optLong(6))
            "LIST_CHOICE"->args.optLong(1)
            else->args.optLong(0)
        }
        private fun dp(n:Int)=(n*metrics.density).roundToInt()
        private fun shape(color:Int,r:Int)=GradientDrawable().apply{setColor(color);cornerRadius=dp(r).toFloat()}
        private fun text(value:String,size:Int)=TextView(c).apply{
            text=value;textSize=size.toFloat();setTextColor(ink);gravity=Gravity.START or Gravity.CENTER_VERTICAL
        }
        private fun icon(key:String,label:String)=ImageView(c).apply{
            contentDescription=label
            when {
                key.startsWith("photo:")->setImageDrawable(ShortcutBridge.photo(key))
                key.startsWith("app:")->setImageDrawable(AppPickerBridge.icon(key.removePrefix("app:")))
                else->(actionIcons[key]?:Bridge.icons[key])?.let{setImageResource(it);setColorFilter(ink)}
            }
        }
        private fun abort()=selected(kind,choices,null,if(kind=="CHOICE_LOGIC")params.optInt("_default",1) else 1)
        fun close(result:JSONObject?=null){
            if(closed)return
            closed=true
            callback.removeCallbacksAndMessages(null)
            sticks.remove(tag)
            runCatching{wm.removeViewImmediate(root)}
            if(!sticker)finish(result?:abort())
        }
        fun show(){
            root.background=shape(container,16)
            if(sticker)stick() else sheet()
            val maxW=minOf(metrics.widthPixels,if(sticker)metrics.widthPixels*2/3 else dp(if(list||config)320 else 240))
            val maxH=(metrics.heightPixels*0.8f).roundToInt()
            root.minimumWidth=dp(when{sticker->48;list->168;config->320;else->128})
            root.minimumHeight=dp(48)
            root.measure(View.MeasureSpec.makeMeasureSpec(maxW,View.MeasureSpec.AT_MOST),View.MeasureSpec.makeMeasureSpec(maxH,View.MeasureSpec.AT_MOST))
            lp.width=root.measuredWidth.coerceAtMost(maxW)
            lp.height=root.measuredHeight.coerceAtMost(maxH)
            place()
            wm.addView(root,lp)
            if(sticker){
                sticks[tag]=this
                finish(JSONObject().put("标志",tag).put("branch",0))
            } else if(timeout>0)countdown(timeout)
        }
        private fun countdown(left:Long){
            if(closed)return
            if(left<=0){if(config)submit() else close();return}
            if(!list){
                val time=String.format(Locale.ROOT,"%.1fs",(left-100)/1000f)
                if(config)timer?.text=time else title.text="$caption($time)"
            }
            callback.postDelayed({countdown(left-100)},minOf(100L,left))
        }
        private fun sheet(){
            root.setPadding(dp(8),0,dp(8),dp(8))
            val head=LinearLayout(c).apply{gravity=Gravity.CENTER_VERTICAL}
            title.text=caption
            title.maxLines=1
            head.addView(title,LinearLayout.LayoutParams(0,MATCH,1f))
            head.addView(icon("icon_close","关闭").apply{
                setPadding(dp(6),dp(6),dp(6),dp(6));setOnClickListener{close()}
            },dp(36),dp(36))
            drag(head)
            root.addView(head,MATCH,dp(36))
            val box=LinearLayout(c).apply{
                orientation=LinearLayout.VERTICAL
                setPadding(dp(8),dp(8),dp(8),dp(8))
            }
            val scroll=ScrollView(c).apply{
                background=shape(surface,16)
                addView(box,MATCH,WRAP)
            }
            root.addView(scroll,LinearLayout.LayoutParams(MATCH,WRAP,1f))
            if(config){fields(box);return}
            for(choice in choices){
                val row=LinearLayout(c).apply{
                    gravity=Gravity.CENTER_VERTICAL
                    background=shape(container,if(list)8 else 28)
                    minimumHeight=dp(36)
                    setPadding(dp(8),if(list)dp(8) else 0,dp(8),if(list)dp(8) else 0)
                    setOnClickListener{close(selected(kind,choices,choice,1))}
                }
                val image=if(!list)choice.icon else if(Regex("^[a-z]{1,10}://").containsMatchIn(choice.text))"icon_link" else "icon_text_fields"
                if(image.isNotEmpty()){
                    val size=dp(if(list)18 else 24)
                    row.addView(icon(image,""),LinearLayout.LayoutParams(size,size).apply{marginEnd=dp(if(list)8 else 2)})
                }
                row.addView(text(choice.text,if(list)14 else 16).apply{maxLines=3;ellipsize=android.text.TextUtils.TruncateAt.END},
                    LinearLayout.LayoutParams(WRAP,WRAP,1f))
                box.addView(row,LinearLayout.LayoutParams(MATCH,WRAP).apply{
                    val pad=dp(if(list)0 else 2);setMargins(pad,pad,pad,dp(2))
                })
            }
        }
        private fun fields(box:LinearLayout){
            val fields=params.optJSONArray("_inputs")?:JSONArray()
            for(index in 0 until fields.length()){
                val f=fields.getJSONObject(index)
                val name=f.optString("title")
                val value=f.optString("value")
                val type=f.optString("kind")
                val options=f.optJSONArray("options")
                val row=LinearLayout(c).apply{gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(44)}
                row.addView(text(name,13),LinearLayout.LayoutParams(0,WRAP,1f))
                when{
                    type.startsWith("PinBoolean")->{
                        val control=Switch(c).apply{isChecked=value=="true"}
                        row.addView(control)
                        values.add(name to {control.isChecked.toString()})
                    }
                    options!=null&&options.length()>0->{
                        val strings=(0 until options.length()).map{options.getString(it)}
                        val picker=Spinner(c,Spinner.MODE_DROPDOWN).apply{
                            adapter=ArrayAdapter(c,android.R.layout.simple_spinner_dropdown_item,strings)
                            setSelection(strings.indexOf(value).coerceAtLeast(0))
                        }
                        row.addView(picker,dp(144),WRAP)
                        values.add(name to {picker.selectedItem.toString()})
                    }
                    else->{
                        val edit=EditText(c).apply{
                            if(type.startsWith("PinInteger")||type.startsWith("PinLong")||type.startsWith("PinFloat")||type.startsWith("PinDouble")){
                                inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or
                                    (if(type.startsWith("PinFloat")||type.startsWith("PinDouble"))InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
                            }
                            setText(value);textSize=14f;setTextColor(ink);setSelectAllOnFocus(true)
                            setPadding(dp(12),dp(6),dp(12),dp(6));background=shape(container,14)
                        }
                        row.addView(edit,dp(144),WRAP)
                        values.add(name to {edit.text.toString()})
                    }
                }
                box.addView(row,MATCH,WRAP)
            }
            val buttons=LinearLayout(c).apply{gravity=Gravity.END or Gravity.CENTER_VERTICAL}
            if(timeout>0){
                val cancel=text("",14).apply{
                    gravity=Gravity.CENTER
                    setOnClickListener{callback.removeCallbacksAndMessages(null);visibility=View.GONE}
                }
                timer=cancel
                buttons.addView(cancel,dp(100),dp(40))
            }
            buttons.addView(text("确定",14).apply{
                gravity=Gravity.CENTER;background=shape(ink,20);setTextColor(surface);setOnClickListener{submit()}
            },dp(80),dp(40))
            root.addView(buttons,MATCH,dp(48))
        }
        private fun submit(){
            val reply=JSONObject()
            val rows=JSONArray()
            values.forEach{(name,read)->val value=read();rows.put(value);reply.put(name,value)}
            close(reply.put("_inputs",rows).put("branch",0))
        }
        private fun stick(){
            val box=FrameLayout(c)
            val label=text(args.optString(0),13).apply{
                setPadding(dp(8),dp(8),dp(8),dp(8))
                minimumHeight=dp(48)
            }
            box.addView(label,MATCH,MATCH)
            val controls=LinearLayout(c)
            controls.addView(icon("icon_content_copy","复制").apply{
                setPadding(dp(6),dp(6),dp(6),dp(6))
                setOnClickListener{c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("贴图",label.text))}
            },dp(36),dp(36))
            controls.addView(icon("icon_close","关闭").apply{
                setPadding(dp(6),dp(6),dp(6),dp(6));setOnClickListener{close()}
            },dp(36),dp(36))
            box.addView(controls,FrameLayout.LayoutParams(WRAP,WRAP,Gravity.TOP or Gravity.END))
            var last=0L
            label.setOnClickListener{
                val now=SystemClock.uptimeMillis()
                if(last>0 && now-last<=500){close()}else{
                    last=now
                    callback.postDelayed({controls.visibility=if(controls.visibility==View.VISIBLE)View.INVISIBLE else View.VISIBLE},500)
                }
            }
            val corner=icon("icon_line_curve","调整大小")
            box.addView(corner,FrameLayout.LayoutParams(dp(36),dp(36),Gravity.BOTTOM or Gravity.END))
            drag(corner,true,label);drag(label)
            root.addView(box,WRAP,WRAP)
        }
        private fun place(){
            val remembered=!sticker&&params.optString("位置")!="手动选择"&&params.optString("位置")!="1"
            if(remembered){
                lp.x=(metrics.widthPixels-lp.width)/2+pref.getInt("$key-x",0)
                lp.y=(metrics.heightPixels-lp.height)/2+pref.getInt("$key-y",0)
            }else{
                val names=listOf("左上","上","右上","左","中","右","左下","下","右下")
                fun anchor(name:String):Int{
                    val value=params.optString(name)
                    return value.toIntOrNull()?.coerceIn(0,8)?:names.indexOf(value).coerceAtLeast(0)
                }
                val from=anchor("悬浮窗锚点")
                val to=anchor("屏幕锚点")
                val pos=Regex("-?[0-9]+").findAll(params.optString("窗相对屏位置")).mapNotNull{it.value.toIntOrNull()}.toList().takeLast(2)
                lp.x=metrics.widthPixels*(to%3)/2-lp.width*(from%3)/2+pos.getOrElse(0){0}
                lp.y=metrics.heightPixels*(to/3)/2-lp.height*(from/3)/2+pos.getOrElse(1){0}
            }
            clamp()
        }
        private fun clamp(){
            lp.x=lp.x.coerceIn(0,(metrics.widthPixels-lp.width).coerceAtLeast(0))
            lp.y=lp.y.coerceIn(0,(metrics.heightPixels-lp.height).coerceAtLeast(0))
        }
        @SuppressLint("ClickableViewAccessibility")
        private fun drag(view:View,resize:Boolean=false,label:TextView?=null){
            var sx=0f;var sy=0f;var x=0;var y=0;var w=0;var h=0;var moved=false
            val slop=ViewConfiguration.get(c).scaledTouchSlop
            view.setOnTouchListener{v,event->
                when(event.actionMasked){
                    MotionEvent.ACTION_DOWN->{sx=event.rawX;sy=event.rawY;x=lp.x;y=lp.y;w=lp.width;h=lp.height;moved=false}
                    MotionEvent.ACTION_MOVE->{
                        val dx=event.rawX-sx;val dy=event.rawY-sy
                        if(moved||abs(dx)>slop||abs(dy)>slop){
                            moved=true
                            if(resize){
                                lp.width=(w+dx).roundToInt().coerceAtLeast(dp(48)).coerceAtMost(metrics.widthPixels)
                                lp.height=(h+dy).roundToInt().coerceAtLeast(dp(48)).coerceAtMost((metrics.heightPixels*0.8f).roundToInt())
                                label?.textSize=13f*minOf(lp.width.toFloat()/w,lp.height.toFloat()/h)
                            }else{lp.x=x+dx.roundToInt();lp.y=y+dy.roundToInt()}
                            clamp()
                            runCatching{wm.updateViewLayout(root,lp)}.onFailure{close()}
                        }
                    }
                    MotionEvent.ACTION_UP->if(!moved)v.performClick() else if(!sticker){
                        pref.edit().putInt("$key-x",lp.x-(metrics.widthPixels-lp.width)/2)
                            .putInt("$key-y",lp.y-(metrics.heightPixels-lp.height)/2).apply()
                    }
                }
                true
            }
        }
    }
}
