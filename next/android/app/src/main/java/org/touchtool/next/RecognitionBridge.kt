package org.touchtool.next

import java.util.function.BooleanSupplier
import java.util.concurrent.atomic.AtomicBoolean
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** 仅对用户发起测试时冻结的一帧执行识别。 */
internal object RecognitionBridge {
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    private external fun search(screen:IntArray,target:IntArray,config:String,cancel:BooleanSupplier?):String

    private external fun nativeTrim()
    external fun cacheMetrics():LongArray
    @Volatile private var used=false

    // 内存压力回调不负责加载原生库。
    fun trim(){if(used)nativeTrim()}

    // 同一行必须匹配同一层，正则从根开始逐层查找。
    internal fun nodes(tree:JSONArray,query:String,regex:Boolean,exact:Boolean,details:JSONArray?=null,indices:JSONArray?=null):JSONArray {
        val hits=JSONArray()
        val lines=query.trimEnd().lines()
        if(query.isBlank() || lines.size>97)return hits
        val patterns=if(regex)lines.map { Regex(it) } else emptyList()
        val paths=ArrayList<List<String>>()
        var best=0
        var candidate:JSONArray?=null
        var bestNode=-1
        // 坐标和属性始终使用相同的命中顺序，避免重叠控件之间错配。
        fun append(box:JSONArray,i:Int):JSONArray {
            indices?.put(i)
            details?.put(tree.getJSONArray(i).optJSONObject(6) ?: JSONObject())
            return hits.put(box)
        }
        for(i in 0 until tree.length()){
            val n=tree.getJSONArray(i)
            val path=paths.getOrNull(n.getInt(4)).orEmpty()+n.getString(5)
            paths.add(path)
            val box=JSONArray(List(4){ n.getInt(it) })
            if(regex){
                if(path.size==patterns.size && patterns.indices.all { patterns[it].containsMatchIn(path[it]) })append(box,i)
                continue
            }
            if(path==lines)return append(box,i)
            if(exact || path.size>31)continue
            var index=path.lastIndex
            var score=0
            var anchor=false
            for(line in lines.asReversed()){
                if(index<0){score=0;break}
                if(line.contains("[id=")){
                    val id="[id="+line.substringAfter("[id=").substringBefore("]")+"]"
                    if(index==path.lastIndex && !path[index].contains(id)){score=0;break}
                    while(index>=0 && !path[index].contains(id))index--
                    if(index<0){score=0;break}
                    anchor=true
                    score+=30
                }else{
                    if(line.substringBefore("[")==path[index].substringBefore("["))score+=3
                    val suffix=line.substringAfterLast("[")
                    if((suffix.removeSuffix("]").toIntOrNull()?:0)>1 && path[index].endsWith("[$suffix"))score++
                }
                index--
            }
            if(anchor && score>=30 && score>best){candidate=box;best=score;bestNode=i}
        }
        candidate?.let { append(it,bestNode) }
        return hits
    }

    private fun pixels(b:Bitmap):IntArray {
        require(b.width.toLong()*b.height<=16_000_000)
        return IntArray(b.width*b.height).also { b.getPixels(it,0,b.width,0,0,b.width,b.height) }
    }

    // 面积在原屏幕坐标计算，取色器和识别测试共用一次匹配规则。
    fun colors(frame:Bitmap,value:String,similarity:Int):JSONArray {
        val request=JSONObject().put("kind","PinColor").put("value",value).put("type","FIND_COLORS")
            .put("params",JSONObject().put("相似度",similarity.toString()))
            .put("rect",JSONArray(listOf(0,0,frame.width,frame.height)))
        return match(frame,null,request)
    }

    internal fun offsetOcr(hits:JSONArray,x:Int,y:Int):JSONArray {
        repeat(hits.length()){i->
            val box=hits.getJSONObject(i)
            for(k in listOf("left","right"))box.put(k,box.getInt(k)+x)
            for(k in listOf("top","bottom"))box.put(k,box.getInt(k)+y)
        }
        return hits
    }

    // 跨尺度按较小矩形的覆盖率去重，严格超过 60% 才抑制。
    private fun overlap(a:JSONArray,b:JSONArray):Boolean {
        fun span(k:Int)=(minOf(a.getInt(k+2),b.getInt(k+2))-maxOf(a.getInt(k),b.getInt(k))).coerceAtLeast(0)
        fun area(x:JSONArray)=(x.getInt(2)-x.getInt(0))*(x.getInt(3)-x.getInt(1))
        return span(0)*span(1)*5>minOf(area(a),area(b))*3
    }

    private fun match(frame:Bitmap,image:Bitmap?,cfg:JSONObject,
                      openCv:Boolean=cfg.optJSONObject("params")?.optString("识图引擎")=="OpenCV 对照",cancelled:()->Boolean={false}):JSONArray {
        val stop=BooleanSupplier { cancelled() }
        if(cancelled())return JSONArray()
        val start=System.nanoTime()
        val screen=pixels(frame)
        val sourceNs=System.nanoTime()-start
        var templateNs=0L
        var searchNs=0L
        cfg.put("width",frame.width)
        if(cfg.getString("kind")=="PinColor"){
            val rgb=cfg.getString("value").ifBlank{"(0,0,0)"}.substringBefore("@").trim('(',')').split(",").map { it.trim().toInt() }
            return JSONArray(search(screen,intArrayOf(Color.rgb(rgb[0],rgb[1],rgb[2])),cfg.put("tw",1).toString(),null))
        }
        requireNotNull(image)
        val p=cfg.getJSONObject("params")
        val scales=if(p.optString("识别方式")=="多尺度识别" || p.optString("识别方式")=="高级组合")
            p.optString("模板比例").lines().mapNotNull { it.substringBefore(" ").toDoubleOrNull()?.takeIf { n->n in 0.5..1.5 } } else emptyList()
        val hits=ArrayList<JSONArray>()
        val extract=System.nanoTime()
        val original=pixels(image)
        templateNs+=System.nanoTime()-extract
        val factors=scales.ifEmpty { if(p.optString("识别方式")=="多尺度识别")listOf(.8,1.0,1.2) else listOf(1.0) }
        cfg.put("tw",image.width).put("multiScale",factors.size>1).put("openCv",openCv)
        used=true
        for(scale in factors){
            val w=kotlin.math.round(image.width*scale).toInt()
            val h=kotlin.math.round(image.height*scale).toInt()
            if(w !in 8..frame.width || h !in 8..frame.height)continue
            if(cancelled())return JSONArray()
            val before=System.nanoTime()
            val rows=JSONArray(search(screen,original,cfg.put("scale",scale).toString(),stop))
            if(cancelled())return JSONArray()
            searchNs+=System.nanoTime()-before
            repeat(rows.length()){ hits.add(rows.getJSONArray(it).put((scale*100).toInt())) }
        }
        val limit=when(cfg.optString("type")){
            "FIND_IMAGES"->p.optInt("最多匹配数",100).coerceIn(1,100)
            "FIND_IMAGE_BATCH"->100
            else->1
        }
        val selected=ArrayList<JSONArray>()
        for(hit in hits.sortedByDescending { it.getInt(4) }){
            if(selected.none { other-> overlap(hit,other) })selected.add(hit)
            if(selected.size==limit)break
        }
        val rows=JSONArray(selected)
        if(!cfg.optBoolean("bench")){
            val first=rows.optJSONArray(0)
            val location=if(first==null)"未命中" else {
                val x=(first.getInt(0)+first.getInt(2))/2
                val y=(first.getInt(1)+first.getInt(3))/2
                "($x,$y) "+first.getInt(4)+"%"
            }
            val engine=if(openCv)"OpenCV" else "TouchVision"
            val timings=String.format(java.util.Locale.ROOT,
                "%s · %s · %.2f ms\n截图 %.2f · 模板 %.2f · 源图 %.2f\n搜索 %.2f ms",
                engine,location,(System.nanoTime()-start)/1e6,cfg.optLong("captureNs")/1e6,
                templateNs/1e6,sourceNs/1e6,searchNs/1e6)
            cfg.put("timings",timings)
        }
        return rows
    }

    // 复测时按重叠与中心距离回绑原目标，避免分数排序变化后误点击。
    // 试点前只认同文且重叠的实时检测框，避免旧图片位置已被其他控件占用。
    internal fun liveOcrBox(rows:JSONArray,anchor:JSONObject?):JSONArray? {
        if (anchor==null || anchor.optString("text").isBlank()) return null
        fun bounds(row:JSONObject)=JSONArray(listOf(row.getInt("left"),row.getInt("top"),row.getInt("right"),row.getInt("bottom")))
        val matches=JSONArray()
        for (i in 0 until rows.length()) {
            val row=rows.optJSONObject(i) ?: continue
            if(row.optString("text")==anchor.optString("text")) matches.put(bounds(row))
        }
        return matches.optJSONArray(locate(matches,bounds(anchor)))
    }

    internal fun locate(hits:JSONArray,previous:JSONArray?):Int {
        if(previous==null)return if(hits.length()==0)-1 else 0
        var best=-1
        var distance=Double.MAX_VALUE
        repeat(hits.length()){ i->
            val box=hits.optJSONArray(i)?:return@repeat
            if(previous.getInt(0)>=box.getInt(2) || previous.getInt(2)<=box.getInt(0) ||
                previous.getInt(1)>=box.getInt(3) || previous.getInt(3)<=box.getInt(1))return@repeat
            fun delta(k:Int)=box.getDouble(k)+box.getDouble(k+2)-previous.getDouble(k)-previous.getDouble(k+2)
            val d=Math.hypot(delta(0),delta(1))
            if(d<distance){distance=d;best=i}
        }
        return best
    }

    // 同一帧反复运行相同配置，每轮独立计算，支持轮次、比例和 SSD 条带之间停止。
    private fun measure(frame:Bitmap,image:Bitmap?,cfg:JSONObject,result:JSONObject,cancelled:()->Boolean,progress:(Int)->Unit):JSONArray {
        val runs=cfg.optInt("runs",1)
        if(runs==0){
            val firstCv=cfg.getJSONObject("params").optString("识图引擎")=="OpenCV 对照"
            val reports=JSONArray()
            fun measureOne(cv:Boolean):JSONArray{
                val start=System.nanoTime()
                val hits=match(frame,image,cfg,cv,cancelled)
                val elapsed=(System.nanoTime()-start)/1e6
                reports.put(JSONObject().put("mode",if(cv)"OpenCV" else "TouchVision")
                    .put("elapsed",elapsed.toInt()).put("duration",elapsed)
                    .put("count",hits.length()).put("score",hits.optJSONArray(0)?.optInt(4)?:0))
                return hits
            }
            val first=measureOne(firstCv)
            if(cancelled())return JSONArray()
            val second=measureOne(!firstCv)
            if(cancelled())return JSONArray()
            val same=first.toString()==second.toString()
            repeat(2){reports.getJSONObject(it).put("same",same)}
            result.put("bench",reports).put("same",same)
            return first
        }
        require(runs in listOf(10,100,1000))
        val times=LongArray(runs)
        var hits=JSONArray()
        var changed=0
        for(i in times.indices){
            if(cancelled())return JSONArray()
            val start=System.nanoTime()
            val next=match(frame,image,cfg,cancelled=cancelled)
            if(cancelled())return JSONArray()
            times[i]=System.nanoTime()-start
            if(i==0)hits=next else if(next.toString()!=hits.toString())changed++
            if((i+1)%10==0)main.post {if(!cancelled())progress(i+1)}
        }
        val first=times.first()
        times.sort()
        val report=JSONObject().put("mode","$runs 次").put("count",hits.length())
            .put("elapsed",first/1_000_000).put("score",hits.optJSONArray(0)?.optInt(4)?:0)
            .put("p50",times[(runs-1)/2]/1e6).put("p95",times[(runs*95-1)/100]/1e6)
            .put("changed",changed)
        result.put("bench",JSONArray().put(report))
        return hits
    }
    // 工作线程持有独立位图，调用方可随时销毁浮窗。
    fun run(cfg:JSONObject,frame:Bitmap?,image:Bitmap?,tree:JSONArray?,cancelled:()->Boolean={false},progress:(Int)->Unit={},done:(JSONObject)->Unit){
        val reply=JSONObject().put("op","tested")
        val p=cfg.getJSONObject("params")
        if(cfg.optString("name")=="OCR 测试"){
            val model=p.optString("模型")
            if(model !in OcrBridge.models())return done(reply.put("error","需要Ocr模型"))
            val r=cfg.getJSONArray("rect")
            // 屏幕旋转或分辨率变化后，旧选区不可用于试点。
            if(frame!=null && (r.length()!=4 || r.optInt(0) !in 0 until r.optInt(2) ||
                    r.optInt(1) !in 0 until r.optInt(3) || r.optInt(2)>frame.width || r.optInt(3)>frame.height)) {
                return done(reply.put("error","请重新选取区域"))
            }
            val source=if(frame!=null)Bitmap.createBitmap(frame,r.getInt(0),r.getInt(1),r.getInt(2)-r.getInt(0),r.getInt(3)-r.getInt(1)) else image
            if(source==null)return done(reply.put("error","请先选取图片"))
            OcrBridge.recognize(source,model,p.optInt("置信度",60)) {
                val origin=if(frame!=null)r else cfg.optJSONArray("captureRegion")
                val hits=if(origin==null)it else offsetOcr(it,origin.optInt(0),origin.optInt(1))
                done(reply.put("hits",hits))
            }
            if(source!==frame && source!==image)source.recycle()
            return
        }
        // 一次停止即锁定本轮请求。结果已排入主线程时仍需过滤旧命中和进度。
        val stopped=AtomicBoolean(false)
        fun isStopped():Boolean{
            if(!stopped.get() && cancelled())stopped.set(true)
            return stopped.get()
        }
        val template=image?.copy(Bitmap.Config.ARGB_8888,false)
        worker.execute {
            try {
                val hits=if(isStopped())JSONArray() else if(tree!=null){
                    val details=JSONArray()
                    val indices=JSONArray()
                    val matches=nodes(tree,cfg.getString("value"),cfg.optString("name")=="正则路径测试",p.optBoolean("精确身份",true),details,indices)
                    reply.put("nodeDetails",details)
                    // 详情与查找使用同一次冻结的树，重叠兄弟节点按原始索引定位。
                    if(matches.length()>0)reply.put("nodeIndices",indices).put("nodeTree",tree)
                    matches
                }
                else if(cfg.optBoolean("bench"))measure(requireNotNull(frame),template,cfg,reply,::isStopped,progress)
                else match(requireNotNull(frame),template,cfg,cancelled=::isStopped)
                reply.put("hits",hits)
                if(cfg.has("timings"))reply.put("timings",cfg.getString("timings"))
            }catch(_:LinkageError){reply.put("error","无法加载识图引擎")}
            catch(_:Exception){reply.put("error","识别失败，请重试")}
            finally{template?.recycle()}
            main.post {
                if(isStopped())done(JSONObject().put("op","tested").put("hits",JSONArray()).put("error","取消"))
                else done(reply)
            }
        }
    }
}
