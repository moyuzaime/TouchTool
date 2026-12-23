package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import android.widget.EditText
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.chip.ChipGroup
import com.google.android.material.textfield.TextInputLayout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.FutureTask

/** 使用全新目录和空密钥，只绘制配置窗口，不读取剪贴板、不触发网络请求。 */
class TaskLlmConfigDeviceTest {
    @get:Rule val foreground=ForegroundRenderRule()
    private val inst=InstrumentationRegistry.getInstrumentation()
    private fun <T> ui(block:()->T):T{
        val work=FutureTask<T>{block()}
        inst.runOnMainSync(work)
        return work.get()
    }
    private fun await(done:()->Boolean){
        val end=SystemClock.elapsedRealtime()+5000
        while(!ui(done)){
            check(SystemClock.elapsedRealtime()<end){"云端 LLM 配置窗口未就绪"}
            SystemClock.sleep(25)
        }
        inst.waitForIdleSync()
    }
    @Test fun emptyProfileAndValidation(){
        assumeTrue(Build.VERSION.SDK_INT>=29)
        val host=foreground.activity
        assertTrue(requireNotNull(TaskStore.isolated).name.startsWith("tasks-test-"))
        assertTrue(TaskLlm.load(host).profiles.isEmpty())
        val page=ui{host.findViewById<ViewGroup>(android.R.id.content)!!.getChildAt(0) as RustView}
        val provider=page.getAccessibilityNodeProvider()
        @Suppress("DEPRECATION")
        fun visible(id:Int,title:String):Boolean{
            val node=provider.createAccessibilityNodeInfo(id)?:return false
            return try{node.contentDescription?.toString()==title}finally{if(Build.VERSION.SDK_INT<33)node.recycle()}
        }
        // 同一仪表进程的上一用例可能停在蓝图中，仅退出测试目录的临时编辑状态。
        ui{
            for(step in 0 until 8)if(Bridge.action(0,-9)==0)break
            page.refresh()
        }
        await{visible(22,"设置")}
        ui{assertTrue(provider.performAction(22,AccessibilityNodeInfo.ACTION_CLICK,null))}
        await{visible(99,"云端 LLM")}
        val dialog=ui{
            check(!host.isFinishing&&!host.isDestroyed&&host.window.decorView.isAttachedToWindow)
            val prior=WindowInspector.getGlobalWindowViews().toSet()
            assertTrue(provider.performAction(99,AccessibilityNodeInfo.ACTION_CLICK,null))
            WindowInspector.getGlobalWindowViews().single{
                it !in prior&&it.findViewById<View>(R.id.apiKeyEdit)!=null
            }
        }
        try{
            await{dialog.isShown&&dialog.width>0&&dialog.height>0&&dialog.findViewById<View>(R.id.saveButton).width>0}
            // 初次 setText 后 Material 浮动标签仍会逐帧收起。主队列空闲不代表动画结束。
            SystemClock.sleep(850)
            await{dialog.hasWindowFocus()&&!dialog.isLayoutRequested&&
                listOf(R.id.profileLayout,R.id.nameLayout,R.id.baseUrlLayout,R.id.modelLayout).all{
                    val view=dialog.findViewById<TextInputLayout>(it)
                    view.isLaidOut&&!view.isLayoutRequested
                }}
            val bitmap=ui{
                check(dialog.findViewById<EditText>(R.id.apiKeyEdit).text.isNullOrEmpty())
                assertEquals("gpt-4o-mini",dialog.findViewById<EditText>(R.id.modelEdit).text.toString())
                assertEquals("https://api.openai.com/v1",dialog.findViewById<EditText>(R.id.baseUrlEdit).text.toString())
                assertEquals(7,dialog.findViewById<ChipGroup>(R.id.providerGroup).childCount)
                Bitmap.createBitmap(dialog.width,dialog.height,Bitmap.Config.ARGB_8888).also{dialog.draw(Canvas(it))}
            }
            try{
                val dir=File(host.getExternalFilesDir(null),"p0").apply{mkdirs()}
                File(dir,"rust-llm-config.png").outputStream().use{assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
            }finally{bitmap.recycle()}
            ui{
                assertTrue(dialog.findViewById<View>(R.id.saveButton).performClick())
                assertEquals(host.getString(R.string.llm_config_error_key_empty),
                    dialog.findViewById<TextInputLayout>(R.id.apiKeyLayout).error.toString())
            }
            assertTrue(TaskLlm.load(host).profiles.isEmpty())
        }finally{
            ui{if(dialog.isAttachedToWindow)dialog.findViewById<View>(android.R.id.button2)?.performClick()}
            await{!dialog.isAttachedToWindow}
            ui{provider.performAction(20,AccessibilityNodeInfo.ACTION_CLICK,null)}
        }
    }
}
