package org.touchtool.next

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Point
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 仅显式选择 selfSample 且外部已授权时运行。只取自有页面一次，图像不写文件。 */
class SelfSampleDeviceTest {
    @get:Rule val foreground = ForegroundRenderRule()

    @Test fun sampleAndReplay() {
        val inst = InstrumentationRegistry.getInstrumentation()
        if (InstrumentationRegistry.getArguments().getString("selfSample") != "true") {
            // 普通回归也检查未授权的预览不可投递空轨迹。
            assertNull(SampleGesture.build(JSONArray(),Point(1,1)))
            return
        }
        val host = foreground.activity
        val received = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val sample = CountDownLatch(1)
        val color = Color.rgb(43,121,165)
        val label = "Rust取样验证"
        lateinit var view: View
        inst.runOnMainSync {
            view = View(host).apply {
                setBackgroundColor(color)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                contentDescription = label
                setOnTouchListener { _,event ->
                    if (event.actionMasked==MotionEvent.ACTION_UP &&
                        event.x in width*.48f..width*.52f && event.y in height*.48f..height*.52f)
                        received.countDown()
                    true
                }
            }
            host.setContentView(view)
        }
        var service: ScreenSampleService?=null
        val until=SystemClock.uptimeMillis()+16000L
        while (service==null && SystemClock.uptimeMillis()<until) {
            SystemClock.sleep(100)
            inst.runOnMainSync { service=ScreenSampleService.active }
        }
        val active=checkNotNull(service)
        fun ownWindow()=host.hasWindowFocus() && view.isShown && view.width>0 &&
            active.rootInActiveWindow?.packageName==host.packageName
        var bitmap: Bitmap?=null
        var center=Point()
        SystemClock.sleep(500)
        inst.runOnMainSync {
            check(ownWindow())
            val location=IntArray(2)
            view.getLocationOnScreen(location)
            center=Point(location[0]+view.width/2,location[1]+view.height/2)
            check(active.boundsTree().toString().contains(label))
            active.capture { bitmap=it;sample.countDown() }
        }
        assertTrue(sample.await(3,TimeUnit.SECONDS))
        val frame=checkNotNull(bitmap)
        val size=Point(frame.width,frame.height)
        val pixel=try { frame.getPixel(center.x,center.y) } finally { frame.recycle() }
        assertTrue(kotlin.math.abs(Color.blue(pixel)-Color.blue(color))<8 &&
            kotlin.math.abs(Color.red(pixel)-Color.red(color))<8 &&
            kotlin.math.abs(Color.green(pixel)-Color.green(color))<8)
        val (x,y)=center.x to center.y
        val path=JSONArray("[[0,0,${x-20},$y,0],[90,0,$x,$y,1]]")
        inst.runOnMainSync {
            check(ownWindow())
            check(SampleGesture.replay(active,path,size,::ownWindow,complete={completed.countDown()}))
        }
        assertTrue(completed.await(3,TimeUnit.SECONDS))
        assertTrue(received.await(3,TimeUnit.SECONDS))
        android.util.Log.i("TouchP0","Self sample: own node, center RGB and replay ACTION_UP verified")
    }
}
