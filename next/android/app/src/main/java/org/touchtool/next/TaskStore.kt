package org.touchtool.next

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Android 只负责传入私有目录、图片和系统快捷方式的令牌；任务存取由 Rust 执行。 */
internal object TaskStore {
    init {System.loadLibrary("touch_core")}
    internal var isolated:File?=null
    internal lateinit var directory:File
        private set
    private val tokens=JSONObject()
    private external fun open(path:String):Boolean
    external fun flush():Boolean
    external fun checkpoint()
    external fun savedTask(id:Long):String

    fun init(context:Context):Boolean{
        directory=isolated?:File(context.noBackupFilesDir,"blueprint")
        if(!open(directory.absolutePath))return false
        runCatching{
            val saved=JSONObject(AtomicFile(File(directory,"shortcuts.json")).openRead().bufferedReader().use { it.readText() })
            for(key in saved.keys())tokens.put(key,saved.getString(key))
        }
        return true
    }
    private fun write(file:File,block:(java.io.FileOutputStream)->Unit):Boolean=runCatching {
        val atomic=AtomicFile(file)
        val stream=atomic.startWrite()
        try{block(stream);atomic.finishWrite(stream)}
        catch(e:Throwable){atomic.failWrite(stream);throw e}
    }.isSuccess
    // 缩略图按随机键存放，解码只接受应用签发的 UUID 文件名。
    fun photo(bitmap:Bitmap):String? {
        val id=UUID.randomUUID().toString()
        return if(write(File(directory,"$id.png")){check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))})"photo:$id" else null
    }
    fun photo(key:String):Bitmap?{
        if(!key.startsWith("photo:"))return null
        val id=runCatching{UUID.fromString(key.removePrefix("photo:")).toString()}.getOrNull()?:return null
        return runCatching{AtomicFile(File(directory,"$id.png")).openRead().use{BitmapFactory.decodeStream(it)}}.getOrNull()
    }
    @Synchronized fun target(token:String):String?=if(tokens.has(token))tokens.getString(token) else null
    @Synchronized fun token(target:String):String? {
        for(key in tokens.keys())if(tokens.getString(key)==target)return key
        val key=UUID.randomUUID().toString()
        tokens.put(key,target)
        if(!write(File(directory,"shortcuts.json")){it.write(tokens.toString().toByteArray())}){
            tokens.remove(key)
            return null
        }
        return key
    }
}
