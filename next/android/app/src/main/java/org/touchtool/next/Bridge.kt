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
    external fun task(code:Int,value:String=""):String
    external fun attach(abi: Int, role: Int, display: Int): Long
    external fun release(id: Long)
    external fun action(id: Long, code: Int, x: Float = 0f, y: Float = 0f, span: Float = 0f): Int
    external fun appData(id:Long,json:String):Int
    external fun gamepad(id:Long,payload:String):Int
    external fun screenResult(id:Long,value:String):Int
    external fun iconResult(id:Long,payload:String):Int
    external fun modelResult(value:String):Int
    external fun fieldResult(value:String):Int
    external fun snapshot(id: Long, what: Int): String
    external fun edit(id: Long, text: String, a: Int, b: Int, c: Int, e: Int): Long
    external fun draw(id: Long, surface: Surface, w: Int, h: Int, density: Float, font: Float, night: Int, accent: Int): Int

    // Rust 传入图标资源名和像素边界，Android 只栅格化原版矢量资源。
    @Volatile internal var resources: android.content.res.Resources? = null
    internal val icons = mapOf(
        "content_paste" to R.drawable.icon_content_paste,
        "copy" to R.drawable.icon_copy,
        "swap_horiz" to R.drawable.icon_swap_horiz,
        "radio_button_unchecked" to R.drawable.icon_radio_button_unchecked,
        "add" to R.drawable.icon_add,
        "apps" to R.drawable.icon_apps,
        "arrow_back" to R.drawable.icon_arrow_back,
        "content_copy" to R.drawable.icon_content_copy,
        "delete" to R.drawable.icon_delete,
        "edit" to R.drawable.icon_edit,
        "keyboard_arrow_down" to R.drawable.icon_keyboard_arrow_down,
        "lock" to R.drawable.icon_lock,
        "lock_open" to R.drawable.icon_lock_open,
        "more_horiz" to R.drawable.icon_more_horiz,
        "play_arrow" to R.drawable.icon_play_arrow,
        "redo" to R.drawable.icon_redo,
        "refresh" to R.drawable.icon_refresh,
        "save" to R.drawable.icon_save,
        "search" to R.drawable.icon_search,
        "stop" to R.drawable.icon_stop,
        "symptoms" to R.drawable.icon_symptoms,
        "toast" to R.drawable.icon_toast,
        "undo" to R.drawable.icon_undo,
        "visibility" to R.drawable.icon_visibility,
        "visibility_off" to R.drawable.icon_visibility_off,
        "waving_hand" to R.drawable.icon_waving_hand,
    )

    private val cache = object : LruCache<String, ByteArray>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }

    // 彩色图标不挤占字形缓存，照片 UUID 与包名均参与尺寸键。
    private val imageCache = object : LruCache<String, ByteArray>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }

    // 负字号仅用于图标。文字即使以 app: 或 photo: 开头也按普通字形处理。
    fun glyphs(value: String, w: Int, h: Int, size: Int): ByteArray {
        val key = "$w/$h/$size/$value"
        val colorIcon = size < 0 && (value.startsWith("app:") || value.startsWith("photo:"))
        val target = if (colorIcon) imageCache else cache
        target.get(key)?.let { return it }
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = kotlin.math.abs(size.toFloat())
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            color = Color.WHITE
        }
        val config = if (colorIcon) Bitmap.Config.ARGB_8888 else Bitmap.Config.ALPHA_8
        val bitmap = Bitmap.createBitmap(w, h, config)
        val text = TextUtils.ellipsize(value.replace('\n',' '), paint, w.toFloat(), TextUtils.TruncateAt.END).toString()
        if (size < 0) {
            val icon = if(value.startsWith("app:")) AppPickerBridge.icon(value.removePrefix("app:"))
                else if(value.startsWith("photo:")) ShortcutBridge.photo(value)
                else requireNotNull(resources).getDrawable(actionIcons[value] ?: icons.getValue(value), null)
            icon.setBounds(0,0,w,h)
            icon.draw(Canvas(bitmap))
        } else Canvas(bitmap).drawText(text, (w - paint.measureText(text)) / 2, (h - paint.ascent() - paint.descent()) / 2, paint)
        val bytes = ByteArray(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(ByteBuffer.wrap(bytes))
        val stride = bitmap.rowBytes
        bitmap.recycle()
        // copyPixelsToBuffer 保留原生 RGBA 预乘格式，只剔除行尾填充。
        val row = if (colorIcon) w * 4 else w
        val out = if (stride == row) bytes else ByteArray(row*h).also { result ->
            repeat(h) { bytes.copyInto(result, it*row, it*stride, it*stride+row) }
        }
        if (colorIcon || value.length <= 100) target.put(key,out)
        return out
    }
    fun trim() { cache.evictAll(); imageCache.evictAll() }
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
