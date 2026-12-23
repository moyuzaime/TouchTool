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
        val longDone=CountDownLatch(1)
        val longUp=CountDownLatch(1)
        var longRun=false
        var twoFingerMoves=0
        var down=0
        var up=0
        var cancelled=0
        var duration=0L
        var firstDown=0L
        var finalX=0f
        val track=ArrayList<FloatArray>()
        val color = Color.rgb(43,121,165)
        val label = "Rust取样验证"
        lateinit var view: View
        inst.runOnMainSync {
            view = View(host).apply {
                setBackgroundColor(color)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                contentDescription = label
                setOnTouchListener { _,event ->
                    if(longRun){
                        for(i in 0 until event.pointerCount)track.add(floatArrayOf(event.getPointerId(i).toFloat(),event.getX(i),event.getY(i)))
                        when(event.actionMasked){
                            MotionEvent.ACTION_DOWN -> firstDown=event.eventTime
                            MotionEvent.ACTION_POINTER_DOWN -> down++
                            MotionEvent.ACTION_POINTER_UP -> up++
                            MotionEvent.ACTION_MOVE -> if(event.pointerCount==2)twoFingerMoves++
                            MotionEvent.ACTION_CANCEL -> cancelled++
                            MotionEvent.ACTION_UP -> {
                                duration=event.eventTime-firstDown
                                finalX=event.x
                                longUp.countDown()
                            }
                        }
                    }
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
        // 4.8 秒共 49 帧。中间停顿半秒，第二指提前抬起，第一指单独继续。
        val strokes=JSONArray()
        val dx=view.width/5
        val dy=view.height/8
        for(i in 0..48){
            val n=if(i in 17..21)16 else i
            fun point(id:Int,px:Int,py:Int,end:Boolean){
                strokes.put(JSONArray().put(i*100).put(id).put(px).put(py).put(if(end)1 else 0))
            }
            point(0,x-dx+2*dx*n/48,y-dy+n*dy/24,i==48)
            if(i<=36)point(1,x+dx-2*dx*n/48,y+dy-n*dy/36,i==36)
        }
        var success=false
        inst.runOnMainSync {
            check(ownWindow())
            longRun=true
            check(SampleGesture.replay(active,strokes,size,::ownWindow,complete={longDone.countDown()},success={success=true}))
        }
        assertTrue("长轨迹未结束",longDone.await(14,TimeUnit.SECONDS))
        assertTrue("双指轨迹被取消",success)
        assertTrue("缺少最终抬手",longUp.await(3,TimeUnit.SECONDS))
        inst.runOnMainSync {
            check(ownWindow())
            longRun=false
            android.util.Log.i("TouchP0","Multi replay: down=$down up=$up moves=$twoFingerMoves cancel=$cancelled elapsed=$duration")
            assertEquals(1,down)
            assertEquals(1,up)
            assertEquals(0,cancelled)
            assertTrue(twoFingerMoves>=15)
            assertTrue(duration in 4500..12000)
            assertTrue(kotlin.math.abs(finalX-(view.width/2+dx))<8)
            // 仅将测试页收到的实际接触点绘成诊断图，不截取系统界面。
            val out=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            val canvas=android.graphics.Canvas(out)
            canvas.drawColor(color)
            val brush=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            for(p in track){
                brush.color=if(p[0]==track.first()[0])Color.WHITE else Color.YELLOW
                canvas.drawCircle(p[1],p[2],6f,brush)
            }
            val dir=java.io.File(host.getExternalFilesDir(null),"p0").apply{mkdirs()}
            java.io.File(dir,"multi-replay.png").outputStream().use{out.compress(Bitmap.CompressFormat.PNG,100,it)}
            out.recycle()
        }
    }
}
