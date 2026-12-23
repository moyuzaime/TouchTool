package org.touchtool.next

/** 仅解析目标用户、已知显示器上的顶层标准任务；不保留 Activity 标题和内部内容。 */
internal object TaskDisplayWindows {
    data class Window(val display:Int,val task:Int,val pkg:String,val top:Boolean,val freeform:Boolean=false)
    private val displayHeader=Regex("""Display #(\d+) \(activities from top to bottom\):""")
    private val taskHeader=Regex("""\* Task\{[^#]*#(\d+)""")
    private val affinity=Regex("""A=\d+:([^\s}]+)""")
    private val component=Regex("""I=([^\s}/]+)/""")
    private val history=Regex("""\* Hist\s+#\d+: ActivityRecord\{[^}]*? u(\d+) ([\w.]+)/[^}]*? t(\d+)[ }]""")
    private val packageName=Regex("""[a-zA-Z0-9_.]+""")
    fun parse(lines:Sequence<String>,user:Int,host:String,displays:Set<Int>):List<Window>{
        val result=mutableListOf<Window>()
        var display=-1
        var pending:Window?=null
        fun emit(){
            val w=pending?:return
            if(w.task>0&&w.pkg!=host&&w.pkg!="ui.FloatViewActivity"&&packageName.matches(w.pkg))result.add(w)
            pending=null
        }
        var end=false
        for(raw in lines){
            // 继续读完进程管道，避免后续系统输出阻塞。
            if(end)continue
            val line=raw.trim()
            if(line.contains("Display: mDisplayId=")){emit();end=true;continue}
            if(line.startsWith("Display #")){
                emit()
                display=displayHeader.matchEntire(line)?.groupValues?.get(1)?.toIntOrNull()?:-1
            }
            if(display !in displays)continue
            if(line.startsWith("* Task{")){
                emit()
                if(raw.indexOf('*')!=2||!line.contains(" U=$user ")||!line.contains("type=standard ")||line.contains("rootTaskId="))continue
                val id=taskHeader.find(line)?.groupValues?.get(1)?.toIntOrNull()?:continue
                val pkg=(affinity.find(line)?:component.find(line))?.groupValues?.get(1).orEmpty()
                pending=Window(display,id,pkg,line.contains("visible=true"),line.contains("mode=freeform")||line.contains("windowingMode=freeform"))
            }else if(line.startsWith("* Hist")){
                val w=pending?:continue
                val parts=history.find(line)?.groupValues
                if(parts!=null&&parts[1]==user.toString()&&parts[3]==w.task.toString())pending=w.copy(pkg=parts[2])
                emit()
            }
        }
        emit()
        return result
    }
}
