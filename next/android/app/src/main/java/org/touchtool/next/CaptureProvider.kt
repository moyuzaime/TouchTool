package org.touchtool.next

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/** 仅允许用户选中的接收应用读取授权的单个缓存 PNG。 */
class CaptureProvider : ContentProvider() {
    override fun onCreate() = true

    private fun source(uri:Uri):File {
        val name = uri.pathSegments.singleOrNull() ?: throw FileNotFoundException()
        if (!name.matches(Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}[.]png"))) throw FileNotFoundException()
        val dir = File(requireNotNull(context).cacheDir, "captures")
        val file = File(dir,name)
        if (!file.isFile || file.canonicalFile.parentFile != dir.canonicalFile) throw FileNotFoundException()
        return file
    }

    override fun getType(uri:Uri) = "image/png"
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException()
        return ParcelFileDescriptor.open(source(uri),ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):MatrixCursor {
        val file = source(uri)
        val fields = mapOf(OpenableColumns.DISPLAY_NAME to file.name, OpenableColumns.SIZE to file.length())
        val names = projection?.filter { it in fields } ?: fields.keys.toList()
        return MatrixCursor(names.toTypedArray()).apply { addRow(names.map { fields[it] }) }
    }

    override fun insert(uri:Uri,values:ContentValues?):Uri? = null
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?) = 0
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?) = 0
}
