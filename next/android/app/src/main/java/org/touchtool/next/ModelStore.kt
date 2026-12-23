package org.touchtool.next

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.*
import java.util.zip.ZipInputStream

/** 在 OCR 工作线程串行读写。模型与临时目录位于同一私有文件系统。 */
internal class ModelStore(context:Context) {
    private val root=File(context.filesDir,"model").apply { mkdirs() }

    // 拒绝路径、隐藏目录和重复文件，不能用外部 id 操作其它目录。
    private fun basename(name:String):String {
        require(name.isNotBlank() && !name.startsWith('.') && name.none { it=='/' || it=='\\' || it<' ' })
        return name
    }
    private fun dir(id:String)=File(root,basename(id)).also { require(it.canonicalFile.parentFile==root.canonicalFile) }
    private fun metadata(folder:File)=AtomicFile(File(folder,"metadata.json"))
    private fun read(folder:File)=JSONObject(metadata(folder).readFully().toString(Charsets.UTF_8))
    private fun write(folder:File,data:JSONObject) {
        val target=metadata(folder)
        val stream=target.startWrite()
        try {
            stream.write(data.toString().toByteArray())
            target.finishWrite(stream)
        } catch(e:Exception) {
            target.failWrite(stream)
            throw e
        }
    }

    // 先完整解包、校验元数据及模型文件，再替换同 id 的版本。
    fun install(input:InputStream) {
        val stage=File(root.parentFile,"stage-"+UUID.randomUUID())
        check(stage.mkdir())
        try {
            ZipInputStream(input).use { zip ->
                var budget=512L*1024*1024
                val buffer=ByteArray(65536)
                var count=0
                while(true) {
                    val entry=zip.nextEntry ?: break
                    require(++count<=256)
                    val name=basename(entry.name)
                    val file=File(stage,name)
                    val keep=name=="metadata.json" || name.endsWith(".tflite")
                    var size=0L
                    if(keep)require(file.createNewFile())
                    (if(keep)file.outputStream() else null).use { out ->
                        while(true) {
                            val n=zip.read(buffer)
                            if(n<0)break
                            budget-=n
                            size+=n
                            require(budget>=0 && (name!="metadata.json" || size<=4194304))
                            out?.write(buffer,0,n)
                        }
                    }
                }
            }
            val obj=read(stage)
            val id=if(obj.isNull("id"))UUID.randomUUID().toString() else obj.getString("id")
            val target=dir(id)
            obj.put("id",id).put("time",obj.optLong("time",System.currentTimeMillis()))
            fun checkFile(config:JSONObject) {
                val file=File(stage,basename(config.getString("modelName"))+".tflite")
                require(file.isFile && file.length()>0)
            }
            when(obj.getString("type")) {
                "OCR"->{
                    require(obj.getString("name").isNotBlank() && obj.getJSONArray("labels").length()>0)
                    checkFile(obj.getJSONObject("detConfig"))
                    val readers=obj.getJSONArray("recConfigs")
                    require(readers.length() in 1..32)
                    repeat(readers.length()) { checkFile(readers.getJSONObject(it)) }
                }
                "YOLO"->checkFile(obj.getJSONObject("modelConfig"))
                else->error("未知模型类型")
            }
            write(stage,obj)
            val old=File(root.parentFile,"old-"+UUID.randomUUID())
            if(target.exists())check(target.renameTo(old))
            if(!stage.renameTo(target)) {
                if(old.exists())check(old.renameTo(target))
                error("模型替换失败")
            }
            old.deleteRecursively()
        } finally { stage.deleteRecursively() }
    }

    // 三项全部合法才一次写入，保留训练配置与字符表。
    fun save(request:JSONObject) {
        val folder=dir(request.getString("id"))
        val obj=read(folder)
        require(obj.getString("type")=="OCR")
        val config=obj.getJSONObject("detConfig")
        for(key in listOf("detThreshold","boxScore","unclipRatio")) {
            val value=request.getDouble(key)
            require(value>0 && value<=(if(key=="unclipRatio")10.0 else 1.0))
            config.put(key,value)
        }
        write(folder,obj)
    }

    fun delete(id:String) { check(dir(id).deleteRecursively()) }

    // OCR 字符表不经 JNI 复制，YOLO 按原序展示标签。
    fun list():String {
        val year=SimpleDateFormat("yyyy",Locale.CHINA)
        val rows=root.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { folder ->
            runCatching {
                val obj=read(folder)
                val date=Date(obj.optLong("time",folder.lastModified()))
                val fmt=if(year.format(date)==year.format(Date())) "M月d日" else "yyyy年M月d日"
                val row=JSONObject().put("id",folder.name).put("date",SimpleDateFormat(fmt,Locale.CHINA).format(date))
                for(key in listOf("name","description","author","type"))row.put(key,obj.optString(key))
                if(obj.getString("type")=="OCR") {
                    obj.optJSONObject("detConfig")?.let {
                        row.put("detThreshold",it.optDouble("detThreshold",0.1))
                            .put("boxScore",it.optDouble("boxScore",0.3))
                            .put("unclipRatio",it.optDouble("unclipRatio",1.5))
                    }
                } else row.put("labels",obj.optJSONArray("labels") ?: JSONArray())
                date.time to row
            }.getOrNull()
        }.sortedBy { it.first }.map { it.second }
        return JSONObject().put("models",JSONArray(rows)).toString()
    }
}
