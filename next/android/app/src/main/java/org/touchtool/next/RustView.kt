package org.touchtool.next

import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.os.*
import android.text.*
import android.util.Log
import android.view.*
import android.view.accessibility.*
import android.view.inputmethod.*
import kotlin.math.hypot

/** 单个窗口只持有一个纹理；渲染完成后发布对应的无障碍快照。 */
internal class RustView @JvmOverloads constructor(context:Context,private val role:Int=0) : TextureView(context),TextureView.SurfaceTextureListener {
    companion object {
        private val views = mutableSetOf<RustView>()
        fun refreshAll() = views.toList().forEach { it.refresh() }
    }
    private var id = 0L
    private var pendingShortcut:String?=null
    private var pendingModelManager=false
    // 冷启动时先等 Rust 首帧建立窗口，避免向已释放或未挂载的窗口派发。
    fun openModelManager(){
        pendingShortcut=null
        pendingModelManager=id==0L || backend==0
        if(!pendingModelManager)applyResult(Bridge.action(id,-11))
    }
    // 首帧之后才有根任务和有效窗口，系统入口在此之前先暂存。
    fun openShortcut(payload:String){
        pendingModelManager=false
        if(id==0L || backend==0){pendingShortcut=payload;return}
        applyResult(Bridge.iconResult(id,payload))
    }
    private val pad by lazy { GamepadBridge(this,{id},{refresh()}) }
    override fun dispatchKeyEvent(e:KeyEvent):Boolean{
        if(role==0){
            if(pad.key(e))return true
            TaskTriggers.key(e)
        }
        return super.dispatchKeyEvent(e)
    }
    override fun dispatchGenericMotionEvent(e:MotionEvent)=(role==0 && pad.motion(e)) || super.dispatchGenericMotionEvent(e)
    private lateinit var target:Surface
    private lateinit var render:Handler
    private var drawing=false
    private var again=false
    private var editing=false
    private var editorMode=14
    internal var backend=0
        private set
    private val timer=Runnable { refresh() }
    private val density get()=resources.displayMetrics.density
    private val ime get()=context.getSystemService(InputMethodManager::class.java)
    private val access get()=context.getSystemService(AccessibilityManager::class.java)
    private val semantics=Semantics()
    private val shadow=SpannableStringBuilder()
    init {
        AppPickerBridge.init(context)
        Bridge.resources = context.applicationContext.resources
        isOpaque=role==0
        surfaceTextureListener=this
        isFocusableInTouchMode=true
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_YES
    }
    override fun onSurfaceTextureAvailable(t:SurfaceTexture,w:Int,h:Int){
        target=Surface(t)
        render=Frames.acquire()
        id=Bridge.attach(1,role,display?.displayId?:0)
        check(id!=0L){"Rust 窗口协议版本不匹配"}
        if (role==0) Bridge.action(id,-10,if(ScreenPickerBridge.traceEnabled(context)) 1f else 0f)
        views.add(this)
        refresh()
    }
    override fun onSurfaceTextureSizeChanged(t:SurfaceTexture,w:Int,h:Int) = refresh()
    override fun onSurfaceTextureUpdated(t:SurfaceTexture) {}
    override fun onSurfaceTextureDestroyed(t:SurfaceTexture):Boolean {
        if(role==0)pad.close()
        removeCallbacks(timer)
        removeCallbacks(hold)
        removeCallbacks(follow)
        removeCallbacks(edgeTick)
        views.remove(this)
        Frames.drop(render,id,target,t)
        id=0
        drawing=false
        backend=0
        return false
    }
    override fun onConfigurationChanged(c:Configuration){super.onConfigurationChanged(c);refresh()}
    override fun onWindowVisibilityChanged(visibility:Int){
        super.onWindowVisibilityChanged(visibility)
        if(id!=0L && visibility==VISIBLE)refresh()
    }
    // 同一窗口最多一帧在途，其他请求合并到下一帧。
    fun refresh(){
        val key=id
        if(key==0L || width<=0 || height<=0 || windowVisibility!=VISIBLE)return
        if(drawing){again=true;return}
        removeCallbacks(timer)
        drawing=true
        again=false
        val w=width
        val h=height
        val output=target
        val d=density
        val font=resources.configuration.fontScale
        val night=if(resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)1 else 0
        val accent=if(Build.VERSION.SDK_INT>=31)context.getColor(android.R.color.system_accent1_600) else 0
        val main=handler
        render.post {
            val start=System.nanoTime()
            val path=Bridge.draw(key,output,w,h,d,font,night,accent)
            val cost=(System.nanoTime()-start)/1000
            val snapshot=Bridge.snapshot(key,0)
            main.post frame@{
                if(id!=key)return@frame
                drawing=false
                if (backend!=path || path==0)Log.i("TouchP0","window=$key role=$role path=$path size=${w}x$h drawUs=$cost")
                backend=path
                semantics.update(snapshot,d)
                if(role==0){
                    pad.sync()
                    if(pendingModelManager)openModelManager()
                    pendingShortcut?.let{pendingShortcut=null;applyResult(Bridge.iconResult(id,it))}
                }
                if(again)postOnAnimation { refresh() }
                else if(Bridge.action(0,-7)==1)postDelayed(timer,1000)
            }
        }
    }
    fun applyResult(code:Int){
        if(code==16 || code==110)TaskTriggers.refresh()
        when(code){
            0->return
            101->(context as? MainActivity)?.let { BlueprintCapture.show(it,id) }
            102->(context as? MainActivity)?.let { TaskCode.show(it) }
            103,107->android.widget.Toast.makeText(context,if(code==103)"没有匹配的动作" else "请重新选择运行屏幕",android.widget.Toast.LENGTH_SHORT).show()
            104->TaskDisplays.request(context)
            106->context.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type="text/plain"
                putExtra(android.content.Intent.EXTRA_TEXT,Bridge.snapshot(id,106))
            },null))
            110->TaskStore.checkpoint()
            115->TaskLlmConfig.show(context)
            114->TaskRunner.launch(context.applicationContext,org.json.JSONObject(Bridge.task(21,if(ScreenSampleService.active!=null)"1" else "0")))
            113->TaskLogWindow.show(context){refreshAll()}
            111->TaskRunner.toggle(context.applicationContext)
            112->context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                android.content.ClipData.newPlainText("日志",Bridge.snapshot(id,112)))
            20->{removeCallbacks(follow);postDelayed(follow,300)}
            91->{
                if(editing)applyResult(16)
                (context as? MainActivity)?.requestModels(Bridge.snapshot(id,91))
            }
            92->postDelayed({ refreshAll() },2001)
            93->(context as? MainActivity)?.copyModelText(MODEL_MANAGER_LINK)
            94,95->ScreenPickerBridge.setTrace(context,code==94)
            17->postDelayed({ refreshAll() },1501)
            10,11,12,13->platform(context,code)
            32,33,34->{
                val request=Bridge.snapshot(id,code)
                val activity=context as? MainActivity
                if(activity!=null)activity.pickField(request) else Bridge.fieldResult(request)
            }
            35->{
                val req=org.json.JSONObject(Bridge.snapshot(id,35))
                ScriptPreviewBridge.run(req.toString()){output->
                    req.put("result",output)
                    if(Bridge.fieldResult(req.toString())!=0)refreshAll()
                }
            }
            88,89,90->{
                if(editing)applyResult(16)
                val owner=id
                ShortcutBridge.request(context,code,Bridge.snapshot(owner,code)){json->
                    applyResult(Bridge.iconResult(owner,json))
                }
            }
            31->{
                val owner=id
                ScreenPickerBridge.open(context,Bridge.snapshot(owner,31)){value->
                    if(Bridge.screenResult(owner,value)!=0)refreshAll()
                }
            }
            85->{
                if(editing)applyResult(16)
                val owner=id
                AppPickerBridge.load(context,Bridge.snapshot(owner,85)){json->
                    if(owner==id)applyResult(Bridge.appData(owner,json))
                }
            }
            14,21,22,86,87->{
                editorMode=code
                editing=true
                requestFocus()
                shadow.replace(0,shadow.length,Bridge.snapshot(id,1))
                val selection=Bridge.snapshot(id,2).split(" ").map { it.toInt() }
                Selection.setSelection(shadow,selection[0],selection[1])
                ime.restartInput(this)
                post { ime.showSoftInput(this,InputMethodManager.SHOW_IMPLICIT) }
            }
            15->{
                // CPU 首次锁定后 Surface 仍连接软件生产者。按队列顺序释放旧引用再接入 Vulkan。
                val texture=surfaceTexture?:return
                val old=target
                val oldId=id
                id=Bridge.attach(1,role,display?.displayId?:0)
                drawing=false
                backend=0
                target=Surface(texture)
                render.post{
                    Bridge.release(oldId)
                    old.release()
                }
            }
            16->{
                editing=false
                ime.hideSoftInputFromWindow(windowToken,0)
                ime.restartInput(this)
            }
        }
        refreshAll()
    }
    // 原版长按 300 ms，进入边缘后即使没有新的 MOVE 也继续滚动。
    private val follow=Runnable { applyResult(Bridge.action(id,82)) }
    private val hold=Runnable {
        when(val result=Bridge.action(id,80)){
            18->performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            19->performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            else->applyResult(result)
        }
        refresh()
    }
    private val edgeTick=object:Runnable{
        override fun run(){
            if(id!=0L && Bridge.action(id,81)==1){
                refresh()
                postDelayed(this,16)
            }
        }
    }
    override fun onTouchEvent(e:MotionEvent):Boolean{
        if(id==0L)return false
        val up=e.actionMasked==MotionEvent.ACTION_POINTER_UP
        val indices=(0 until e.pointerCount).filterNot{ up && e.actionIndex==it }
        val i=indices.firstOrNull()?:return true
        val j=indices.getOrElse(1){i}
        val x=(e.getX(i)+e.getX(j))/(2*density)
        val y=(e.getY(i)+e.getY(j))/(2*density)
        val span=hypot(e.getX(i)-e.getX(j),e.getY(i)-e.getY(j))/density
        removeCallbacks(edgeTick)
        if(e.actionMasked!=MotionEvent.ACTION_MOVE) removeCallbacks(hold)
        val result=Bridge.action(id,e.actionMasked,x,y,span)
        if(e.actionMasked==MotionEvent.ACTION_DOWN)postDelayed(hold,300)
        if(e.actionMasked==MotionEvent.ACTION_MOVE && result!=0)postDelayed(edgeTick,16)
        applyResult(result)
        if(e.actionMasked==MotionEvent.ACTION_UP)performClick()
        return true
    }
    override fun performClick():Boolean {super.performClick();return true}
    override fun onCheckIsTextEditor()=editing
    // 输入法代理保留 Android 组合区，Rust 负责正文和字形边界。
    override fun onCreateInputConnection(info:EditorInfo):InputConnection? {
        if(!editing)return null
        info.inputType=when(editorMode){
            86,87->InputType.TYPE_CLASS_TEXT
            21->InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            22->InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL
            else->InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        info.imeOptions=EditorInfo.IME_FLAG_NO_EXTRACT_UI
        if(editorMode!=14)info.imeOptions=info.imeOptions or (if(editorMode==86) EditorInfo.IME_ACTION_SEARCH else EditorInfo.IME_ACTION_DONE)
        info.initialSelStart=Selection.getSelectionStart(shadow)
        info.initialSelEnd=Selection.getSelectionEnd(shadow)
        return object:BaseInputConnection(this,true){
            override fun getEditable():Editable=shadow
            override fun performEditorAction(actionCode:Int):Boolean{
                if(editorMode==86 && actionCode==EditorInfo.IME_ACTION_SEARCH){applyResult(16);return true}
                if(editorMode==14 || actionCode!=EditorInfo.IME_ACTION_DONE)return super.performEditorAction(actionCode)
                applyResult(Bridge.action(id,1056))
                return true
            }
            private fun sync(ok:Boolean):Boolean{
                val cs=getComposingSpanStart(shadow)
                val ce=getComposingSpanEnd(shadow)
                val pair=Bridge.edit(id,shadow.toString(),Selection.getSelectionStart(shadow),Selection.getSelectionEnd(shadow),cs,ce)
                if(pair<0)return false
                val (a,b)=decodeSelection(pair,shadow.length)?:return false
                Selection.setSelection(shadow,a,b)
                ime.updateSelection(this@RustView,a,b,cs,ce)
                refresh()
                return ok
            }
            override fun commitText(t:CharSequence?,pos:Int)=sync(super.commitText(t,pos))
            override fun setComposingText(t:CharSequence?,pos:Int)=sync(super.setComposingText(t,pos))
            override fun setComposingRegion(a:Int,b:Int)=sync(super.setComposingRegion(a,b))
            override fun finishComposingText()=sync(super.finishComposingText())
            override fun setSelection(a:Int,b:Int)=sync(super.setSelection(a,b))
            override fun deleteSurroundingText(before:Int,after:Int):Boolean{
                val cursor=Selection.getSelectionStart(shadow)
                if(before==1 && after==0 && cursor>0 && cursor==Selection.getSelectionEnd(shadow)){
                    val iterator=android.icu.text.BreakIterator.getCharacterInstance()
                    iterator.setText(shadow.toString())
                    return sync(super.deleteSurroundingText(cursor-iterator.preceding(cursor),0))
                }
                return sync(super.deleteSurroundingText(before,after))
            }
            override fun deleteSurroundingTextInCodePoints(before:Int,after:Int)=sync(super.deleteSurroundingTextInCodePoints(before,after))
            override fun performContextMenuAction(cmd:Int):Boolean{
                if(cmd==android.R.id.paste){
                    val clip=context.getSystemService(android.content.ClipboardManager::class.java).primaryClip?:return false
                    return commitText(clip.getItemAt(0).coerceToText(context),1)
                }
                if(cmd==android.R.id.selectAll)return setSelection(0,shadow.length)
                return super.performContextMenuAction(cmd)
            }
            override fun sendKeyEvent(event:KeyEvent):Boolean{
                if(event.keyCode==KeyEvent.KEYCODE_DEL)return event.action!=KeyEvent.ACTION_DOWN||deleteSurroundingText(1,0)
                return super.sendKeyEvent(event)
            }
        }
    }
    private data class Node(val id:Int,val rect:Rect,val title:String,val selected:Boolean)
    private var focusedId=-1
    override fun getAccessibilityNodeProvider():AccessibilityNodeProvider=semantics
    override fun onHoverEvent(e:MotionEvent):Boolean{
        if(!access.isTouchExplorationEnabled)return super.onHoverEvent(e)
        return semantics.hover(e)
    }
    override fun onKeyDown(keyCode:Int,event:KeyEvent):Boolean{
        if(keyCode==KeyEvent.KEYCODE_TAB)return semantics.next(event.isShiftPressed)
        if(keyCode==KeyEvent.KEYCODE_ENTER && focusedId>0){
            applyResult(Bridge.action(id,1000+focusedId));return true
        }
        return super.onKeyDown(keyCode,event)
    }
    // 虚拟节点按 Rust 场景生成，旧代次不参与点击。
    private inner class Semantics:AccessibilityNodeProvider(){
        private var nodes=emptyList<Node>()
        private var hovered=-1
        fun update(snapshot:String,d:Float){
            val list=snapshot.lines().drop(1).map{ line->
                val a=line.split('\t')
                val x=a[1].toFloat()*d
                val y=a[2].toFloat()*d
                Node(a[0].toInt(),Rect(x.toInt(),y.toInt(),(x+a[3].toFloat()*d).toInt(),(y+a[4].toFloat()*d).toInt()),a[6],a[5].toBoolean())
            }
            if(list==nodes)return
            nodes=list
            if(list.none{it.id==focusedId})focusedId=-1
            if(access.isEnabled)sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        }
        private fun emit(n:Int,event:Int){
            if(n<0||!access.isEnabled)return
            val a=AccessibilityEvent.obtain(event)
            a.packageName=context.packageName
            a.setSource(this@RustView,n)
            val node=nodes.find{it.id==n}
            a.contentDescription=node?.title
            a.isChecked=node?.selected==true
            parent?.requestSendAccessibilityEvent(this@RustView,a)
        }
        fun next(reverse:Boolean):Boolean{
            if(nodes.isEmpty())return false
            val index=nodes.indexOfFirst{it.id==focusedId}
            focusedId=nodes[(index+(if(reverse)-1 else 1)+nodes.size)%nodes.size].id
            emit(focusedId,AccessibilityEvent.TYPE_VIEW_FOCUSED)
            return true
        }
        fun hover(e:MotionEvent):Boolean{
            val n=if(e.actionMasked==MotionEvent.ACTION_HOVER_EXIT)-1 else nodes.lastOrNull{it.rect.contains(e.x.toInt(),e.y.toInt())}?.id?:-1
            if(n!=hovered){
                emit(hovered,AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
                emit(n,AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
                hovered=n
            }
            return true
        }
        override fun createAccessibilityNodeInfo(n:Int):AccessibilityNodeInfo?{
            val view=this@RustView
            if(n==HOST_VIEW_ID){
                val root=AccessibilityNodeInfo.obtain(view)
                view.onInitializeAccessibilityNodeInfo(root)
                nodes.forEach{root.addChild(view,it.id)}
                return root
            }
            val node=nodes.find{it.id==n}?:return null
            val pos=IntArray(2)
            getLocationOnScreen(pos)
            return AccessibilityNodeInfo.obtain().apply{
                setSource(view,n);setParent(view)
                packageName=context.packageName
                className=if(n==3)"android.widget.EditText" else "android.widget.Button"
                if((n in 10000 until 0x10000000 && ((n-10000)%64 in 8..11 || (n-10000)%64==16)) || n in 4000..4999){
                    className="android.widget.Switch"
                    isCheckable=true
                    isChecked=node.selected
                }
                isEditable=n==3
                if(n==3)text=Bridge.snapshot(id,1)
                contentDescription=node.title
                isSelected=node.selected
                isVisibleToUser=isShown
                isEnabled=true
                isClickable=true
                isFocusable=true
                isAccessibilityFocused=focusedId==n
                setBoundsInParent(node.rect)
                setBoundsInScreen(Rect(node.rect).apply{offset(pos[0],pos[1])})
                addAction(AccessibilityNodeInfo.ACTION_CLICK)
                addAction(if(focusedId==n)AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS else AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
            }
        }
        override fun performAction(n:Int,action:Int,args:Bundle?):Boolean{
            if(n==HOST_VIEW_ID)return performAccessibilityAction(action,args)
            if(nodes.none{it.id==n})return false
            when(action){
                AccessibilityNodeInfo.ACTION_CLICK->{applyResult(Bridge.action(id,1000+n));emit(n,AccessibilityEvent.TYPE_VIEW_CLICKED)}
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS->{focusedId=n;emit(n,AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)}
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS->{focusedId=-1;emit(n,AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)}
                else->return false
            }
            return true
        }
    }
}
