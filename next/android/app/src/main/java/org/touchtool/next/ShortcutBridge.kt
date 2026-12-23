package org.touchtool.next

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.widget.Toast
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.Executors

/** Rust 决定针脚和任务目标，桥只负责系统媒体、应用图标和固定快捷方式请求。 */
internal object ShortcutBridge {
    private const val PICK = 0x49a1
    private const val OPEN = "org.touchtool.next.OPEN_BLUEPRINT"
    private const val TOKEN = "blueprintToken"
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val images = LruCache<String, Bitmap>(48)
    private val targets = mutableMapOf<String, String>()
    private val tokens = mutableMapOf<String, String>()
    private data class Pending(val owner: WeakReference<Activity>, val id: Long, val direct: Boolean, val done: (String) -> Unit)
    private var pending: Pending? = null

    private fun toast(context: Context, message: String) =
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    // 仅接受本进程为该目标生成的随机令牌。P0 内存任务失效后不按标题或列表下标猜测。
    fun launch(intent: Intent?): String? {
        if (intent?.action != OPEN) return null
        val token = intent.getStringExtra(TOKEN) ?: return null
        intent.removeExtra(TOKEN)
        return targets[token]
    }

    fun photo(key: String): Drawable {
        val image = images.get(key) ?: return ColorDrawable(Color.TRANSPARENT)
        return BitmapDrawable(Bridge.resources, image)
    }

    @Suppress("DEPRECATION")
    fun request(context: Context, command: Int, value: String, done: (String) -> Unit) {
        val args = runCatching { JSONObject(value) }.getOrNull() ?: return
        val id = args.getLong("id")
        fun reply(close: Boolean) = done(JSONObject().put("id", id).put("close", close).toString())
        when (command) {
            88 -> {
                if (args.getBoolean("pin")) {
                    val supported = Build.VERSION.SDK_INT >= 26 && runCatching {
                        context.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported == true
                    }.getOrDefault(false)
                    if (!supported) {
                        toast(context, "当前设备不支持创建快捷方式")
                        reply(true)
                        return
                    }
                    toast(context, "请选择一个图标")
                }
                AppPickerBridge.load(context, value, done)
            }
            89 -> {
                val direct = args.optBoolean("direct")
                val owner = context as? Activity ?: return reply(direct)
                val intent = if (Build.VERSION.SDK_INT >= 33) {
                    Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
                } else {
                    Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
                }
                pending = Pending(WeakReference(owner), id, direct, done)
                runCatching { owner.startActivityForResult(intent, PICK) }.onFailure {
                    pending = null
                    reply(direct)
                }
            }
            90 -> {
                val ok = Build.VERSION.SDK_INT >= 26 && runCatching { pin(context, args) }.getOrDefault(false)
                if (!ok) toast(context, "创建快捷方式失败")
                reply(true)
            }
        }
    }

    // 先读取边界再采样，避免用户选择大图时解码整张相片。
    fun result(owner: Activity, code: Int, status: Int, data: Intent?): Boolean {
        if (code != PICK) return false
        val source = pending ?: return true
        pending = null
        if (source.owner.get() !== owner) return true
        val uri = data?.data
        fun cancel() = source.done(JSONObject().put("id", source.id).put("close", source.direct).toString())
        if (status != Activity.RESULT_OK || uri == null || uri.scheme != "content") {
            cancel()
            return true
        }
        val resolver = owner.applicationContext.contentResolver
        io.execute {
            val image = runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                if (opts.outWidth <= 0 || opts.outHeight <= 0) return@runCatching null
                opts.inJustDecodeBounds = false
                opts.inSampleSize = 1
                while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 256) {
                    opts.inSampleSize *= 2
                }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            }.getOrNull()
            main.post {
                if (image != null && !owner.isDestroyed) {
                    val key = "photo:" + UUID.randomUUID()
                    images.put(key, image)
                    source.done(JSONObject().put("id", source.id).put("photo", key).toString())
                } else if (!owner.isDestroyed) cancel()
            }
        }
        return true
    }

    @android.annotation.TargetApi(26)
    private fun pin(context: Context, args: JSONObject): Boolean {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return false
        if (!manager.isRequestPinShortcutSupported) return false
        val task = args.getLong("task")
        val card = args.getInt("card")
        if (task <= 0 || card < 0) return false
        val name = args.getString("icon")
        val preset = name.startsWith("icon_")
        val drawable = when {
            name.startsWith("app:") -> AppPickerBridge.icon(name.removePrefix("app:"))
            name.startsWith("photo:") -> BitmapDrawable(context.resources, images.get(name) ?: return false)
            preset -> context.getDrawable(actionIcons[name] ?: return false)?.mutate()?.apply { setTint(Color.BLACK) }
            else -> null
        } ?: return false
        val size = minOf(manager.iconMaxWidth, manager.iconMaxHeight).coerceIn(1, 256)
        val image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val padding = if (preset) size / 8 else 0
        drawable.setBounds(padding, padding, size - padding, size - padding)
        drawable.draw(Canvas(image))
        val target = JSONObject().put("launch", task).put("card", card).toString()
        val token = tokens.getOrPut(target) { UUID.randomUUID().toString() }
        val intent = Intent(context, MainActivity::class.java).setAction(OPEN)
            .putExtra(TOKEN, token).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val info = ShortcutInfo.Builder(context, "blueprint_$token")
            .setShortLabel(args.getString("title").ifEmpty { "点击助手" })
            .setIcon(Icon.createWithBitmap(image))
            .setIntent(intent)
            .build()
        if (!manager.requestPinShortcut(info, null)) return false
        targets[token] = target
        return true
    }
}
