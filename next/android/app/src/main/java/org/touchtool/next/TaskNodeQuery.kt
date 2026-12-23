package org.touchtool.next

/** 与取样器使用同一身份串和一基子序号。纯树查询不持有服务或设备句柄。 */
internal class TaskNode(
    val parent:TaskNode?, val index:Int, val box:IntArray,
    val clazz:String, val resource:String="", val text:String="", val desc:String="",
    val flags:Set<String> = emptySet()
) {
    val children=ArrayList<TaskNode>()
    val depth:Int=(parent?.depth ?: -1)+1
    val inherited:String=resource.ifEmpty {parent?.inherited.orEmpty()}
    val segment=clazz+(if(inherited.isEmpty())"" else "[id=$inherited]")+"[$index]"
    val area get()=box.joinToString(",","(",")")
    val usable get()="enabled" in flags && flags.any{it in listOf("clickable","long_clickable","editable")}
    init { parent?.children?.add(this) }
    fun parents()=generateSequence(this){it.parent}
    fun path()=parents().map{it.segment}.toList().asReversed().joinToString(10.toChar().toString())
    fun descendants(all:Boolean):List<TaskNode>{
        if(!all)return children
        val list=children.toMutableList()
        var i=0
        while(i<list.size)list.addAll(list[i++].children)
        return list
    }
    private fun intersects(area:IntArray)=area.size!=4 ||
        (box[0]<area[2] && box[1]<area[3] && box[2]>area[0] && box[3]>area[1])

    private fun centered(area:IntArray)=area.size!=4 || area[2]<=area[0] || area[3]<=area[1] ||
        ((box[0]+box[2])/2 in area[0] until area[2] && (box[1]+box[3])/2 in area[1] until area[3])

    companion object {
        fun tuple(value:String)=value.substringAfterLast('(').substringBefore(')').split(',').mapNotNull{it.trim().toIntOrNull()}.toIntArray()
        private fun pattern(value:String):(String)->Boolean{
            if(value.isEmpty())return {true}
            val regex=runCatching{Regex(value)}.getOrNull()
            return {it.isNotEmpty() && (regex?.containsMatchIn(it) ?: it.contains(value))}
        }
        private val states=mapOf("可点击" to "clickable","可长按" to "long_clickable","可编辑" to "editable",
            "可用" to "enabled","可见" to "visible","有焦点" to "focused","已选中" to "selected","可勾选" to "checkable","已勾选" to "checked")

        // 身份先按完整路径找；宽松定位允许索引变化和中间容器变化，保留 id 锚点。
        private fun byIdentity(rows:List<TaskNode>,identity:String,exact:Boolean):List<TaskNode>{
            if(identity.isBlank())return emptyList()
            val path=identity.lines()
            rows.firstOrNull{it.depth==path.lastIndex && it.path()==identity}?.let{return listOf(it)}
            if(exact)return emptyList()
            var best:TaskNode?=null
            var max=0
            for(node in rows){
                var score=0
                var remaining=path.lastIndex
                for(candidate in node.parents()){
                    val part=path[remaining]
                    val id=part.substringAfter("[id=","").substringBefore(']')
                    if(id.isNotEmpty() && id==candidate.inherited)score+=30
                    else if(id.isEmpty() && candidate.clazz==part.substringBefore('['))score+=3
                    else if(candidate===node)break else continue
                    if(candidate.index>1 && part.endsWith("[${candidate.index}]"))score++
                    if(--remaining<0)break
                }
                if(remaining<0 && score>max){max=score;best=node}
            }
            return listOfNotNull(best)
        }

        fun search(rows:List<TaskNode>,mode:String,p:Map<String,String>,filters:List<Pair<String,String>> = emptyList()):List<TaskNode>{
            fun value(k:String)=p[k].orEmpty()
            fun number(k:String,default:Int)=value(k).toIntOrNull() ?: default
            val bounds=tuple(value("区域"))
            if(mode=="身份")return byIdentity(rows,value("身份"),value("精确身份")!="false")
            if(mode=="正则路径"){
                if(value("正则路径").isBlank())return emptyList()
                val path=runCatching{value("正则路径").lines().map{Regex(it)}}.getOrNull() ?: return emptyList()
                return rows.filter{n->n.depth==path.lastIndex && n.parents().all{path[it.depth].containsMatchIn(it.segment)}}
            }
            if(mode=="坐标"){
                val pos=tuple(value("位置"))
                if(pos.size!=2)return emptyList()
                return listOfNotNull(rows.filter{it.usable && pos[0] in it.box[0] until it.box[2] && pos[1] in it.box[1] until it.box[3]}.maxByOrNull{it.depth})
            }
            if(mode!="组合条件"){
                val v=value(if(mode=="ID")"控件ID" else mode)
                val check=pattern(v)
                val order=if(mode in setOf("区域","全部控件","可点击控件","可编辑控件","当前焦点","文本精确"))
                    rows.filter{"visible" in it.flags}.sortedBy { it.depth } else rows
                return order.filter { n->
                    when(mode){
                        "全部控件"->true
                        "可点击控件"->"clickable" in n.flags
                        "可编辑控件"->"editable" in n.flags
                        "当前焦点"->"focused" in n.flags
                        else->n.intersects(bounds) && when(mode){
                            "文本"->v.isNotEmpty() && (check(n.text)||check(n.desc))
                            "文本精确"->n.usable && v.isNotEmpty() && n.text==v
                            "类名"->check(n.clazz)
                            "描述"->check(n.desc)
                            "ID"->v.isNotEmpty() && (n.resource==v || check(n.resource))
                            "区域"->n.usable
                            else->false
                        }
                    }
                }
            }
            val keys=listOf("文本（正则）","描述（正则）","ID（正则）","类名（正则）")
            val expressions=keys.map{pattern(value(it))}
            val flags=states.filterKeys { value("要求的状态").contains(it) }.values
            val low=number("最小深度（-1 不限）",-1)
            val high=number("最大深度（-1 不限）",-1)
            val count=number("最少子控件数",0)
            val limit=number("结果数量上限",200).coerceAtLeast(1)
            val order=if(value("搜索顺序")=="广度优先")rows.sortedBy{it.depth} else rows
            val extras=filters.map { (key,data)->
                val test=pattern(data)
                val condition:(TaskNode)->Boolean={node->when(key){
                    "text"->test(node.text)
                    "id"->test(node.resource)
                    "class"->test(node.clazz)
                    "desc"->test(node.desc)
                    "area"->node.centered(tuple(data))
                    in states.values->key in node.flags
                    else->true
                }}
                condition
            }
            return order.asSequence().filter{n->n.depth>=low && (high<0 || n.depth<=high) && n.children.size>=count &&
                n.centered(bounds) && n.flags.containsAll(flags) && expressions[0](n.text) && expressions[1](n.desc) &&
                expressions[2](n.resource) && expressions[3](n.clazz) && extras.all{it(n)}
            }.take(limit).toList()
        }
    }
}
