package org.touchtool.next

import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.os.*
import android.view.*

/** 原版区域标记：固定 10px 居中描边，视图边缘裁切，保留 500ms 后按系统缺省时长淡出。 */
internal object TaskMark {
    internal class Border(context:Context): View(context) {
        private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color=if(resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
                0xfff2f2f2.toInt() else 0xffcfcfcf.toInt()
            strokeWidth=10f
            strokeJoin=Paint.Join.ROUND
            strokeCap=Paint.Cap.ROUND
            style=Paint.Style.STROKE
        }
        override fun onDraw(canvas:Canvas) {
            canvas.drawRect(0f,0f,width.toFloat(),height.toFloat(),pen)
        }
    }

    // 不获取焦点、不接收触摸，不允许副屏任务回退到主屏定位。
    fun show(service:ScreenSampleService,display:Display,bounds:IntArray){
        if(bounds.size!=4 || bounds[0]>=bounds[2] || bounds[1]>=bounds[3])return
        Handler(Looper.getMainLooper()).post {
            if(service!==ScreenSampleService.active || !display.isValid)return@post
            runCatching {
                val kind=WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                val c=when {
                    display.displayId==0->service
                    Build.VERSION.SDK_INT>=30->service.createDisplayContext(display).createWindowContext(kind,null)
                    else->return@post
                }
                val wm=c.getSystemService(WindowManager::class.java)
                val border=Border(c)
                val lp=WindowManager.LayoutParams(bounds[2]-bounds[0],bounds[3]-bounds[1],kind,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply{
                    gravity=Gravity.TOP or Gravity.LEFT
                    x=bounds[0];y=bounds[1]
                    if(Build.VERSION.SDK_INT>=28)layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                wm.addView(border,lp)
                border.postDelayed({
                    border.animate().alpha(0f).withEndAction{runCatching{wm.removeViewImmediate(border)}}
                },500)
            }
        }
    }
}
