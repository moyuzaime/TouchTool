package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View
import android.view.inspector.WindowInspector
import android.widget.EditText
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.FutureTask
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** 只操作本轮仪表进程新开的任务代码对话框。退出时恢复任务，不读取剪贴板。 */
class TaskCodeDeviceTest {
    @get:Rule val foreground = ForegroundRenderRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private var dialog:View? = null
    private val editor get() = requireNotNull(dialog).findViewById<EditText>(R.id.codeEdit)
    private val error get() = requireNotNull(dialog).findViewById<TextView>(R.id.codeError)

    // 断言异常交给测试线程，避免 Android 主线程退出而跳过清理。
    private fun <T> ui(action:()->T):T {
        val call = FutureTask<T> { action() }
        inst.runOnMainSync(call)
        return call.get()
    }

    private fun open() {
        ui {
            val host = foreground.activity
            check(!host.isFinishing && !host.isDestroyed && host.window.decorView.isAttachedToWindow)
            val prior = WindowInspector.getGlobalWindowViews().toSet()
            TaskCode.show(host)
            dialog = WindowInspector.getGlobalWindowViews().single {
                it !in prior && it.findViewById<View>(R.id.codeEdit) != null
            }
        }
        await { dialog?.isShown == true && editor.width>0 && editor.height>0 && editor.layout != null }
    }

    private fun await(ready:()->Boolean) {
        val deadline = SystemClock.elapsedRealtime()+5000
        while (!ui(ready)) {
            check(SystemClock.elapsedRealtime()<deadline) { "对话框未完成布局或关闭" }
            SystemClock.sleep(25)
        }
        inst.waitForIdleSync()
    }

    private fun click(id:Int) {
        val button = requireNotNull(dialog).findViewById<View>(id)
        check(button.isShown && button.performClick())
    }

    // 只渲染独立的应用对话框根视图，避免截到屏幕上其他内容。
    private fun saveFrame(name:String) {
        val image = ui {
            val root = requireNotNull(dialog)
            check(root.isAttachedToWindow && root.width>0 && root.height>0)
            Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        }
        try {
            val dir = File(foreground.activity.getExternalFilesDir(null),"p0").apply { mkdirs() }
            File(dir,"rust-task-code$name.png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it)) }
        } finally { image.recycle() }
    }

    private fun task(source:String):String {
        val templates = JSONArray(Bridge.task(9,"0"))
        val toast = (0 until templates.length()).map { templates.getJSONObject(it) }
            .first { it.getString("type")=="SEND_TOAST" }
        toast.getJSONArray("pins").getJSONObject(2).put("value","完成 {示例}")
        return JSONObject(source).put("title","任务代码示例").put("description","编辑任务内容")
            .put("actions",JSONArray().put(toast)).toString()
    }

    @Test fun validateAndReopen() {
        assumeTrue(android.os.Build.VERSION.SDK_INT>=29)
        assertTrue(requireNotNull(TaskStore.isolated).name.startsWith("tasks-test-"))
        val original = Bridge.task(3)
        assertTrue(original.isNotEmpty())
        try {
            assertEquals("",Bridge.task(4,task(original)))
            val before = Bridge.task(3)
            open()
            ui { assertEquals(before,editor.text.toString()) }
            saveFrame("")
            // 大括号位于字符串内时仍按完整卡片删除，关闭不提交。
            ui {
                val start = editor.text.indexOf("完成 {示例}")
                assertTrue(start>=0)
                editor.setSelection(start+4)
                click(R.id.chipDelete)
                assertEquals(0,JSONObject(editor.text.toString()).getJSONArray("actions").length())
                click(R.id.codeClose)
            }
            await { dialog?.isAttachedToWindow==false }
            assertEquals(before,Bridge.task(3))
            open()
            // 先校验语法错误，再校验任务 ID；两种失败都不得覆盖内存任务。
            ui {
                editor.setText("{")
                click(R.id.codeSave)
                assertEquals(View.VISIBLE,error.visibility)
                editor.setText(JSONObject(before).put("id","invalid").toString(2))
                click(R.id.codeSave)
                assertEquals(View.VISIBLE,error.visibility)
                assertTrue(error.text.isNotBlank())
            }
            await { error.isShown && error.height>0 }
            saveFrame("-error")
            assertEquals(before,Bridge.task(3))
            ui {
                editor.setText(JSONObject(before).put("title","任务代码保存验证").toString())
                click(R.id.chipFormat)
                assertEquals(View.GONE,error.visibility)
                assertTrue(editor.text.contains(10.toChar()))
                assertEquals(before,Bridge.task(3))
                click(R.id.codeSave)
            }
            await { dialog?.isAttachedToWindow==false }
            val written = Bridge.task(3)
            assertEquals("任务代码保存验证",JSONObject(written).getString("title"))
            open()
            ui {
                assertEquals(written,editor.text.toString())
                click(R.id.codeClose)
            }
            await { dialog?.isAttachedToWindow==false }
        } finally {
            try {
                ui { if (dialog?.isAttachedToWindow == true) dialog?.findViewById<View>(R.id.codeClose)?.performClick() }
            } finally {
                assertEquals("",Bridge.task(4,original))
                assertTrue(TaskStore.flush())
            }
        }
    }
}
