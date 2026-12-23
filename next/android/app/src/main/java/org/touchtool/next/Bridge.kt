package org.touchtool.next

import android.graphics.*
import android.os.*
import android.view.Surface
import android.text.TextUtils
import android.text.TextPaint
import android.util.LruCache
import java.nio.ByteBuffer

/** 仅在渲染线程上栅格化系统字体，布局、颜色和业务状态均由 Rust 决定。 */
object Bridge {
    init { System.loadLibrary("touch_core") }
    external fun attach(abi: Int, role: Int, display: Int): Long
    external fun release(id: Long)
    external fun action(id: Long, code: Int, x: Float = 0f, y: Float = 0f, span: Float = 0f): Int
    external fun snapshot(id: Long, what: Int): String
    external fun edit(id: Long, text: String, a: Int, b: Int, c: Int, e: Int): Long
    external fun draw(id: Long, surface: Surface, w: Int, h: Int, density: Float, font: Float, night: Int, accent: Int): Int

    private val cache = object : LruCache<String, ByteArray>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }

    // 系统字体回退、中文和表情使用同一个透明度掩码。
    fun glyphs(value: String, w: Int, h: Int, size: Int): ByteArray {
        val key = "$w/$h/$size/$value"
        cache.get(key)?.let { return it }
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size.toFloat()
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            color = Color.WHITE
        }
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val text = TextUtils.ellipsize(value.replace('\n',' '), paint, w.toFloat(), TextUtils.TruncateAt.END).toString()
        Canvas(bitmap).drawText(text, (w - paint.measureText(text)) / 2, (h - paint.ascent() - paint.descent()) / 2, paint)
        val bytes = ByteArray(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(ByteBuffer.wrap(bytes))
        val stride = bitmap.rowBytes
        bitmap.recycle()
        val out = if (stride == w) bytes else ByteArray(w*h).also { result ->
            repeat(h) { bytes.copyInto(result, it*w, it*stride, it*stride+w) }
        }
        if (value.length <= 100) cache.put(key,out)
        return out
    }
    fun trim() = cache.evictAll()
}

/** 最后一扇窗口销毁后退出线程，等待 GPU 的工作不会阻塞主线程。 */
internal object Frames {
    private var thread: HandlerThread? = null
    private var users = 0
    fun acquire(): Handler {
        users++
        val owner = thread ?: HandlerThread("TouchRender").apply { start(); thread = this }
        return Handler(owner.looper)
    }
    fun drop(handler: Handler, id: Long, surface: Surface, texture: SurfaceTexture) {
        val last = --users == 0
        handler.post {
            Bridge.release(id)
            surface.release()
            texture.release()
            if (last) Bridge.trim()
        }
        if (last) {
            thread?.quitSafely()
            thread = null
        }
    }
}
