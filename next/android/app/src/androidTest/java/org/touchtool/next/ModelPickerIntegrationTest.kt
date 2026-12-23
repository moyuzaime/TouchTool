package org.touchtool.next

import android.app.UiAutomation
import android.graphics.*
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 仅显式传入真实测试包名时，在空模型目录验证系统选择器和推理，结束后删除测试模型。 */
class ModelPickerIntegrationTest {
    @get:org.junit.Rule val foreground=ForegroundRenderRule()
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val automation get()=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val host get()=foreground.activity

    private fun await(label:String, check:()->Boolean) {
        val until=SystemClock.uptimeMillis()+12000
        while(!check()){
            assertTrue(label,SystemClock.uptimeMillis()<until)
            SystemClock.sleep(120)
        }
    }

    // 只在系统文件选择器中定位目标项，不转储其他文件名或屏幕。
    private fun picker()=automation.rootInActiveWindow?.takeIf {
        it.packageName in listOf("com.google.android.documentsui","com.android.documentsui","com.android.fileexplorer")
    }
    private fun click(node:AccessibilityNodeInfo?):Boolean {
        var item=node
        while(item!=null) {
            if(item.isClickable && item.performAction(AccessibilityNodeInfo.ACTION_CLICK))return true
            item=item.parent
        }
        // 小米文件管理器的列表行未提供 ACTION_CLICK，按已定位项的可见边界点击。
        if(node==null || !node.isVisibleToUser || picker()?.windowId!=node.windowId)return false
        val bounds=Rect().also{node.getBoundsInScreen(it)}
        if(bounds.isEmpty)return false
        android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
            "input tap ${bounds.centerX()} ${bounds.centerY()}")).use{it.readBytes()}
        return true
    }
    private fun target(name:String)=picker()?.findAccessibilityNodeInfosByText(name)?.firstOrNull {it.text?.toString()==name}
    private fun back(){
        if(picker()!=null)android.os.ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("input keyevent KEYCODE_BACK")).use{it.readBytes()}
    }

    @Test fun importAndRecognize(){
        val file=InstrumentationRegistry.getArguments().getString("ocrFixture") ?: return
        require(file.matches(Regex("TT-K70-check-[0-9]+[.]zip")))
        val store=ModelStore(host)
        fun rows()=JSONObject(store.list()).getJSONArray("models")
        check(rows().length()==0 && File(host.filesDir,"model").list().isNullOrEmpty())
        lateinit var page:RustView
        inst.runOnMainSync {
            page=host.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as RustView
            page.openModelManager()
        }
        fun open(){
            await("添加模型按钮") {
                var ready=false
                inst.runOnMainSync {
                    val node=page.accessibilityNodeProvider.createAccessibilityNodeInfo(96)
                    ready=node?.text=="添加模型" || node?.contentDescription=="添加模型"
                }
                ready
            }
            inst.runOnMainSync {
                assertTrue(page.accessibilityNodeProvider.performAction(96,AccessibilityNodeInfo.ACTION_CLICK,null))
            }
            await("DocumentsUI 未打开"){picker()!=null}
        }
        try {
            open()
            SystemClock.sleep(450)
            back()
            await("取消未返回"){host.hasWindowFocus()}
            assertEquals(0,rows().length())
            Log.i("TouchP0","DocumentsUI cancel: unchanged")
            open()
            SystemClock.sleep(800)
            if(target(file)==null && picker()?.packageName=="com.android.fileexplorer"){
                if(click(target("压缩包") ?: target("下载") ?: target("Download")))SystemClock.sleep(600)
                if(target(file)==null){
                    val find=picker()?.findAccessibilityNodeInfosByText("搜索")?.firstOrNull()
                    if(click(find)){
                        SystemClock.sleep(500)
                        val field=picker()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                        if(field?.isEditable==true) field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply{
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,file.substringBefore(".zip"))
                        })
                        SystemClock.sleep(1000)
                    }
                }
            }
            if(target(file)==null && picker()?.packageName!="com.android.fileexplorer") {
                val menu=picker()?.findAccessibilityNodeInfosByViewId("com.google.android.documentsui:id/toolbar")?.firstOrNull()
                val show=picker()?.findAccessibilityNodeInfosByText("显示根目录")?.firstOrNull()
                    ?:picker()?.findAccessibilityNodeInfosByText("显示导航栏")?.firstOrNull()
                    ?:menu?.getChild(0)
                if(show?.className=="android.widget.ImageButton" && click(show)){
                    SystemClock.sleep(500)
                    click(target("下载") ?: target("下载内容") ?: target("Downloads"))
                }
            }
            await("下载目录中未找到测试包"){target(file)!=null}
            assertTrue(click(target(file)))
            SystemClock.sleep(600)
            if(picker()!=null)click(target("确定") ?: target("选择") ?: target("打开"))
            await("文件选择未返回"){host.hasWindowFocus()}
            await("模型未加载") { OcrBridge.models()==listOf("PaddleOcr") }
            assertEquals(1,rows().length())
            val dir=File(host.getExternalFilesDir(null),"p0").apply { mkdirs() }
            SystemClock.sleep(500)
            inst.runOnMainSync {
                check(host.hasWindowFocus())
                val frame=checkNotNull(page.bitmap)
                File(dir,"rust-ocr-import.png").outputStream().use{frame.compress(Bitmap.CompressFormat.PNG,100,it)}
                frame.recycle()
            }
            val image=Bitmap.createBitmap(800,320,Bitmap.Config.ARGB_8888)
            Canvas(image).apply {
                drawColor(Color.WHITE)
                val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK;textSize=66f}
                drawText("中文文字识别",74f,120f,paint)
                drawText("1234567890",74f,250f,paint)
            }
            File(dir,"ocr-input.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
            val latch=CountDownLatch(1)
            var result=JSONArray()
            OcrBridge.recognize(image,"PaddleOcr",75){result=it;latch.countDown()}
            assertTrue(latch.await(18,TimeUnit.SECONDS))
            image.recycle()
            Log.i("TouchP0","DocumentsUI OCR: $result")
            val lines=(0 until result.length()).map {result.getJSONObject(it).getString("text").replace(" ","")}
            assertEquals(listOf("中文文字识别","1234567890"),lines)

            // 再经正式识别测试入口运行原版的十五行中文样例，检查排序和阈值。
            val listImage=OcrFixture.image()
            val ready=CountDownLatch(1)
            val cfg=JSONObject("""{"kind":"PinImage","name":"OCR 测试","rect":[0,0,680,1600],"params":{"模型":"PaddleOcr","置信度":"77","文本":"王者"}}""")
            var reply=JSONObject()
            RecognitionBridge.run(cfg,null,listImage,null){reply=it;ready.countDown()}
            assertTrue(ready.await(25,TimeUnit.SECONDS))
            listImage.recycle()
            val hits=reply.getJSONArray("hits")
            val found=(0 until hits.length()).map{hits.getJSONObject(it).getString("text").replace(" ","")}
            Log.i("TouchP0","DocumentsUI OCR list: $found")
            assertEquals(OcrFixture.labels,found)
        }finally{
            if(picker()!=null)back()
            OcrBridge.worker.submit {
                val list=rows()
                if(list.length()==1 && list.getJSONObject(0).optString("name")=="PaddleOcr")
                    store.delete(list.getJSONObject(0).getString("id"))
                OcrBridge.init(host)
            }.get(20,TimeUnit.SECONDS)
            assertEquals(0,rows().length())
            Bridge.modelResult(store.list())
            Bridge.action(0,-9)
        }
    }
}

/** test 的 PickerTargetDeviceTest 同尺寸、同顺序样例。 */
internal object OcrFixture {
    val labels=listOf("首页","通知","日历","设置","文件管理","备忘录","相册","音乐","时钟",
        "计算器","应用商店","天气","地图","联系人","王者荣耀")
    fun image():Bitmap {
        val result=Bitmap.createBitmap(680,1600,Bitmap.Config.ARGB_8888)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {textSize=66f;textAlign=Paint.Align.CENTER}
        Canvas(result).apply {
            drawColor(Color.WHITE)
            labels.forEachIndexed { i,label -> drawText(label,340f,88f+103*i,paint) }
        }
        return result
    }
}
