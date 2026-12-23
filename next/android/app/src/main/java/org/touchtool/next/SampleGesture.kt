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

    // 长时间未收到移动事件视为原地停留。Android 8 起连续笔画在停顿前后保持同一触点。
    @android.annotation.TargetApi(26)
    fun timeline(points: JSONArray, size: Point): List<GestureDescription> {
        val fallback = build(points,size) ?: return emptyList()
        val frames = (0 until points.length()).map { points.getJSONArray(it) }.groupBy { it.getLong(0) }
        val times = frames.keys.toList()
        val cuts = sortedSetOf(0L,times.last())
        for ((a,b) in times.zipWithNext()) {
            if (b-a >= 120L) {
                cuts.add(a)
                cuts.add(b-16)
            }
        }
        if (cuts.size<=2) return listOf(fallback)
        val fingers = frames.values.flatten().groupBy { it.getInt(1) }
        val continuing = mutableMapOf<Int, GestureDescription.StrokeDescription>()
        val gestures = mutableListOf<GestureDescription>()
        for ((a,b) in cuts.zipWithNext()) {
            val builder = GestureDescription.Builder()
            var used = false
            for ((id,rows) in fingers) {
                val begin = maxOf(a,rows.first().getLong(0))
                val end = minOf(b,rows.last().getLong(0))
                if (begin >= end) continue
                val from = rows.last { it.getLong(0) <= begin }
                val path = Path()
                path.moveTo(from.getInt(2).toFloat(),from.getInt(3).toFloat())
                for (row in rows) if (row.getLong(0) > begin && row.getLong(0) <= end) {
                    path.lineTo(row.getInt(2).toFloat(),row.getInt(3).toFloat())
                }
                val more = rows.last().getLong(0)>end
                val stroke = continuing.remove(id)?.continueStroke(path,begin-a,end-begin,more)
                    ?: GestureDescription.StrokeDescription(path,begin-a,end-begin,more)
                if (more) continuing[id]=stroke
                builder.addStroke(stroke)
                used = true
            }
            if (!used) return listOf(fallback)
            gestures.add(builder.build())
        }
        return gestures
    }

    fun replay(service: AccessibilityService, points: JSONArray, size: Point, valid: () -> Boolean, complete: () -> Unit): Boolean = runCatching {
        val steps = if (android.os.Build.VERSION.SDK_INT >= 26) timeline(points,size) else listOfNotNull(build(points,size))
        if (steps.isEmpty()) return false
        fun send(index: Int): Boolean = valid() && service.dispatchGesture(steps[index],object : AccessibilityService.GestureResultCallback(){
            override fun onCompleted(gestureDescription: GestureDescription) {
                if (index == steps.lastIndex || !runCatching { send(index+1) }.getOrDefault(false)) complete()
            }
            override fun onCancelled(gestureDescription: GestureDescription) = complete()
        },null)
        send(0)
    }.getOrDefault(false)
}
