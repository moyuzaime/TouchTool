package org.touchtool.next

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.text.TextPaint
import android.text.TextUtils
import android.widget.*
import java.io.*
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.*
import kotlin.concurrent.thread
import kotlin.math.ceil
import kotlin.math.roundToInt
import org.json.JSONArray

/** 原始尺寸逐带生成 PNG，分享和保存都使用原文件。 */
internal object BlueprintCapture {
    private const val CREATE = 0x6831
    private var pending: File? = null

    fun show(host: Activity, id: Long) {
        val progress = AlertDialog.Builder(host).setMessage("正在按原始尺寸生成截图…").setCancelable(false).show()
        thread(name = "task-capture") {
            val dir = File(host.cacheDir, "captures")
            val file = File(dir, "${UUID.randomUUID()}.png")
            val result = runCatching {
                dir.mkdirs()
                dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis()-86400000L }?.forEach { it.delete() }
                val (width, height) = write(file, Bridge.snapshot(id, 119), host.resources.displayMetrics.density)
                val options = BitmapFactory.Options().apply {
                    inSampleSize = 1
                    while (maxOf(width, height) / inSampleSize > 1080) inSampleSize *= 2
                }
                Triple(width, height, requireNotNull(BitmapFactory.decodeFile(file.path, options)))
            }.getOrNull()
            host.runOnUiThread {
                if (host.isFinishing || host.isDestroyed) return@runOnUiThread
                progress.dismiss()
                if (result == null) {
                    file.delete()
                    Toast.makeText(host, "截图生成失败", Toast.LENGTH_SHORT).show()
                } else preview(host, file, result)
            }
        }
    }

    // 与原预览相同的高度范围和三个操作按钮。
    internal fun preview(host: Activity, file: File, result: Triple<Int, Int, Bitmap>): AlertDialog {
        val (width, height, bitmap) = result
        fun dp(v:Int) = (v * host.resources.displayMetrics.density).roundToInt()
        val content = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16),dp(8),dp(16),dp(16))
            addView(ImageView(host).apply {
                contentDescription = "任务截图"
                adjustViewBounds = true
                maxHeight = dp(360)
                minimumHeight = dp(80)
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(0x10888888) }
                clipToOutline = true
                setImageBitmap(bitmap)
            }, -1, -2)
            addView(TextView(host).apply {
                setPadding(0,dp(8),0,0)
                textSize = 12f
                text = "图片尺寸 $width × $height"
            }, -1, -2)
        }
        return AlertDialog.Builder(host).setTitle("任务截图").setView(content)
            .setPositiveButton("保存") { _, _ -> save(host, file) }
            .setNegativeButton("分享到") { _, _ ->
                val uri = Uri.Builder().scheme("content").authority(host.packageName + ".capture").appendPath(file.name).build()
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newUri(host.contentResolver, "任务截图", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                host.startActivity(Intent.createChooser(share, "分享到"))
            }.setNeutralButton("取消") { _, _ -> file.delete() }.show()
    }

    // Android 10 起直接写入图库，低版本使用系统文件创建器，不申请广泛存储权限。
    private fun save(host:Activity, file:File) {
        val name = "Picture_${System.currentTimeMillis()}.png"
        if (Build.VERSION.SDK_INT < 29) {
            pending = file
            host.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/png"
                putExtra(Intent.EXTRA_TITLE, name)
            }, CREATE)
        } else transfer(host, file, null, name)
    }

    fun result(host:Activity, requestCode:Int, resultCode:Int, data:Intent?):Boolean {
        if (requestCode != CREATE) return false
        val file = pending
        pending = null
        if (resultCode == Activity.RESULT_OK && file != null) data?.data?.let { transfer(host,file,it,file.name) }
        return true
    }

    private fun transfer(host:Activity, file:File, dest:Uri?, name:String) {
        thread(name = "task-save") {
            val resolver = host.contentResolver
            var created: Uri? = null
            val success = runCatching {
                val uri = dest ?: requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put("_display_name", name)
                    put("mime_type", "image/png")
                    put("relative_path","Pictures/点击助手")
                    put("is_pending",1)
                })).also { created = it }
                requireNotNull(resolver.openOutputStream(uri)).use { out -> file.inputStream().use { it.copyTo(out) } }
                if (created != null) check(resolver.update(uri,ContentValues().apply { put("is_pending",0) },null,null)>0)
            }.isSuccess
            if (!success) created?.let { runCatching { resolver.delete(it,null,null) } }
            host.runOnUiThread { Toast.makeText(host, if (success) "保存成功" else "保存失败", Toast.LENGTH_SHORT).show() }
        }
    }

    // 单次持有最多 32MiB 像素。分带时保持绝对坐标，文字和线段可跨带。
    internal fun write(file:File, scene:String, density:Float, bandLimit:Int = 2048):Pair<Int,Int> {
        val data = JSONArray(scene)
        val w = ceil(data.getDouble(0)*density).toInt()
        val h = ceil(data.getDouble(1)*density).toInt()
        require(w in 1..8388608 && h > 0 && w.toLong()*h <= Int.MAX_VALUE)
        // Skia 在画布裁剪边缘会改变圆角抗锯齿，留出重叠区后只编码中间的行。
        val capacity=8388608/w
        val margin=minOf(64,(capacity-1)/4)
        val rows = minOf(h, bandLimit, capacity-2*margin)
        val parts = data.getJSONArray(3)
        val bitmap = Bitmap.createBitmap(w,rows+2*margin,Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        try {
            png(file,w,h,rows,margin) { top ->
                bitmap.eraseColor(data.getInt(2) or Color.BLACK)
                canvas.save()
                canvas.translate(0f,(margin-top).toFloat())
                for (i in 0 until parts.length()) {
                    val item = parts.getJSONArray(i)
                    fun px(n:Int) = item.getDouble(n).toFloat()*density
                    val y = px(1)
                    val bottom = y + px(3)
                    if (y >= top+rows+margin || bottom <= top-margin) continue
                    val x = px(0)
                    val right = x + px(2)
                    val size = px(6)
                    val text = item.getString(7)
                    paint.color = item.getInt(5) or Color.BLACK
                    when {
                        size == 0f -> canvas.drawRoundRect(x,y,right,bottom,px(4),px(4),paint)
                        size < 0f -> {
                            val icon = when {
                                text.startsWith("app:") -> AppPickerBridge.icon(text.removePrefix("app:"))
                                text.startsWith("photo:") -> ShortcutBridge.photo(text)
                                else -> {
                                    val res = actionIcons[text] ?: Bridge.icons[text] ?: continue
                                    requireNotNull(Bridge.resources).getDrawable(res,null).mutate().apply { setTint(paint.color) }
                                }
                            }
                            icon.setBounds(x.roundToInt(),y.roundToInt(),right.roundToInt(),bottom.roundToInt())
                            icon.draw(canvas)
                        }
                        else -> {
                            paint.textSize = size
                            val label = TextUtils.ellipsize(text.replace(10.toChar(),' '),paint,right-x,TextUtils.TruncateAt.END).toString()
                            canvas.drawText(label,(x+right-paint.measureText(label))/2,(y+bottom-paint.ascent()-paint.descent())/2,paint)
                        }
                    }
                }
                canvas.restore()
                bitmap
            }
        } finally { bitmap.recycle() }
        return w to h
    }

    // 各带共享同一 zlib 流；按行转换 ARGB 到 PNG 所需的 RGBA。
    private fun png(file:File,w:Int,h:Int,rows:Int,margin:Int,draw:(Int)->Bitmap) {
        DataOutputStream(file.outputStream().buffered()).use { out ->
            fun chunk(name:String, data:ByteArray, offset:Int=0, len:Int=data.size) {
                val type = name.toByteArray()
                out.writeInt(len)
                out.write(type)
                out.write(data,offset,len)
                out.writeInt(CRC32().apply { update(type); update(data,offset,len) }.value.toInt())
            }
            out.writeLong(-8552249625308161526L)
            chunk("IHDR",ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(6).array())
            val stream = object: OutputStream() {
                override fun write(b:Int) = write(byteArrayOf(b.toByte()),0,1)
                override fun write(b:ByteArray, off:Int, len:Int) = chunk("IDAT",b,off,len)
            }
            val deflater = Deflater(Deflater.BEST_COMPRESSION)
            try {
                DeflaterOutputStream(stream,deflater,65536).use { zip ->
                    val argb = IntArray(w)
                    val row = ByteArray(1+4*w)
                    var top = 0
                    while (top<h) {
                        val bitmap = draw(top)
                        repeat(minOf(rows,h-top)) { y ->
                            bitmap.getPixels(argb,0,w,0,y+margin,w,1)
                            var j = 1
                            for (pixel in argb) {
                                row[j++] = (pixel ushr 16).toByte()
                                row[j++] = (pixel ushr 8).toByte()
                                row[j++] = pixel.toByte()
                                row[j++] = (pixel ushr 24).toByte()
                            }
                            zip.write(row)
                        }
                        top += rows
                    }
                }
            } finally { deflater.end() }
            chunk("IEND",ByteArray(0))
        }
    }
}
