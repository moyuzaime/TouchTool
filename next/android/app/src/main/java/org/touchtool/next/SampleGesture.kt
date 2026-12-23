package org.touchtool.next

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Point
import org.json.JSONArray

/** 仅对用户明确选择的一条轨迹生成一次系统手势。未完成、过长、越界的手势不投递。 */
internal object SampleGesture {
    private class Stroke(val start: Long, val path: Path)
    fun build(points: JSONArray, size: Point): GestureDescription? {
        if (points.length() !in 2..8192) return null
        val active = mutableMapOf<Int, Stroke>()
        val builder = GestureDescription.Builder()
        var count = 0
        var last = 0L
        for (i in 0 until points.length()) {
            val p = points.getJSONArray(i)
            val t = p.getLong(0)
            val id = p.getInt(1)
            val x = p.getInt(2)
            val y = p.getInt(3)
            if (t !in last..GestureDescription.getMaxGestureDuration() || x !in 0 until size.x || y !in 0 until size.y) return null
            last=t
            val stroke=active.getOrPut(id){ Stroke(t,Path().apply { moveTo(x.toFloat(),y.toFloat()) }) }
            stroke.path.lineTo(x.toFloat(),y.toFloat())
            if (p.getInt(4)==1) {
                if (++count > GestureDescription.getMaxStrokeCount()) return null
                builder.addStroke(GestureDescription.StrokeDescription(stroke.path,stroke.start,(t-stroke.start).coerceAtLeast(1L)))
                active.remove(id)
            }
        }
        return if (active.isEmpty() && count > 0) builder.build() else null
    }

    // 单次录入按各帧间隔衔接笔画。相同坐标保持触点，某指抬起后其余手指继续。
    @android.annotation.TargetApi(26)
    fun timeline(points: JSONArray, size: Point): List<GestureDescription> {
        if (build(points,size) == null) return emptyList()
        val last = mutableMapOf<Int,Point>()
        val active = mutableMapOf<Int,GestureDescription.StrokeDescription>()
        val gestures = mutableListOf<GestureDescription>()
        var previous = 0L
        var first = 0
        while (first < points.length()) {
            val time = points.getJSONArray(first).getLong(0)
            val builder = GestureDescription.Builder()
            val seen=mutableSetOf<Int>()
            val before=active.keys.toSet()
            while (first < points.length()) {
                val row = points.getJSONArray(first)
                val id = row.getInt(1)
                if (row.getLong(0) != time || !seen.add(id)) break
                val to = Point(row.getInt(2),row.getInt(3))
                val from = last[id] ?: Point(to)
                // 原版连续笔画不能起止重合；紧贴右边界时改向左偏 1px。
                if (from==to && size.x>1) to.x+=if(to.x==size.x-1)-1 else 1
                val more = row.getInt(4)==0
                val path = Path().apply {
                    moveTo(from.x.toFloat(),from.y.toFloat())
                    lineTo(to.x.toFloat(),to.y.toFloat())
                }
                val duration = (time-previous).coerceAtLeast(1L)
                val stroke = active.remove(id)?.continueStroke(path,0L,duration,more)
                    ?: GestureDescription.StrokeDescription(path,0L,duration,more)
                if (more) {
                    active[id]=stroke
                    last[id]=to
                } else last.remove(id)
                builder.addStroke(stroke)
                first++
            }
            if (!seen.containsAll(before)) return emptyList()
            gestures.add(builder.build())
            previous=time
        }
        return gestures
    }

    // 点击取点使用单笔画。轨迹录入才分帧投递，避免系统把用户要求的 50ms 点击拆成两次。
    internal fun steps(points:JSONArray,size:Point,pointTap:Boolean):List<GestureDescription> {
        if (pointTap || android.os.Build.VERSION.SDK_INT < 26) return listOfNotNull(build(points,size))
        return timeline(points,size)
    }
    fun replay(service: AccessibilityService, points: JSONArray, size: Point, valid: () -> Boolean, complete: () -> Unit, success: () -> Unit = {}, pointTap: Boolean=false): Boolean = runCatching {
        val steps = steps(points,size,pointTap)
        if (steps.isEmpty()) return false
        fun send(index: Int): Boolean = valid() && service.dispatchGesture(steps[index],object : AccessibilityService.GestureResultCallback(){
            override fun onCompleted(gestureDescription: GestureDescription) {
                if (index==steps.lastIndex) {
                    if (valid()) runCatching { success() }
                    complete()
                } else if (!runCatching { send(index+1) }.getOrDefault(false)) complete()
            }
            override fun onCancelled(gestureDescription: GestureDescription) = complete()
        },null)
        send(0)
    }.getOrDefault(false)
}
