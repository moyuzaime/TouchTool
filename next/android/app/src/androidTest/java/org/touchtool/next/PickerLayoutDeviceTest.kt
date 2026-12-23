package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

/** 用正式面板绘制合成取样数据，不访问真实屏幕、服务、手势分发或系统文件选择器。 */
class PickerLayoutDeviceTest {
    @get:Rule val foreground = ForegroundRenderRule()

    @Test fun panels() {
        val inst = InstrumentationRegistry.getInstrumentation()
        var failure: Throwable? = null
        inst.runOnMainSync {
            try { render() } catch (e: Throwable) { failure=e }
            finally { ScreenPickerBridge.frame("""{"op":"release"}""") }
        }
        failure?.let { throw it }
    }

    private fun render() {
        val host = foreground.activity
        val dir = File(host.getExternalFilesDir(null),"p0").apply { mkdirs() }
        val d = host.resources.displayMetrics.density
        val w = (400*d).toInt()
        val h = (760*d).toInt()
        fun event(op:String) = JSONObject().put("op",op).put("w",w).put("h",h)
        fun send(data:JSONObject):JSONObject {
            if(data.optString("op")=="tested") data.optJSONArray("hits")?.let {
                ScreenPickerBridge.layoutOcrRows(it,d,kind=="PinImage")
            }
            return JSONObject(ScreenPickerBridge.frame(data.toString()))
        }
        fun tap(x:Int,y:Int):JSONObject {
            val action=event("touch").put("x",x).put("y",y)
            send(action.put("a",0))
            return send(action.put("a",1))
        }
        fun capture(name:String, data:JSONObject, sample:Bitmap?=null) {
            val width=data.getInt("w")
            val height=data.getInt("h")
            val panel=ScreenPickerBridge.Panel(host,null,JSONObject().put("kind",kind),{})
            panel.size.set(w,h)
            panel.preview=sample
            panel.full=data.getBoolean("full")
            panel.items=data.getJSONArray("items")
            assertTrue(panel.items.length()>1)
            panel.layout(0,0,width,height)
            val out=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            Canvas(out).apply { drawColor(0xffe7e8ee.toInt()); panel.draw(this) }
            File(dir,"rust-$name.png").outputStream().use { assertTrue(out.compress(Bitmap.CompressFormat.PNG,100,it)) }
            out.recycle()
        }
        fun start(type:String,value:String="",test:JSONArray?=null):JSONObject {
            kind=type
            return send(event("init").put("kind",type).put("d",d.toDouble()).put("value",value)
                .put("models",JSONArray().put("PaddleOcr"))
                .put("canPlay",type=="PinTouchPath").put("test",test))
        }
        val configs=JSONArray().put(JSONObject().put("name","找图测试").put("type","FIND_IMAGE")
            .put("fields",JSONObject("""{"相似度":{"value":"80"},"识别方式":{"value":"智能识别"},"识别偏好":{"value":"精度优先","options":["精度优先","均衡"]},"查找区域":{"value":""}}""")))
        val test=start("PinImage","",configs)
        val switch=tap(test.getInt("w")-(22*d).toInt(),(20*d).toInt())
        assertEquals("recognize",switch.getString("op"))
        capture("recognize",send(event("tested").put("hits",JSONArray())))
        val params=tap((145*d).toInt(),(24*d).toInt())
        assertTrue(params.toString().contains("恢复卡片值"))
        capture("threshold",params)
        // 同一份正式绘制命令覆盖高级组合、复核开关、模板多选及恢复入口。
        val advanced=JSONObject("""{
            "相似度":{"value":"87"},"识别方式":{"value":"高级组合"},"查找区域":{"value":""},
            "匹配算法":{"value":"边缘","options":["彩色","灰度","边缘"]},
            "搜索策略":{"value":"降采样","options":["原图","降采样","金字塔"]},
            "加速倍率":{"value":"两倍","options":["自动","两倍","四倍"]},
            "边缘灵敏度":{"value":"中","options":["自动","低","中","高"]},
            "颜色复核":{"value":"false"},
            "模板比例":{"value":"","options":["0.5 倍","0.8 倍","1.0 倍","1.2 倍","1.5 倍"]}
        }""")
        fun action(scene:JSONObject,title:String):JSONObject {
            val ops=scene.getJSONArray("items")
            val row=(0 until ops.length()).map { ops.getJSONArray(it) }.first { it.optString(3)==title }
            return tap(row.getInt(1),row.getInt(2))
        }
        fun testPage(type:String,name:String,fields:JSONObject):JSONObject {
            val preview=start(type,"",JSONArray().put(JSONObject().put("name",name).put("fields",fields)))
            assertEquals("recognize",action(preview,"swap_horiz").getString("op"))
            return send(event("resize"))
        }
        val vision=testPage("PinImage","找图测试",advanced)
        val settings=action(vision,"识别参数")
        assertTrue(settings.toString().contains("颜色复核"))
        capture("vision-settings",settings)
        val scales=action(settings,"1.2 倍")
        val applied=action(scales,"应用并识别")
        assertEquals("1.2 倍",applied.getJSONObject("params").getString("模板比例"))
        capture("node-test",testPage("PinNodePathString","控件测试",JSONObject("""{"精确身份":{"value":"true"}}""")))
        val nodeCase=send(event("tested").put("hits",JSONArray("[[0,50,320,100],[40,300,160,390]]"))
            .put("nodeDetails",JSONArray("""[{"text":"确定","clazz":"android.widget.Button","id":"screen:id/ok","clickable":true},{"text":"取消","clazz":"android.widget.Button"}]""")))
        assertTrue(nodeCase.toString().contains("screen:id"))
        capture("node-test-summary",nodeCase)
        val nodeNext=action(nodeCase,"下一项")
        assertTrue(nodeNext.toString().contains("取消"))
        val nodeDetail=action(nodeNext,"属性 2/2")
        capture("node-test-detail",nodeDetail)
        val nodeOps=nodeDetail.getJSONArray("items")
        val nodeFold=(0 until nodeOps.length()).map { nodeOps.getJSONArray(it) }.last { it.optString(3)=="icon_zoom_in_map" }
        capture("node-test-folded",tap(nodeFold.getInt(1),nodeFold.getInt(2)))
        // 模拟单行图片、长文本原文、回填及多命中；不调用系统识别或触摸服务。
        val sample=Bitmap.createBitmap(496,130,Bitmap.Config.ARGB_8888)
        Canvas(sample).apply {
            drawColor(android.graphics.Color.WHITE)
            drawText("TOUCH 2026",248f,86f,android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                textAlign=android.graphics.Paint.Align.CENTER
                color=android.graphics.Color.BLACK
                textSize=58f
            })
        }
        val ocr=JSONObject("""{"模型":{"value":"PaddleOcr"},"置信度":{"value":"60"},"文本":{"value":"2026"}}""")
        testPage("PinImage","OCR 测试",ocr)
        fun query(value:String)=send(event("parameter").put("name","文本").put("value",value))
        val one=JSONArray().put(JSONObject().put("text","TOUCH 2026").put("confidence",96))
        val hit=send(event("tested").put("hits",one))
        assertTrue(hit.toString().contains("已匹配"))
        assertFalse(hit.toString().contains("展开原文"))
        capture("ocr-query-hit",hit,sample)
        val miss=query("2030")
        assertTrue(miss.toString().contains("未匹配"))
        capture("ocr-query-miss",miss,sample)
        // 与 test 的十五行 OCR 样例使用相同画布、文字、字号与查询条件。
        val longImage=OcrFixture.image()
        val ocrRows=JSONArray()
        OcrFixture.labels.forEach { label -> ocrRows.put(JSONObject().put("text",label).put("confidence",99)) }
        ocr.getJSONObject("置信度").put("value","77")
        ocr.getJSONObject("文本").put("value","王者")
        testPage("PinImage","OCR 测试",ocr)
        val compact=send(event("tested").put("hits",ocrRows))
        capture("ocr-query-compact",compact,longImage)
        val expanded=action(compact,"icon_keyboard_arrow_down")
        assertTrue(expanded.toString().contains("轻点原文填入待查文本"))
        capture("ocr-query-expanded",expanded,longImage)
        val selected=action(expanded,"日历")
        assertTrue(selected.toString().contains("日历"))
        capture("ocr-query-picked",selected,longImage)
        assertTrue(query("时|通").toString().contains("下一项"))
        val wrapText="这个识别结果需要自动换行才能完整显示全部文字\n末行点按回填原文"
        val wrapPanel=send(event("tested").put("hits",JSONArray().put(JSONObject().put("text",wrapText).put("confidence",99))))
        val wrapOpen=action(wrapPanel,"icon_keyboard_arrow_down")
        assertTrue(wrapOpen.toString().contains("末行点按回填原文"))
        capture("ocr-query-wrapped",wrapOpen,longImage)
        longImage.recycle()
        sample.recycle()
        start("PinArea")
        send(event("full"))
        send(event("touch").put("a",0).put("x",w/5).put("y",h/3))
        capture("area",send(event("touch").put("a",1).put("x",4*w/5).put("y",2*h/3)))
        start("PinNodePathString")
        val nodes=JSONArray()
        for((i,name) in listOf("FrameLayout","LinearLayout","TextView","Button").withIndex()) {
            nodes.put(JSONArray().put(0).put(i*h/10).put(w).put(h-i*h/10).put(if(i<2)i-1 else 1)
                .put("$name[$i]").put(JSONObject().put("clazz",name).put("text",if(i==3)"确定" else "")))
        }
        val full=send(event("full").put("nodes",nodes))
        val tools=full.getJSONArray("items")
        val more=(0 until tools.length()).map { tools.getJSONArray(it) }.first { it.optString(3)=="more_horiz" }
        var tree=tap(more.getInt(1),more.getInt(2))
        assertTrue(tree.getBoolean("tree"))
        repeat(2) {
            val items=tree.getJSONArray("items")
            val arrow=(0 until items.length()).map { items.getJSONArray(it) }
                .first { it.getString(0)=="icon" && it.optString(3)=="keyboard_arrow_down" && it.getInt(1)<w/4 }
            tree=tap(arrow.getInt(1),arrow.getInt(2))
        }
        capture("node-tree",tree)
        val rows=tree.getJSONArray("items")
        val info=(0 until rows.length()).map { rows.getJSONArray(it) }.last { it.optString(3)=="icon_info" }
        val details=tap(info.getInt(1),info.getInt(2))
        assertTrue(details.toString().contains("全部属性"))
        capture("node-details",details)
        for ((file,mode,field) in listOf(Triple("ocr","OCR 测试","置信度"),Triple("color","颜色测试","相似度"))) {
            val fields=JSONObject().put(field,JSONObject().put("value",if(file=="ocr")"75" else "92"))
            if (file=="ocr") fields.put("模型",JSONObject().put("value",""))
            else fields.put("区域限制",JSONObject().put("value","1080(10,20,300,400)"))
            val cfg=JSONArray().put(JSONObject().put("name",mode).put("fields",fields))
            val preview=if(file=="ocr") start("PinArea","1080(50,50,300,300)",cfg) else start("PinColor","(255,0,0)",cfg)
            val ops=preview.getJSONArray("items")
            val btn=(0 until ops.length()).map { ops.getJSONArray(it) }.first {it.optString(3)=="swap_horiz"}
            val result=tap(btn.getInt(1),btn.getInt(2))
            val data=if(result.optString("op")=="recognize") send(event("resize")) else result
            capture(file,data)
        }
        capture("gesture",start("PinTouchPath","""{"points":[[0,0,100,120,0],[200,0,350,350,0],[500,0,450,220,1]]}"""))
    }
    private var kind = ""
}
