package org.touchtool.next

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.icu.text.Transliterator
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.text.Collator
import java.util.Locale
import java.util.concurrent.Executors

/** 仅在工作线程读取系统目录。筛选、排序、勾选和回写均由 Rust 负责。 */
@Suppress("DEPRECATION")
internal object AppPickerBridge {
    private const val ANDROID = "http://schemas.android.com/apk/res/android"
    private const val COMMON = "top.bogey.common"
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var app: Context? = null

    fun init(context: Context) { app = context.applicationContext }

    // 请求编号随弹层一起更新，过期结果由 Rust 丢弃。
    fun load(context: Context, request: String, done: (String) -> Unit) {
        val ctx = context.applicationContext
        app = ctx
        io.execute {
            val args = runCatching { JSONObject(request) }.getOrNull() ?: return@execute
            val reply = JSONObject().put("id", args.getLong("id"))
            val rows = runCatching {
                val pkg = args.getString("pkg")
                val kind = args.getString("kind")
                if (pkg.isEmpty()) applications(ctx, kind) else activities(ctx.packageManager, pkg, kind)
            }.getOrElse { JSONArray() }
            val data = reply.put("rows", rows).toString()
            main.post { done(data) }
        }
    }

    // 彩色图标由 Bridge 缓存，卸载中的包使用系统缺省图标。
    fun icon(name: String): Drawable {
        val ctx = app ?: return ColorDrawable(0)
        val pm = ctx.packageManager
        return runCatching {
            if (name.contains('/')) pm.getActivityIcon(ComponentName(name.substringBefore('/'), name.substringAfter('/')))
            else pm.getApplicationIcon(if (name == COMMON) ctx.packageName else name)
        }.getOrElse { pm.defaultActivityIcon }
    }

    private fun launch(pkg: String? = null) = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
    private fun send(pkg: String? = null) = Intent(Intent.ACTION_SEND).setType("*/*").setPackage(pkg)

    // 拼音按字分隔，供目录共用的全拼、首字母匹配函数使用。
    private val transliterator by lazy {
        if (Build.VERSION.SDK_INT >= 29) runCatching {
            Transliterator.getInstance("Han-Latin; NFD; [:Nonspacing Mark:] Remove; NFC; Lower")
        }.getOrNull() else null
    }
    private fun pinyin(text: String): String {
        if (Build.VERSION.SDK_INT < 29 || text.none { it in '\u3400'..'\u9fff' }) return ""
        return transliterator?.transliterate(text)?.trim()?.replace(' ', ',') ?: ""
    }

    // 某些系统单独限制安装包列表。合并系统公开的桌面和设置入口，不推断不可见包。
    private fun visible(pm: PackageManager, intent: Intent): List<ActivityInfo> =
        runCatching { pm.queryIntentActivities(intent, PackageManager.MATCH_ALL).mapNotNull { it.activityInfo } }
            .getOrDefault(emptyList())

    private fun applications(ctx: Context, kind: String): JSONArray {
        val pm = ctx.packageManager
        val sendTargets = if (kind == "send") visible(pm, send()) else emptyList()
        val filter = when (kind) {
            "send" -> sendTargets.map { it.packageName }.toSet()
            "shortcut" -> shortcuts(pm, null).map { it.pkg }.toSet()
            else -> null
        }
        val entries = linkedMapOf<String, JSONObject>()
        fun include(info: ApplicationInfo?, activities: Boolean) {
            val pkg = info?.packageName ?: return
            if (pkg == ctx.packageName || (filter != null && pkg !in filter)) return
            val known = entries[pkg]
            if (known != null) {
                if (activities) known.put("activities", true)
                return
            }
            val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
            val phonetic = runCatching { pinyin(label) }.getOrDefault("")
            entries[pkg] = JSONObject().put("name", pkg).put("label", label).put("pinyin", phonetic)
                .put("system", info.flags and ApplicationInfo.FLAG_SYSTEM != 0)
                .put("activities", activities)
        }
        val installed = runCatching { pm.getInstalledPackages(PackageManager.GET_ACTIVITIES) }.getOrDefault(emptyList())
        for (item in installed) include(item.applicationInfo, !item.activities.isNullOrEmpty())
        val launchers = visible(pm, launch())
        val settings = visible(pm, Intent(Settings.ACTION_SETTINGS))
        for (activity in launchers + settings + sendTargets) include(activity.applicationInfo, true)
        return JSONArray(entries.values.toList())
    }

    private fun activities(pm: PackageManager, pkg: String, kind: String): JSONArray {
        val launchers = visible(pm, launch(pkg))
        val launcher = launchers.firstOrNull()?.name
        val rows = mutableListOf<JSONObject>()
        fun add(info: ActivityInfo?, name: String, title: String) {
            rows.add(JSONObject().put("label", title).put("name", name)
                .put("icon", info?.let { it.packageName + "/" + it.name } ?: "")
                .put("launcher", launcher == name).put("exported", info?.exported ?: true))
        }
        when (kind) {
            "send" -> pm.queryIntentActivities(send(pkg), PackageManager.MATCH_ALL).forEach {
                add(it.activityInfo, it.activityInfo.name, it.loadLabel(pm).toString())
            }
            "shortcut" -> shortcuts(pm, pkg).forEach {
                val info = runCatching { pm.getActivityInfo(ComponentName(pkg, it.cls), 0) }.getOrNull()
                add(info, it.uri, it.label)
            }
            else -> {
                val declared = runCatching {
                    pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES).activities.orEmpty().toList()
                }.getOrDefault(emptyList())
                val fallback = if (declared.isEmpty()) {
                    launchers + visible(pm, Intent(Settings.ACTION_SETTINGS).setPackage(pkg))
                } else emptyList()
                (declared + fallback).distinctBy { it.name }.forEach {
                    add(it, it.name, runCatching { it.loadLabel(pm).toString() }.getOrDefault(it.name))
                }
            }
        }
        val byName = Collator.getInstance(Locale.CHINA)
        return JSONArray(rows.sortedWith { a, b -> byName.compare(a.getString("name"), b.getString("name")) })
    }

    private data class Shortcut(val pkg: String, val cls: String, val label: String, val uri: String)

    // 与 test 一样读取启动 Activity 声明的静态快捷方式，不执行外部 Intent。
    private fun shortcuts(pm: PackageManager, pkg: String?): List<Shortcut> {
        val result = mutableListOf<Shortcut>()
        val flags = PackageManager.MATCH_ALL or PackageManager.GET_META_DATA or PackageManager.MATCH_UNINSTALLED_PACKAGES
        for (resolved in pm.queryIntentActivities(launch(pkg), flags)) {
            val info = resolved.activityInfo
            runCatching {
                info.loadXmlMetaData(pm, "android.app.shortcuts")?.use { xml ->
                    fun attr(name: String) = xml.getAttributeValue(ANDROID, name)
                    var enabled = false
                    var label: String? = null
                    var cls: String? = null
                    var uri: String? = null
                    var intent: Intent? = null
                    while (xml.next() != XmlPullParser.END_DOCUMENT) {
                        if (xml.eventType == XmlPullParser.START_TAG) when (xml.name) {
                            "shortcut" -> {
                                enabled = xml.getAttributeBooleanValue(ANDROID, "enabled", true)
                                cls = null
                                uri = null
                                val res = xml.getAttributeResourceValue(ANDROID, "shortcutShortLabel", 0)
                                    .takeIf { it != 0 } ?: xml.getAttributeResourceValue(ANDROID, "shortcutLongLabel", 0)
                                label = if (res == 0) null else runCatching {
                                    pm.getResourcesForApplication(info.packageName).getString(res)
                                }.getOrNull() ?: attr("shortcutId")
                            }
                            "intent" -> {
                                val target = attr("targetClass") ?: attr("targetActivity")?.replace('$', '_')
                                cls = target
                                intent = Intent().apply {
                                    action = attr("action")
                                    if (target != null) attr("targetPackage")?.let { setClassName(it, target) }
                                    attr("data")?.let { data = Uri.parse(it) }
                                }
                            }
                            "extra" -> attr("name")?.let { key -> attr("value")?.let { intent?.putExtra(key, it) } }
                            "categories" -> attr("name")?.let { intent?.addCategory(it) }
                        } else if (xml.eventType == XmlPullParser.END_TAG) when (xml.name) {
                            "intent" -> {
                                uri = intent?.toUri(Intent.URI_INTENT_SCHEME)
                                intent = null
                            }
                            "shortcut" -> if (enabled && cls != null && uri != null) {
                                result.add(Shortcut(info.packageName, cls, label ?: cls, uri))
                            }
                        }
                    }
                }
            }
        }
        return result
    }
}
