package org.touchtool.next

import android.content.*
import android.graphics.*
import android.media.ImageReader
import android.os.*
import android.util.Log
import android.view.*
import android.view.inputmethod.EditorInfo
import android.app.Presentation
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityEvent
import android.hardware.display.DisplayManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** 在 K70 的独立 Surface 上取回真实像素，避免采集其他应用和锁屏内容。 */
class PrototypeTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private fun waitFor(message:String,check:()->Boolean){
        repeat(100){if(check())return;SystemClock.sleep(50)}
        fail(message)
    }
    private fun save(name:String,b:Bitmap) {
        val dir=File(context.getExternalFilesDir(null),"p0").apply{mkdirs()}
        File(dir,"$name.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}
        val colors=mutableSetOf<Int>()
        for(y in 0 until b.height step 9)for(x in 0 until b.width step 9)colors.add(b.getPixel(x,y))
        Log.i("TouchP0","$name size=${b.width}x${b.height} colors=${colors.size}")
        assertTrue(name,colors.size>4)
    }
    // 实际窗口生命周期、输入法代理、读屏节点与服务共存。
    @Test fun presentation(){
        val service=Intent(context,CounterService::class.java)
        context.startForegroundService(service)
        waitFor("无页面启动服务"){Bridge.action(0,-7)==1}
        val runs=Bridge.action(0,-6)
        val reader=ImageReader.newInstance(1080,2160,PixelFormat.RGBA_8888,3)
        val thread=HandlerThread("P0Capture").apply{start()}
        reader.setOnImageAvailableListener({it.acquireLatestImage()?.close()},Handler(thread.looper))
        val dm=context.getSystemService(DisplayManager::class.java)
        val display=dm.createVirtualDisplay("P0",1080,2160,420,reader.surface,DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
        lateinit var dialog:Presentation
        lateinit var view:RustView
        fun ui(block:()->Unit)=inst.runOnMainSync(block)
        fun node(id:Int)=view.accessibilityNodeProvider.createAccessibilityNodeInfo(id)
        fun click(id:Int) {
            ui{assertTrue("node $id",view.accessibilityNodeProvider.performAction(id,16,null))}
            SystemClock.sleep(350)
        }
        fun capture(name:String){
            SystemClock.sleep(450)
            lateinit var frame:Bitmap
            ui{frame=requireNotNull(view.bitmap)}
            save(name,frame)
            frame.recycle()
        }
        try {
            ui{
                dialog=Presentation(context,display.display)
                view=RustView(dialog.context,0)
                dialog.setContentView(view)
                dialog.show()
            }
            waitFor("未生成任务页"){var ready=false;ui{ready=node(27)!=null};ready}
            capture("tasks")
            ui{assertTrue(view.onKeyDown(KeyEvent.KEYCODE_TAB,KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_TAB)))}
            context.startService(Intent(context,CounterService::class.java).putExtra("overlay",true))
            waitFor("主页面与两个浮窗同时存在"){Bridge.action(0,-5)==3}
            context.startService(Intent(context,CounterService::class.java).setAction("close"))
            waitFor("仅保留主窗口"){Bridge.action(0,-5)==1}
            assertEquals(runs,Bridge.action(0,-6))
            click(27)
            ui{
                val connection=requireNotNull(view.onCreateInputConnection(EditorInfo()))
                connection.setComposingText("ren",1)
                assertTrue(Bridge.snapshot(0,2).endsWith("0 3"))
                connection.commitText("第一行\n第二行",1)
                connection.setSelection(0,7)
                assertTrue(Bridge.snapshot(0,2).startsWith("0 7 "))
                connection.commitText("测试".repeat(8192),1)
                assertEquals(16384,Bridge.snapshot(0,1).length)
                connection.setSelection(0,16384)
                connection.commitText("任务👩‍💻",1)
                connection.deleteSurroundingText(1,0)
                assertEquals("任务",Bridge.snapshot(0,1))
                connection.commitText("测试",1)
                assertEquals("任务测试",Bridge.snapshot(0,1))
            }
            capture("create")
            display.resize(2160,220,420)
            SystemClock.sleep(600)
            ui{
                assertEquals("任务测试",Bridge.snapshot(0,1))
                assertEquals(220,view.height)
            }
            capture("compact")
            display.resize(1080,2160,420)
            SystemClock.sleep(600)
            click(29)
            click(25)
            click(2000)
            capture("blueprint")
            ui{
                val down=SystemClock.uptimeMillis()
                for((action,y) in listOf(0 to 1750f,2 to 1610f,3 to 1610f)){
                    val e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,830f,y,0)
                    view.dispatchTouchEvent(e)
                    e.recycle()
                }
            }
            SystemClock.sleep(350)
            click(10001)
            ui{assertNull(node(10008))}
            click(10001)
            ui{assertTrue(node(10008)!!.isSelected)}
            click(10008)
            ui{assertFalse(node(10008)!!.isSelected)}
            click(10008)
            ui{
                assertTrue(view.accessibilityNodeProvider.performAction(10001,64,null))
                assertTrue(node(10001)!!.isAccessibilityFocused)
                assertTrue(view.accessibilityNodeProvider.performAction(10001,128,null))
            }
            // 半展开保留普通针脚，完全展开后才能切换显示模式。
            ui{assertNull(node(10013))}
            capture("half")
            click(10001)
            click(10040)
            ui{assertEquals("粘贴针脚值",node(10041)!!.contentDescription)}
            click(10041)
            ui{assertTrue(node(10009)!!.isChecked)}
            click(46)
            ui{assertFalse(node(10009)!!.isChecked)}
            click(10013)
            click(61)
            ui{assertNotNull(node(10016));assertNull(node(10011))}
            click(46)
            ui{assertNotNull(node(10011))}
            click(10067)
            // 任务代码恢复后不能复用历史动作号，按真实新增卡片编号验证复制与撤销。
            fun copies():List<Int>{
                val actions=org.json.JSONObject(Bridge.task(3)).getJSONArray("actions")
                return List(actions.length()){actions.getJSONObject(it).getInt("id")}
                    .filter{it!=0 && it!=1}.map{10000+64*it}
            }
            val duplicate=copies().single()
            ui{assertNotNull(node(duplicate))}
            click(duplicate+4)
            click(duplicate+4)
            ui{assertNull(node(duplicate))}
            click(46)
            ui{assertNotNull(node(duplicate))}
            click(47)
            ui{assertNull(node(duplicate))}
            click(40)
            ui{assertNull(node(10001));assertNull(node(46))}
            click(40)
            click(10078)
            click(61)
            ui{assertTrue(node(10078)!!.contentDescription.contains("长"))}
            click(46)
            // 单击等待双击窗口后跳转，保留跳回位置；点空白退出选中。
            click(10007)
            waitFor("缺少跳回按钮"){var found=false;ui{found=node(73)!=null};found}
            click(73)
            click(10064)
            ui{assertNotNull(node(45))}
            fun motion(action:Int,x:Float,y:Float){
                ui{
                    val now=SystemClock.uptimeMillis()
                    val e=MotionEvent.obtain(now,now,action,x,y,0)
                    view.dispatchTouchEvent(e)
                    e.recycle()
                }
            }
            motion(0,152f,158f)
            SystemClock.sleep(410)
            motion(2,620f,1370f)
            motion(1,620f,1370f)
            capture("selected")
            click(71)
            val pair=copies()
            assertEquals(2,pair.size)
            ui{pair.forEach{assertNotNull(node(it))}}
            click(46)
            ui{pair.forEach{assertNull(node(it))}}
            click(24)
            click(26)
            var fresh=0
            ui{fresh=(2001..2010).first{node(it)?.contentDescription?.toString()=="任务测试"}}
            click(fresh)
            click(45)
            capture("selector")
            click(75)
            ui{requireNotNull(view.onCreateInputConnection(EditorInfo())).commitText("szxj",1)}
            capture("search")
            click(1111)
            capture("number")
            val add=0x10000000+64+3*8+2
            click(add)
            click(add)
            capture("dynamic")
            val extra=0x10000000+64+4*8
            ui{assertNotNull(node(extra+1));assertNotNull(node(extra+3))}
            // 整行长按跨过相邻行，校验稳定节点随原对象换位及撤销。
            fun bounds(key:Int)=Rect().also{requireNotNull(node(key)).getBoundsInParent(it)}
            lateinit var first:Rect
            lateinit var second:Rect
            val started=SystemClock.uptimeMillis()
            fun dragRow(action:Int,y:Int)=ui{
                val e=MotionEvent.obtain(started,SystemClock.uptimeMillis(),action,first.exactCenterX(),y.toFloat(),0)
                view.dispatchTouchEvent(e)
                e.recycle()
            }
            ui{first=bounds(extra+4);second=bounds(extra+12)}
            dragRow(MotionEvent.ACTION_DOWN,first.centerY())
            SystemClock.sleep(440)
            dragRow(MotionEvent.ACTION_MOVE,second.centerY())
            SystemClock.sleep(160)
            dragRow(MotionEvent.ACTION_UP,second.centerY())
            SystemClock.sleep(400)
            ui{assertTrue("长按排序",bounds(extra+4).top>bounds(extra+12).top)}
            click(46)
            ui{assertEquals(first.top,bounds(extra+4).top)}
            click(extra+1)
            ui{
                val info=EditorInfo()
                val input=requireNotNull(view.onCreateInputConnection(info))
                assertEquals(android.text.InputType.TYPE_CLASS_NUMBER,info.inputType and android.text.InputType.TYPE_MASK_CLASS)
                input.commitText("-3.5",1)
                input.performEditorAction(EditorInfo.IME_ACTION_DONE)
            }
            SystemClock.sleep(400)
            click(extra+3)
            ui{assertNull(node(extra+1))}
            click(46)
            ui{assertNotNull(node(extra+1))}
            click(24)
            click(25)
            click(22)
            click(43)
            ui{assertTrue(node(43)!!.isSelected)}
            click(43)
            click(21)
            click(23)
            capture("bench")
            ui{assertEquals(2,view.backend)}
            click(5)
            capture("software")
            ui{assertEquals(1,view.backend)}
            click(6)
            capture("night")
            display.resize(2160,1080,420)
            SystemClock.sleep(700)
            capture("land")
            click(5)
            capture("recovered")
            ui{assertEquals("Vulkan 恢复",2,view.backend)}
            click(24)
            click(20)
            click(2000)
            capture("blueprint-night-land")
            ui{dialog.dismiss()}
            waitFor("旧窗口代次未退出"){Bridge.action(0,-5)==0}
            // 轮换真实 Android 窗口和 Surface，验证 Render 线程最终退出。
            repeat(100){index->
                ui{
                    dialog=Presentation(context,display.display)
                    view=RustView(dialog.context,1)
                    dialog.setContentView(view)
                    dialog.window!!.setLayout(380,144)
                    dialog.show()
                }
                waitFor("第 $index 个窗口未绘制"){var ready=false;ui{ready=view.backend==1};ready}
                ui{dialog.dismiss()}
                waitFor("第 $index 个窗口未销毁"){Bridge.action(0,-5)==0}
            }
            waitFor("渲染线程未结束"){Thread.getAllStackTraces().keys.none{it.name=="TouchRender" && it.isAlive}}
            Log.i("TouchP0","100 Presentation windows released, render threads=0")
            repeat(2){Bridge.action(0,-9)}
            if(Bridge.snapshot(0,1).isNotEmpty())Log.i("TouchP0","editor retained")
            waitFor("窗口未释放"){Bridge.action(0,-5)==0}
            assertEquals(1,Bridge.action(0,-7))
        }finally{
            ui{runCatching{dialog.dismiss()}}
            display.release()
            reader.close()
            thread.quitSafely()
            context.stopService(service)
        }
        waitFor("服务未释放"){Bridge.action(0,-7)==0}
    }

    // 经过系统 UiAutomation 读取实际主屏窗口，验证虚拟子节点的跨进程服务接口。
    @Test fun systemReader(){
        val automation=inst.uiAutomation
        // 部分 ROM 会挂起后台 startActivitySync，改由测试宿主启动并限时等待主窗口。
        val monitor=inst.addMonitor(MainActivity::class.java.name,null,false)
        val activity=try {
            val name=ComponentName(context,MainActivity::class.java).flattenToString()
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("am start -n $name")).use { it.readBytes() }
            requireNotNull(monitor.waitForActivityWithTimeout(8000)){"主页面未启动"}
        } finally {
            inst.removeMonitor(monitor)
        }
        fun find(n:AccessibilityNodeInfo?,title:String):AccessibilityNodeInfo?{
            if(n==null||n.packageName!=context.packageName)return null
            if(n.contentDescription?.toString()==title)return n
            for(i in 0 until n.childCount)find(n.getChild(i),title)?.let{return it}
            return null
        }
        fun node(title:String):AccessibilityNodeInfo {
            var result:AccessibilityNodeInfo?=null
            waitFor("系统读屏节点 $title"){
                val root = automation.rootInActiveWindow
                if (root?.packageName == context.packageName) root.refresh()
                result = find(root,title)
                result != null
            }
            return requireNotNull(result)
        }
        try {
            // 兼容同一个测试进程先完成横屏和绘制用例。
            repeat(2){if(Bridge.action(0,-9)!=0)inst.runOnMainSync{RustView.refreshAll()}}
            // 新建任务后停在未分类，读屏必须先回到示例分组。
            waitFor("示例页面未获得焦点"){ activity.hasWindowFocus() }
            inst.runOnMainSync { RustView.refreshAll() }
            assertTrue(node("P0 示例").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val task=node("计时示例")
            val event=automation.executeAndWaitForEvent({
                assertTrue(task.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS))
            },{it.packageName==context.packageName && it.eventType==AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED},3000)
            assertEquals("计时示例",event.contentDescription.toString())
            assertTrue(task.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val sw=node("启用")
            assertTrue(sw.isCheckable && sw.isChecked)
            assertTrue(sw.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitFor("选中状态未刷新"){find(automation.rootInActiveWindow,"启用")?.isChecked==false}
            node("启用").performAction(AccessibilityNodeInfo.ACTION_CLICK)
            SystemClock.sleep(250)
            node("返回上一级").performAction(AccessibilityNodeInfo.ACTION_CLICK)
            node("新增任务")
            Log.i("TouchP0","UiAutomation focus, click, switch, back OK")
        } finally {
            inst.runOnMainSync{activity.finish()}
            waitFor("Activity 窗口未回收"){Bridge.action(0,-5)==0}
        }
    }

    @Test fun resourceChurn(){
        val initial=Bridge.action(0,-5)
        assertEquals(0L,Bridge.attach(999,0,0))
        repeat(100){i->
            val id=Bridge.attach(1,1,0)
            val reader=ImageReader.newInstance(296,104,PixelFormat.RGBA_8888,3)
            try{
                assertEquals(1,Bridge.draw(id,reader.surface,296,104,2f,1f,i%2,0))
                if(i==0)reader.acquireLatestImage()!!.use { assertEquals(296,it.width) }
            }finally{
                Bridge.release(id)
                reader.close()
            }
            assertEquals(0,Bridge.action(id,1001))
        }
        assertEquals(0,Bridge.action(0,-8))
        assertEquals(initial,Bridge.action(0,-5))
        Log.i("TouchP0","100 surfaces released, remaining=0")
    }
    @Test fun overlays(){
        val i=Intent(context,CounterService::class.java).putExtra("overlay",true)
        try{
            context.startForegroundService(i)
            waitFor("双浮层未挂载"){Bridge.action(0,-5)==2}
            SystemClock.sleep(1150)
            val runs=Bridge.action(0,-6)
            context.startService(i)
            SystemClock.sleep(200)
            assertEquals(runs,Bridge.action(0,-6))
            assertEquals(2,Bridge.action(0,-5))
            context.startService(i.setAction("close"))
            waitFor("浮层未回收"){Bridge.action(0,-5)==0}
        }finally{context.stopService(i)}
        waitFor("计时未结束"){Bridge.action(0,-7)==0}
    }
}
