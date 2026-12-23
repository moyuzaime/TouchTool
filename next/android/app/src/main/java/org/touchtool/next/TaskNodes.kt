@file:Suppress("DEPRECATION")

package org.touchtool.next

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.*
import android.util.Xml
import android.view.accessibility.AccessibilityNodeInfo as Info
import android.view.accessibility.AccessibilityWindowInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.StringWriter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** 运行期只在指定屏活动应用中查找，句柄与运行号、屏幕、窗口、节点身份同时绑定。 */
internal object TaskNodes {
    private data class Ref(val display:Int,val window:Int,val path:String,val pkg:String)
    private val refs=mutableMapOf<Long,MutableMap<String,Ref>>()
    @Synchronized fun clear(id:Long){refs.remove(id)}
    @Synchronized private fun bind(id:Long,ref:Ref):String{
        if(!TaskRunner.valid(id))return ""
        val map=refs.getOrPut(id){linkedMapOf()}
        val key="node:$id:${ref.display}:${ref.window}:${ref.path.hashCode()}"
        if(map[key]!=null && map[key]!=ref)return ""
        if(map.size<8192 || map.containsKey(key)){map[key]=ref;return key}
        return ""
    }
    @Synchronized private fun resolve(id:Long,key:String)=refs[id]?.get(key)

    private fun sensitive(n:Info)=n.isPassword || (n.inputType and 0xfff) in intArrayOf(0x81,0x91,0xe1,0x12) ||
        Build.VERSION.SDK_INT>=34 && n.isAccessibilityDataSensitive

    private class Tree(val service:ScreenSampleService,val display:Int,val id:Long):AutoCloseable {
        val nodes=linkedMapOf<TaskNode,Info>()
        val rows get()=nodes.keys.toList()
        fun active()=TaskRunner.valid(id) && service===ScreenSampleService.active
        private fun visit(n:Info,parent:TaskNode?,index:Int,inherited:String){
            if(!active() || sensitive(n) || nodes.size>=4096 || (parent?.depth ?: -1)>=96 ||
                (n.packageName?.toString() ?: inherited)!=inherited){
                if(Build.VERSION.SDK_INT<33)n.recycle()
                return
            }
            val b=Rect().also{n.getBoundsInScreen(it)}
            val flags=buildSet{
                if(n.isEnabled)add("enabled")
                if(n.isVisibleToUser)add("visible")
                if(n.isClickable)add("clickable")
                if(n.isLongClickable)add("long_clickable")
                if(n.isEditable)add("editable")
                if(n.isFocusable)add("focusable")
                if(n.isFocused)add("focused")
                if(n.isSelected)add("selected")
                if(n.isCheckable)add("checkable")
                if(n.isChecked)add("checked")
                if(n.isScrollable)add("scrollable")
            }
            val row=TaskNode(parent,index,intArrayOf(b.left,b.top,b.right,b.bottom),n.className?.toString().orEmpty(),
                n.viewIdResourceName.orEmpty(),n.text?.take(4096)?.toString().orEmpty(),
                n.contentDescription?.take(4096)?.toString().orEmpty(),flags)
            nodes[row]=n
            for(i in 0 until n.childCount){
                if(nodes.size>=4096 || !active())break
                n.getChild(i)?.let{visit(it,row,i+1,inherited)}
            }
        }

        // 副屏不可用时禁止回退到主屏。排除密码、无障碍敏感数据及其它应用的后台窗口。
        fun load(){
            if(!active())return
            val windows=when {
                Build.VERSION.SDK_INT>=30 -> service.windowsOnAllDisplays[display].orEmpty()
                display==0 -> service.windows
                else -> return
            }
            try{
                val foreground=windows.firstOrNull{it.type==AccessibilityWindowInfo.TYPE_APPLICATION && (it.isActive || it.isFocused)}
                val root=foreground?.root ?: if(display==0 && windows.isEmpty())service.rootInActiveWindow else null
                if(root==null)return
                val owner=root.packageName?.toString() ?: return
                visit(root,null,0,owner)
                var rootIndex=1
                for(win in windows){
                    if(win==foreground || win.type!=AccessibilityWindowInfo.TYPE_APPLICATION)continue
                    win.root?.let{if(it.packageName?.toString()==owner)visit(it,null,rootIndex++,owner)else if(Build.VERSION.SDK_INT<33)it.recycle()}
                }
            }finally{if(Build.VERSION.SDK_INT<33)windows.forEach{it.recycle()}}
        }
        override fun close(){if(Build.VERSION.SDK_INT<33)nodes.values.forEach{it.recycle()};nodes.clear()}
        fun token(n:TaskNode?):String {
            val i=nodes[n] ?: return ""
            return bind(id,Ref(display,i.windowId,requireNotNull(n).path(),i.packageName?.toString().orEmpty()))
        }
        fun tokens(list:List<TaskNode>)=JSONArray(list.map{token(it)}).toString()
        fun lookup(s:String):TaskNode?{
            val ref=resolve(id,s) ?: return null
            if(display!=ref.display)return null
            return nodes.entries.firstOrNull{(n,i)->i.windowId==ref.window && i.packageName?.toString()==ref.pkg && n.path()==ref.path}?.key
        }
        fun valid(n:TaskNode?):Info?=nodes[n]?.takeIf { active() && it.refresh() && !sensitive(it) }
        fun fingerprint()=nodes.keys.fold(1){v,n->31*v+listOf(n.text,n.desc,n.resource,n.area,n.clazz).hashCode()}
        fun info(n:TaskNode,width:Int):JSONObject{
            val i=nodes.getValue(n)
            return JSONObject().put("类名",n.clazz).put("控件ID",n.resource).put("文本",n.text).put("描述",n.desc)
                .put("区域",width.toString()+n.area).put("是否可用",n.usable).put("是否可见",i.isVisibleToUser)
                .put("控件身份",n.path()).put("包名",i.packageName?.toString().orEmpty()).put("可长按",i.isLongClickable)
                .put("可滚动",i.isScrollable).put("可获得焦点",i.isFocusable).put("可编辑",i.isEditable)
                .put("已选中",i.isSelected).put("已勾选",i.isChecked).put("已聚焦",i.isFocused).put("是否启用",i.isEnabled)
                .put("提示文本",if(Build.VERSION.SDK_INT>=26)i.hintText?.toString().orEmpty() else "")
                .put("层级深度",n.depth).put("支持操作数",i.actionList.size).put("窗口ID",i.windowId)
                .put("输入类型",i.inputType).put("同级序号",n.index).put("子节点数",n.children.size)
        }
        fun xml():String{
            val root=nodes.keys.firstOrNull() ?: return ""
            val writer=StringWriter()
            val xml=Xml.newSerializer()
            xml.setOutput(writer)
            xml.startDocument("UTF-8",null)
            xml.startTag(null,"hierarchy")
            fun visit(n:TaskNode){
                val name=n.clazz.ifEmpty{"node"}.replace(Regex("[^A-Za-z0-9_.-]"),"_").let{if(it.first().isLetter()||it.first()=='_')it else "n$it"}
                xml.startTag(null,name)
                fun attr(key:String,v:String){if(v.isNotEmpty())xml.attribute(null,key,v)}
                attr("index",(n.index-1).coerceAtLeast(0).toString());attr("text",n.text);attr("resource-id",n.resource)
                attr("class",n.clazz);attr("package",nodes[n]?.packageName?.toString().orEmpty());attr("content-desc",n.desc)
                for(k in listOf("checkable","checked","clickable","enabled","focusable","focused","scrollable","long_clickable","password","selected"))
                    attr(k.replace('_','-'),(k in n.flags).toString())
                val b=n.box
                attr("bounds","[${b[0]},${b[1]}][${b[2]},${b[3]}]")
                n.children.forEach{visit(it)}
                xml.endTag(null,name)
            }
            visit(root);xml.endTag(null,"hierarchy");xml.endDocument()
            return writer.toString()
        }
    }

    private fun delay(id:Long,ms:Long):Boolean{
        val end=SystemClock.elapsedRealtime()+ms
        while(TaskRunner.valid(id)){
            val left=end-SystemClock.elapsedRealtime()
            if(left<=0)return true
            Thread.sleep(minOf(left,50))
        }
        return false
    }

    // 手势只投递到本任务的显示屏，并等待系统完成/取消回调。
    private fun gesture(tree:Tree,size:Point,x:Int,y:Int,endY:Int,duration:Long):Boolean{
        if(!tree.active() || x !in 0 until size.x || y !in 0 until size.y || endY !in 0 until size.y)return false
        if(duration !in 1..GestureDescription.getMaxGestureDuration())return false
        val builder=GestureDescription.Builder()
        if(Build.VERSION.SDK_INT>=30)builder.setDisplayId(tree.display) else if(tree.display!=0)return false
        val path=Path().apply{moveTo(x.toFloat(),y.toFloat());if(y!=endY)lineTo(x.toFloat(),endY.toFloat())}
        builder.addStroke(GestureDescription.StrokeDescription(path,0,duration))
        var success=false
        val latch=CountDownLatch(1)
        if(!tree.service.dispatchGesture(builder.build(),object:AccessibilityService.GestureResultCallback(){
            override fun onCompleted(g:GestureDescription){success=true;latch.countDown()}
            override fun onCancelled(g:GestureDescription){latch.countDown()}
        },Handler(Looper.getMainLooper())))return false
        val end=SystemClock.elapsedRealtime()+duration+1000
        while(tree.active() && SystemClock.elapsedRealtime()<end)if(latch.await(50,TimeUnit.MILLISECONDS))return success
        return false
    }

    private fun scroll(tree:Tree,size:Point,container:String,forward:Boolean):Boolean{
        val selected=if(container.isEmpty())tree.nodes.keys.firstOrNull{"scrollable" in it.flags} else tree.lookup(container) ?: return false
        val node=tree.valid(selected)
        if(node!=null && node.performAction(if(forward)Info.ACTION_SCROLL_FORWARD else Info.ACTION_SCROLL_BACKWARD))return true
        if(tree.nodes.isEmpty() || container.isNotEmpty() && node==null)return false
        val top=size.y/4
        val bottom=size.y*3/4
        return gesture(tree,size,size.x/2,if(forward)bottom else top,if(forward)top else bottom,350)
    }

    private fun result(ok:Boolean)=JSONObject().put("branch",if(ok)0 else 1)

    // 取样等待不占 UI 线程。任务被中止时只撤掉由本运行创建的浮窗。
    private fun pick(service:ScreenSampleService,kind:String,id:Long,display:android.view.Display):JSONObject {
        val latch=CountDownLatch(1)
        val main=Handler(Looper.getMainLooper())
        var response=""
        val type=if(kind=="PICK_AREA")"PinArea" else "PinNodePathString"
        main.post{ScreenPickerBridge.runtime(service,type,id,display){response=it;latch.countDown()}}
        try{
            while(TaskRunner.valid(id) && service===ScreenSampleService.active){
                if(!latch.await(50,TimeUnit.MILLISECONDS))continue
                val data=runCatching { JSONObject(response) }.getOrNull() ?: return result(false)
                if(data.optString("op")!="save" || !TaskRunner.valid(id))return result(false)
                val value=data.optString("value")
                if(kind=="PICK_AREA")return result(value.isNotBlank()).put("区域",value)
                Tree(service,display.displayId,id).use{t->
                    t.load()
                    val hit=t.nodes.entries.firstOrNull{(row,info)->info.windowId==data.optInt("window",-1) &&
                        info.packageName?.toString()==data.optString("package") && row.path()==value}?.key ?: return result(false)
                    return result(true).put("控件",t.token(hit))
                }
            }
            return result(false)
        }finally{
            if(latch.count>0)main.post{ScreenPickerBridge.cancelRuntime(id)}
        }
    }

    fun run(context:Context,kind:String,args:JSONArray,params:JSONObject,displayId:Int,id:Long):JSONObject{
        val service=ScreenSampleService.active ?: return result(false)
        val display=context.getSystemService(DisplayManager::class.java).getDisplay(displayId) ?: return result(false)
        if(!TaskRunner.valid(id))return result(false)
        if(kind=="PICK_AREA" || kind=="PICK_NODE")return pick(service,kind,id,display)
        if(kind=="MARK_AREA"){
            TaskMark.show(service,display,TaskNode.tuple(args.optString(0)))
            return result(true)
        }
        val size=Point().also{display.getRealSize(it)}
        val p=params.keys().asSequence().associateWith{params.optString(it,"")}
        fun v(i:Int)=args.optString(i,"")
        fun n(k:String,d:Int)=p[k]?.toIntOrNull() ?: d
        val wait=kind=="WAIT_NODE"
        val mode=if(wait)"组合条件" else p["方式"].orEmpty()
        val timeout=when(kind){"WAIT_NODE"->n("超时（秒）",10)*1000L;"FIND_NODE"->n("超时(ms)",3000).toLong();else->0L}
        val interval=if(wait)n("检查间隔（毫秒）",300) else n("检查间隔(ms)",100)
        // 编辑器序列化为 [类型下标, 参数]，同一类型可重复出现并全部参与 AND。
        val filters=runCatching {
            val names=listOf("text","desc","id","class","area","clickable","long_clickable","editable","enabled",
                "visible","focused","selected","checkable","checked")
            val list=JSONArray(p["附加条件（类型=参数）"].orEmpty().ifBlank{"[]"})
            List(list.length()){index->
                val row=list.getJSONArray(index)
                names[row.getInt(0)] to row.getString(1)
            }
        }.getOrElse { return result(false) }
        val deadline=SystemClock.elapsedRealtime()+timeout
        var previous:Int?=null
        var scrolled=0
        val count=n("滚动次数（0 为滚到底）",0)
        while(TaskRunner.valid(id) && service===ScreenSampleService.active){
            var pause=interval.coerceAtLeast(50).toLong()
            Tree(service,displayId,id).use{t->
                t.load()
                if(!t.active())return result(false)
                val rows=t.rows
                val active=rows.takeWhile{it===rows.first() || it.parent!=null}
                when(kind){
                    "GET_WINDOWS"->return result(true).put("控件列表",t.tokens(rows.filter{it.parent==null}))
                    "EXPORT_UI_TREE"->return result(true).put("UI 树 XML",t.xml())
                    "GET_VIEW_TEXT"->{
                        val item=TaskNode.search(active,"ID",mapOf("控件ID" to v(0))).firstOrNull()
                        return result(true).put("控件文本",item?.text?.ifEmpty{item.desc}.orEmpty())
                    }
                    "CHECK_NODE_VALID"->return result(true).put("结果",t.valid(t.lookup(v(0)))!=null)
                    "GET_NODE_INFO"->return t.lookup(v(0))?.let{t.info(it,size.x)} ?: result(false)
                    "GET_NODE_CHILDREN"->return result(true).put("控件列表",t.tokens(t.lookup(v(0))?.descendants(v(1)=="true").orEmpty()))
                    "GET_NODE_PARENT"->return result(true).put("控件",t.token(t.lookup(v(0))?.parent))
                    "EDITTEXT_INPUT","EDITTEXT_PASTE"->{
                        val target=if(v(0).isBlank())rows.firstOrNull{it.clazz=="android.widget.EditText"} else t.lookup(v(0))
                        val info=t.valid(target) ?: return result(false)
                        if(!info.isEnabled || !info.isFocusable || !info.isEditable)return result(false)
                        info.performAction(Info.ACTION_FOCUS)
                        val paste=kind=="EDITTEXT_PASTE"
                        val text=if(!paste && v(2)=="true")info.text?.toString().orEmpty()+v(1) else v(1)
                        var ok=if(paste) info.performAction(Info.ACTION_PASTE) else info.performAction(Info.ACTION_SET_TEXT,Bundle().apply{
                            putCharSequence(Info.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text)
                        })
                        if(ok && !paste && v(4)=="true")ok=delay(id,100) && t.valid(target)?.text?.toString().orEmpty()==text
                        if(ok && v(if(paste)1 else 3)=="true" && Build.VERSION.SDK_INT>=30)t.valid(target)?.performAction(Info.AccessibilityAction.ACTION_IME_ENTER.id)
                        return result(ok)
                    }
                    "NODE_TOUCH","TOUCH_NODE_FIND"->{
                        val find=kind=="TOUCH_NODE_FIND"
                        val long=v(if(find)4 else 1)=="true"
                        if(find && v(0)=="坐标"){
                            val a=TaskNode.tuple(v(3))
                            return result(a.size==2 && gesture(t,size,a[0],a[1],a[1],if(long)1000 else 50))
                        }
                        val target=if(!find)t.lookup(v(0)) else {
                            val method=when(v(0)){"文本包含"->"文本";"ViewId"->"ID";else->v(0)}
                            TaskNode.search(active,method,mapOf(method to if(method=="ID")v(2) else v(1),"控件ID" to v(2))).firstOrNull()
                        } ?: return result(false)
                        target ?: return result(false)
                        val hit=if(!find && v(2)=="true")target else target.parents().firstOrNull{it.usable} ?: target
                        val node=t.valid(hit) ?: return result(false)
                        if(long && !find){
                            val range=TaskNode.tuple(v(3))
                            val a=range.firstOrNull() ?: 0
                            val b=range.lastOrNull() ?: a
                            val duration=Random.nextLong(minOf(a,b).toLong(),maxOf(a,b)+1L)
                            if(duration>0){
                                val rect=Rect().also{node.getBoundsInScreen(it)}
                                return result(gesture(t,size,rect.centerX(),rect.centerY(),rect.centerY(),duration))
                            }
                        }
                        return result(node.performAction(if(long)Info.ACTION_LONG_CLICK else Info.ACTION_CLICK))
                    }
                    "SCROLL_CONTAINER"->{
                        val hash=t.fingerprint()
                        if(scrolled>=(if(count>0)count else 30) || count<=0 && previous==hash ||
                            !scroll(t,size,v(0),v(1)!="向上"))return result(true).put("已滚动",scrolled>0)
                        previous=hash
                        scrolled++
                        pause=n("间隔（毫秒）",400).coerceAtLeast(50).toLong()
                    }
                    "FIND_NODE","IS_NODE_EXIST","WAIT_NODE"->{
                        val all=mode in setOf("身份","正则路径","组合条件")
                        val found=TaskNode.search(if(all)rows else active,mode,p,filters)
                        val hash=if(wait)t.fingerprint() else 0
                        val ok=when(p["等待模式"]){
                            "消失"->found.isEmpty()
                            "界面稳定"->previous==hash
                            else->found.isNotEmpty() && t.valid(found.first())!=null
                        }
                        previous=hash
                        if(ok || kind=="IS_NODE_EXIST" || SystemClock.elapsedRealtime()>=deadline){
                            val node=if(ok && (!wait || p["等待模式"]=="出现"))found.firstOrNull() else null
                            val answer=result(ok).put("控件",t.token(node))
                            if(wait)return answer.put("已达成",ok)
                            return answer.put("结果",ok).put("控件列表",t.tokens(if(ok)found else emptyList()))
                        }
                        if(mode=="组合条件" && p["先滚动查找"]=="true" && scrolled<n("最多滚动次数",10).coerceAtLeast(1)){
                            scrolled++
                            if(scroll(t,size,"",p["滚动方向"]!="向上"))pause=400
                        }
                    }
                    else->return result(false)
                }
            }
            if(!delay(id,if(kind=="SCROLL_CONTAINER")pause else minOf(pause,(deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0))))break
        }
        return result(false)
    }
}
