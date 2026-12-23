package org.touchtool.next

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Point
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** 只访问用户通过系统文件选择器选中的 URI，沿用控件树 .ttl 的 time、image、roots 结构。 */
internal object NodeSampleArchive {
    // 从黑底只复制目标窗口，并遮挡敏感子树和覆盖窗口。
    fun mask(source: Bitmap, targets: List<android.graphics.Rect>, masks: List<android.graphics.Rect>): Bitmap {
        val result = Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(result)
        val black = android.graphics.Paint().apply { color=android.graphics.Color.BLACK }
        canvas.drawColor(android.graphics.Color.BLACK)
        for (rect in targets) {
            val bounds = android.graphics.Rect(rect)
            if (bounds.intersect(0,0,source.width,source.height)) canvas.drawBitmap(source,bounds,bounds,null)
        }
        masks.forEach { canvas.drawRect(it,black) }
        return result
    }

    const val EXPORT=8841
    const val IMPORT=8842
    private const val LIMIT=32*1024*1024
    fun encode(bitmap: Bitmap, nodes: JSONArray): JSONObject {
        val packed=ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        check(bitmap.compress(Bitmap.CompressFormat.WEBP,100,packed))
        val roots=JSONArray()
        val entries=mutableListOf<JSONObject>()
        for (i in 0 until nodes.length()) {
            val row=nodes.getJSONArray(i)
            val item=JSONObject(row.getJSONObject(6).toString())
            item.put("children",JSONArray())
            item.put("area",JSONObject().put("left",row.getInt(0)).put("top",row.getInt(1))
                .put("right",row.getInt(2)).put("bottom",row.getInt(3)))
            val parent=row.getInt(4)
            if (parent<0) roots.put(item) else entries[parent].getJSONArray("children").put(item)
            entries.add(item)
        }
        require(roots.length()>0)
        return JSONObject().put("time",System.currentTimeMillis())
            .put("image",Base64.encodeToString(packed.toByteArray(),Base64.NO_WRAP)).put("roots",roots)
    }
    fun save(resolver: ContentResolver, uri: Uri, bitmap: Bitmap, nodes: JSONArray) {
        val bytes=encode(bitmap,nodes).toString().toByteArray()
        require(bytes.size<=LIMIT)
        requireNotNull(resolver.openOutputStream(uri,"wt")).use { it.write(bytes) }
    }
    fun load(resolver: ContentResolver, uri: Uri, size: Point): Pair<Bitmap,JSONArray> {
        val bytes=ByteArrayOutputStream()
        requireNotNull(resolver.openInputStream(uri)).use { input ->
            val buf=ByteArray(16384)
            while (true) {
                val n=input.read(buf)
                if (n<0) break
                require(n>0 && bytes.size()+n<=LIMIT)
                bytes.write(buf,0,n)
            }
        }
        return decode(JSONObject(bytes.toString("UTF-8")),size)
    }
    fun decode(doc: JSONObject,size: Point): Pair<Bitmap,JSONArray> {
        val bytes=Base64.decode(doc.getString("image"),Base64.DEFAULT)
        val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
        require(opts.outWidth>0 && opts.outHeight>0 && opts.outWidth.toLong()*opts.outHeight<=16000000)
        val rows=JSONArray()
        fun visit(nodes: JSONArray,parent: Int,depth: Int,inherited: String) {
            require(depth<=96)
            for (i in 0 until nodes.length()) {
                require(rows.length()<4096)
                val v=nodes.getJSONObject(i)
                val bounds=v.getJSONObject("area")
                val row=JSONArray()
                for (key in listOf("left","top","right","bottom")) {
                    val horizontal=key=="left"||key=="right"
                    val original=if (horizontal) opts.outWidth else opts.outHeight
                    val scale=if (horizontal) size.x else size.y
                    val coord=bounds.getInt(key)
                    require(coord in -1000000..1000000)
                    row.put((coord.toLong()*scale/original).toInt())
                }
                val children=v.optJSONArray("children")
                v.remove("children")
                v.remove("area")
                val id=v.optString("id").takeIf { it.isNotBlank() && it!="null" }?.let {"[id=$it]"} ?: inherited
                val path=v.getString("clazz")+id+"["+v.getInt("index")+"]"
                val own=rows.length()
                rows.put(row.put(parent).put(path).put(v))
                if (children!=null && children.length()>0) visit(children,own,depth+1,id)
            }
        }
        visit(doc.getJSONArray("roots"),-1,0,"")
        require(rows.length()>0)
        val image=requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size))
        val scaled=Bitmap.createScaledBitmap(image,size.x,size.y,true)
        if (scaled!==image) image.recycle()
        return scaled to rows
    }
}
