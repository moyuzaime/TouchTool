package org.touchtool.next

import android.app.Activity
import android.content.*
import android.view.*
import android.widget.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject

/** 使用 test 的全屏布局，编辑中的结构和文本仅在按保存后交给 Rust 校验。 */
internal object TaskCode {
    fun show(host:Activity) {
        val source=Bridge.task(3)
        if(source.isEmpty())return
        Editor(ContextThemeWrapper(host,R.style.TaskCodeTheme), source,Bridge.task(5),false).open {
            val error=Bridge.task(4,it)
            require(error.isEmpty()){error}
            TaskTriggers.refresh()
            RustView.refreshAll()
        }
    }

    private class Editor(val context:Context,source:String,val focus:String,val child:Boolean) {
        val root=LayoutInflater.from(context).inflate(R.layout.dialog_task_code,null)
        val box=root.findViewById<EditText>(R.id.codeEdit).apply { setText(source) }
        val error=root.findViewById<TextView>(R.id.codeError)
        val clipboard=context.getSystemService(ClipboardManager::class.java)
        val text get()=box.text.toString()
        fun say(s:String)=Toast.makeText(context,s,Toast.LENGTH_SHORT).show()
        fun click(id:Int,body:()->Unit)=root.findViewById<View>(id).setOnClickListener { checked(body) }
        fun checked(body:()->Unit){
            error.visibility=View.GONE
            runCatching(body).onFailure {
                error.text=context.getString(R.string.task_code_failed,it.message)
                error.visibility=View.VISIBLE
            }
        }
        fun choose(title:String,items:List<String>,done:(Int)->Unit){
            MaterialAlertDialogBuilder(context).setTitle(title).setItems(items.toTypedArray()){_,n->checked{done(n)}}
                .setNegativeButton("取消",null).show()
        }
        fun input(title:String,value:String="",done:(String)->Unit){
            val edit=EditText(context).apply{setText(value);setSelection(length())}
            MaterialAlertDialogBuilder(context).setTitle(title).setView(edit)
                .setPositiveButton("确定"){_,_->checked{done(edit.text.toString())}}.setNegativeButton("取消",null).show()
        }
        fun write(doc:JSONObject){box.setText(doc.toString(2))}
        fun JSONArray.rows()=List(length()){getJSONObject(it)}
        fun JSONObject.array(key:String)=optJSONArray(key)?:JSONArray().also{put(key,it)}
        // 字符串内的大括号和连线中的 id 都不能参与卡片定位。
        fun cards():List<Triple<Int,Int,String>> {
            val s=text
            val open=ArrayList<Int>()
            val ranges=ArrayList<Triple<Int,Int,String>>()
            var quoted=false
            var escaped=false
            for((n,c) in s.withIndex()){
                if(escaped){escaped=false;continue}
                if(quoted&&c=='\\'){escaped=true;continue}
                if(c=='"'){quoted=!quoted;continue}
                if(quoted)continue
                if(c=='{')open.add(n)
                if(c=='}'&&open.isNotEmpty()){
                    val start=open.removeAt(open.lastIndex)
                    val head=s.substring(start,minOf(start+180,n+1))
                    val id=Regex("""^\{\s*"id"\s*:\s*"(\d+)"\s*,\s*"type"\s*:""").find(head)?.groupValues?.get(1)
                    if(id!=null)ranges.add(Triple(start,n+1,id))
                }
            }
            return ranges
        }
        fun select(start:Int,end:Int=start){
            box.requestFocus()
            box.setSelection(start,end)
            box.post { box.layout?.let { box.scrollTo(0,it.getLineTop(it.getLineForOffset(start))) } }
        }
        fun locate(id:String){cards().find{it.third==id}?.let{select(it.first)}?:say("没有匹配的动作")}
        fun actionList(doc:JSONObject,locateOnly:Boolean){
            val items=doc.array("actions")
            val list=items.rows()
            if(list.isEmpty()){say("没有匹配的动作");return}
            val names=list.mapIndexed{i,o->"${i+1}. ${o.optString("title",o.optString("type"))}"}
            choose("动作列表",names){i->
                val card=list[i]
                val id=card.getString("id")
                if(locateOnly){locate(id);return@choose}
                choose(names[i],listOf("定位到代码","上移","下移","删除动作")){op->
                    when(op){
                        0->locate(id)
                        1,2->{
                            val other=list.getOrNull(if(op==1)i-1 else i+1)
                            if(other==null)say(if(op==1)"已在最前，无法上移" else "已在最后，无法下移")
                            else{
                                val pos=card.get("pos")
                                card.put("pos",other.get("pos"));other.put("pos",pos)
                                items.put(i,other);items.put(if(op==1)i-1 else i+1,card)
                                write(doc)
                            }
                        }
                        else->{
                            items.remove(i)
                            for(a in items.rows())for(p in a.array("pins").rows()){
                                val links=p.optJSONObject("links")?:continue
                                for(k in links.keys().asSequence().toList())if(k==id||links.optString(k)==id||k.startsWith("$id:"))links.remove(k)
                            }
                            write(doc)
                        }
                    }
                }
            }
        }
        fun insert(doc:JSONObject){
            val actions=doc.array("actions")
            val list=actions.rows()
            val next=(list.maxOfOrNull{it.getInt("id")}?:-1)+1
            val templates=JSONArray(Bridge.task(9,next.toString())).rows()
            input("搜索动作"){q->
                val filtered=templates.filter{it.optString("title").contains(q,true)||it.optString("type").contains(q,true)}
                if(filtered.isEmpty())say("没有匹配的动作")
                else choose("插入动作",filtered.map{it.optString("title")}){n->
                    val a=filtered[n]
                    a.getJSONObject("pos").put("y",(list.maxOfOrNull{it.getJSONObject("pos").getInt("y")}?:-36)+36)
                    actions.put(a);write(doc);locate(a.getString("id"))
                }
            }
        }
        fun objects(doc:JSONObject,variable:Boolean){
            val array=doc.array(if(variable)"variables" else "tasks")
            val name=if(variable)"变量" else "子任务"
            val list=array.rows()
            val types="文本 铃声 文件内容 单行文本 控件身份 控件路径 单选 数值 日期 时间 条件 数值区域 位置 区域 手势 控件 图片 颜色 应用或界面 应用列表".split(" ")
            fun change(item:JSONObject,new:Boolean){
                fun commit(){
                    if(new)array.put(item)
                    write(doc)
                }
                if(variable)choose("类型",listOf("单独","列表","字典")){form->
                    item.put("form",form)
                    fun value(){choose("值类型",types){item.put(if(form==0)"key" else "value",it);commit()}}
                    if(form==2)choose("键类型",types){item.put("key",it);value()} else value()
                } else if(new)commit() else Editor(context,item.toString(2),"",true).open{
                    val o=JSONObject(it)
                    require(o.getString("id")==item.getString("id")){"子任务编号不一致"}
                    array.put(list.indexOf(item),o);write(doc)
                }
            }
            choose(name,listOf("新建$name…")+list.map{it.optString("title")}){n->
                if(n==0)input(name,name){title->
                    val item=JSONObject().put("id",System.currentTimeMillis().toString()).put("title",title.ifBlank{name})
                    if(!variable)item.put("actions",JSONArray())
                    change(item,true)
                }else{
                    val item=list[n-1]
                    choose(item.optString("title"),if(variable)listOf("编辑变量类型","删除") else listOf("编辑子任务代码","重命名","删除")){op->
                        if(op==0)change(item,false)
                        else if(variable||op==2){array.remove(n-1);write(doc)}
                        else input("重命名",item.optString("title")){item.put("title",it);write(doc)}
                    }
                }
            }
        }
        fun open(save:(String)->Unit){
            root.findViewById<TextView>(R.id.codeTitle).setText(if(child)R.string.task_code_subtask_code else R.string.task_code)
            val dialog=MaterialAlertDialogBuilder(context).setView(root).create()
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.show()
            dialog.window?.apply{setBackgroundDrawableResource(android.R.color.transparent);setLayout(-1,-1)}
            click(R.id.codeClose){dialog.dismiss()}
            click(R.id.codeSave){save(text);dialog.dismiss()}
            for((id,key) in listOf(R.id.chipTitle to "title",R.id.chipDescription to "description")){
                click(id){val doc=JSONObject(text);input(if(key=="title")"标题" else "描述",doc.optString(key)){doc.put(key,it);write(doc)}}
            }
            click(R.id.chipFlag){
                val d=JSONObject(text)
                val flags=d.optInt("flag")
                val picked=booleanArrayOf(flags and 1!=0)
                MaterialAlertDialogBuilder(context).setTitle("标记").setMultiChoiceItems(arrayOf("记录日志细节"),picked){_,_,v->picked[0]=v}
                    .setPositiveButton("确定"){_,_->d.put("flag",(flags and 1.inv()) or if(picked[0])1 else 0);write(d)}
                    .setNegativeButton("取消",null).show()
            }
            click(R.id.chipTags){
                val d=JSONObject(text)
                val tags=d.array("tags")
                if(tags.length()==0)say(context.getString(R.string.task_code_tags_empty)) else{
                    val names=Array(tags.length()){tags.getString(it)}
                    val picked=BooleanArray(names.size){true}
                    MaterialAlertDialogBuilder(context).setTitle("标签").setMultiChoiceItems(names,picked){_,n,v->picked[n]=v}
                        .setPositiveButton("确定"){_,_->d.put("tags",JSONArray(names.filterIndexed{i,_->picked[i]}));write(d)}
                        .setNegativeButton("取消",null).show()
                }
            }
            click(R.id.chipVariable){objects(JSONObject(text),true)}
            click(R.id.chipSubtask){objects(JSONObject(text),false)}
            click(R.id.chipAction){val d=JSONObject(text);choose("动作",listOf("插入动作…","管理动作…")){if(it==0)insert(d)else actionList(d,false)}}
            click(R.id.chipLocate){actionList(JSONObject(text),true)}
            click(R.id.chipFormat){write(JSONObject(text))}
            click(R.id.chipSearch){input("搜索"){q->
                val n=text.indexOf(q,box.selectionEnd).takeIf{it>=0}?:text.indexOf(q)
                if(n<0)say("没找到匹配内容")else select(n,n+q.length)
            }}
            fun bounds()=minOf(box.selectionStart,box.selectionEnd).coerceAtLeast(0) to maxOf(box.selectionStart,box.selectionEnd).coerceAtLeast(0)
            click(R.id.chipCopy){
                val (i,j)=bounds()
                val value=if(i!=j)text.substring(i,j)else cards().find{i in it.first until it.second}?.let{text.substring(it.first,it.second)}?:text
                if(value.isEmpty())say("没有可复制的内容")else{
                    clipboard.setPrimaryClip(ClipData.newPlainText("任务代码",value))
                    say(context.getString(R.string.task_code_copied,value.length))
                }
            }
            click(R.id.chipPaste){
                val (i,j)=bounds()
                val value=clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)
                if(value.isNullOrEmpty())say("剪贴板为空")else box.text.replace(i,j,value)
            }
            click(R.id.chipDelete){
                val (i,j)=bounds()
                if(i!=j)box.text.delete(i,j)else{
                    val span=cards().find{i in it.first until it.second}
                    if(span==null)say("光标不在卡片代码里，先选中要删除的文本")else{
                        val s=text
                        var l=span.first
                        var r=span.second
                        while(r<s.length&&s[r].isWhitespace())r++
                        if(s.getOrNull(r)==',')r++ else{
                            while(l>0&&s[l-1].isWhitespace())l--
                            if(s.getOrNull(l-1)==',')l--
                        }
                        box.text.delete(l,r)
                    }
                }
            }
            if(focus.isNotEmpty())box.post{locate(focus)}
        }
    }
}