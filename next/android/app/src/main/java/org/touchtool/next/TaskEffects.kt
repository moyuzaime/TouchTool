package org.touchtool.next

import android.app.*
import android.content.*
import android.graphics.Point
import android.media.*
import android.net.*
import android.net.wifi.WifiManager
import android.os.*
import android.util.Base64
import org.json.*
import top.bogey.touch_tool.utils.CryptoUtil
import java.io.*
import java.net.*
import java.util.*
import java.util.concurrent.*
import java.util.zip.*
import kotlin.math.*

/** 平台动作仅由执行线程调用。JNI 返回以输出针脚标题为键的值。 */
internal object TaskEffects {
    lateinit var app:Context
    private val main=Handler(Looper.getMainLooper())
    private var tone:Ringtone?=null
    private fun <T> ui(block:()->T):T{
        if(Looper.myLooper()==Looper.getMainLooper())return block()
        val task=FutureTask(Callable(block))
        main.post(task)
        return try{task.get(5,TimeUnit.SECONDS)}finally{task.cancel(false)}
    }
    @JvmStatic fun invoke(raw:String):String=try{
        val o=JSONObject(raw)
        val id=o.optLong("run")
        check(TaskRunner.valid(id))
        val kind=o.getString("kind")
        if(kind=="SHELL"||kind=="SEND_GAMEPAD_INPUT") TaskPrivileged.run(app,kind,o).toString()
        else execute(app,kind,o.getJSONArray("args"),o.getJSONObject("params"),o.optInt("display"),id).toString()
    }catch(e:Exception){
        JSONObject().put("error","系统动作执行失败（"+e.javaClass.simpleName+"）").toString()
    }

    @Suppress("DEPRECATION")
    fun execute(c:Context,kind:String,a:JSONArray,p:JSONObject,display:Int,id:Long):JSONObject {
        val out=JSONObject()
        fun v(i:Int)=a.optString(i,"")
        fun n(i:Int)=v(i).toDoubleOrNull()?.toInt()?:0
        fun firstPkg(s:String)=TaskConnections.firstPkg(s)
        fun stream()=when(v(0)){"通知音量"->AudioManager.STREAM_NOTIFICATION;"闹钟音量"->AudioManager.STREAM_ALARM;else->AudioManager.STREAM_MUSIC}
        fun start(intent:Intent){
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if(display==0)c.startActivity(intent)else{
                if(Build.VERSION.SDK_INT<26)error("当前系统不支持指定屏幕")
                c.startActivity(intent,ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle())
            }
        }
        when(kind){
            "STRING_ENCODE"->out.put("结果",if(v(0)=="Base64")Base64.encodeToString(v(1).toByteArray(),Base64.NO_WRAP)else URLEncoder.encode(v(1),"UTF-8"))
            "STRING_DECODE"->out.put("结果",runCatching{if(v(0)=="Base64")Base64.decode(v(1),Base64.DEFAULT).decodeToString() else URLDecoder.decode(v(1),"UTF-8")}.getOrDefault(""))
            "STRING_ENCRYPT"->out.put("结果",CryptoUtil.digest(v(0),v(1)))
            "CRYPTO"->{
                val result=runCatching{
                    if(v(0)=="摘要")CryptoUtil.digest(v(2),v(1))else{
                        val encrypt=v(0)=="加密"
                        val hex=v(6)=="HEX"
                        val input=if(encrypt)v(1).toByteArray()else if(hex)CryptoUtil.Hex.decode(v(1))else Base64.decode(v(1),Base64.DEFAULT)
                        val bytes=CryptoUtil.process(encrypt,v(3),input,v(4),v(5))
                        if(!encrypt)bytes.decodeToString()else if(hex)CryptoUtil.Hex.encode(bytes)else Base64.encodeToString(bytes,Base64.NO_WRAP)
                    }
                }
                out.put("结果",result.getOrDefault("")).put("成功",result.isSuccess)
            }
            "MATH_EXPRESSION"->{
                val vars=p.keys().asSequence().filter{it!="公式"&&!it.startsWith("_")}.associateWith{p.optDouble(it,0.0)}
                val result=runCatching{net.objecthunter.exp4j.ExpressionBuilder(p.getString("公式")).variables(vars.keys).build().setVariables(vars).evaluate()}.getOrDefault(0.0)
                out.put("结果",result.takeIf{it.isFinite()}?:0.0)
            }
            "SCRIPT"->{
                val result=ScriptPreviewBridge.evaluate(JSONObject().put("script",v(0)).put("variables",JSONObject()).toString()).substringBeforeLast("\n耗时 ")
                val failed=result.startsWith("错误：")
                out.put("branch",if(failed)1 else 0).put("错误输出",if(failed)result.removePrefix("错误：")else "")
                    .put("返回值",if(failed)"" else result.removePrefix("返回值："))
            }
            "GET_CURRENT_DATE","GET_CURRENT_TIME"->{
                val now=Calendar.getInstance().apply{timeInMillis=v(0).toLongOrNull()?:System.currentTimeMillis()}
                out.put("时间戳",now.timeInMillis).put("年",now[Calendar.YEAR]).put("月",now[Calendar.MONTH]+1).put("日",now[Calendar.DAY_OF_MONTH])
                    .put("星期",now[Calendar.DAY_OF_WEEK]).put("时",now[Calendar.HOUR_OF_DAY]).put("分",now[Calendar.MINUTE]).put("秒",now[Calendar.SECOND]).put("毫秒",now[Calendar.MILLISECOND])
            }
            "GET_NETWORK_STATUS"->{
                val cm=c.getSystemService(ConnectivityManager::class.java)
                val caps=cm.getNetworkCapabilities(cm.activeNetwork)
                val states=JSONArray()
                for((type,name) in mapOf(NetworkCapabilities.TRANSPORT_WIFI to "WIFI",NetworkCapabilities.TRANSPORT_CELLULAR to "MOBILE",NetworkCapabilities.TRANSPORT_VPN to "VPN")){
                    if(caps?.hasTransport(type)==true)states.put(name)
                }
                if(states.length()==0)states.put("NONE")
                out.put("状态",states)
            }
            "GET_WIFI_INFO"->{
                val manager=c.applicationContext.getSystemService(WifiManager::class.java)
                fun ip(x:Int)=(0..3).joinToString("."){((x ushr (it*8)) and 255).toString()}
                out.put("WiFi名称",manager.connectionInfo.ssid.trim('"')).put("网关",ip(manager.dhcpInfo.gateway)).put("IP",ip(manager.dhcpInfo.ipAddress))
            }
            "GET_BLUETOOTH_DEVICES"->{
                val adapter=c.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
                out.put("设备列表",JSONArray(adapter?.bondedDevices.orEmpty().mapNotNull{it.name}))
            }
            "GET_VOLUME"->{
                val audio=c.getSystemService(AudioManager::class.java)
                out.put("当前音量值",audio.getStreamVolume(stream())).put("最大音量值",audio.getStreamMaxVolume(stream()))
            }
            "SET_VOLUME"->c.getSystemService(AudioManager::class.java).setStreamVolume(stream(),n(1),0)
            "VIBRATE"->if(n(0)>0)c.getSystemService(Vibrator::class.java).vibrate(n(0).toLong())
            "READ_FROM_CLIPBOARD"->out.put("文本",ui{c.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString().orEmpty()})
            "SYSTEM_KEY"->{
                require(display==0)
                val action=listOf("返回","主页","最近列表","打开通知","打开快捷设置","打开电源菜单","锁屏","截图").indexOf(v(0))
                require(action>=0)
                check(ScreenSampleService.active?.performGlobalAction(intArrayOf(1,2,3,4,5,6,8,9)[action])==true)
            }
            "STRING_TO_APP"->out.put("应用或界面",if(v(1).isEmpty())v(0)else v(0)+"/"+v(1))
            "GET_CURRENT_APPLICATION","CHECK_IN_APPLICATION"->{
                require(display==0)
                val pkg=ScreenSampleService.active?.rootInActiveWindow?.packageName?.toString().orEmpty()
                if(kind=="GET_CURRENT_APPLICATION"){
                    val title=runCatching{c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg,0)).toString()}.getOrDefault("")
                    out.put("应用或界面",pkg).put("应用名称",title)
                }else out.put("结果",firstPkg(v(0))==firstPkg(v(1).ifEmpty{pkg}))
            }
            "OPEN_URI_SCHEME"->start(Intent(Intent.ACTION_VIEW,Uri.parse(v(0))))
            "OPEN_APP","SEND_BROADCAST"->{
                val pkg=firstPkg(v(0))
                val open=kind=="OPEN_APP"
                val intent=if(open&&v(1).isEmpty())c.packageManager.getLaunchIntentForPackage(pkg)?:Intent(Intent.ACTION_MAIN) else Intent(v(1))
                if(pkg.isNotEmpty())intent.setPackage(pkg)
                if(open&&v(0).contains('/'))intent.component=ComponentName.unflattenFromString(v(0))
                val offset=if(open)1 else 0
                if(v(3+offset).isNotEmpty())intent.data=Uri.parse(v(3+offset))
                for(name in Regex("CATEGORY_[A-Z_]+").findAll(v(2+offset)))runCatching{intent.addCategory(Intent::class.java.getField(name.value).get(null) as String)}
                if(open)for(name in Regex("FLAG_ACTIVITY_[A-Z_]+").findAll(v(2)))runCatching{intent.addFlags(Intent::class.java.getField(name.value).getInt(null))}
                for(s in listOf(v(4+offset),if(open)v(6)else "")){
                    val obj=runCatching{JSONObject(s)}.getOrNull()?:continue
                    for(key in obj.keys())intent.putExtra(key,obj.optString(key))
                }
                if(open)start(intent)else c.sendBroadcast(intent)
            }
            "SHARE_TO"->{
                val intent=Intent(Intent.ACTION_SEND)
                if(v(2)=="文件"){
                    val uri=Uri.parse(v(1));require(uri.scheme=="content")
                    intent.type=c.contentResolver.getType(uri)?:"*/*"
                    intent.putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }else{intent.type="text/plain";intent.putExtra(Intent.EXTRA_TEXT,v(1))}
                if(v(0).isNotBlank())intent.setPackage(firstPkg(v(0)))
                start(intent)
            }
            "PLAY_RINGTONE","STOP_RINGTONE"->ui{
                tone?.stop()
                tone=if(kind=="PLAY_RINGTONE")RingtoneManager.getRingtone(c,Uri.parse(v(0)))?.apply{
                    streamType=if(v(1)=="铃声")AudioManager.STREAM_RING else AudioManager.STREAM_MUSIC
                    play()
                }else null
            }
            "NOTIFICATION_REPLY","NOTIFICATION_CLEAR","NOTIFICATION_BUTTON"->if(!TaskNotifications.perform(kind,v(0),v(1)))out.put("warning","通知服务不可用或没有匹配的通知")
            "OPEN_SHORTCUT","CONNECT_WIFI","CONNECT_BLUETOOTH","LLM_QUERY","SPEECH_RECOGNIZE"->return TaskConnections.run(c,kind,a,p,display,id)
            "SEND_NOTIFICATION"->{
                val manager=c.getSystemService(NotificationManager::class.java)
                val channel="task_event"
                val builder=if(Build.VERSION.SDK_INT>=26){
                    manager.createNotificationChannel(NotificationChannel(channel,"任务通知",NotificationManager.IMPORTANCE_DEFAULT))
                    Notification.Builder(c,channel)
                }else Notification.Builder(c)
                if(Build.VERSION.SDK_INT<33||c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==android.content.pm.PackageManager.PERMISSION_GRANTED)
                    manager.notify(if(v(4)=="true")v(0).hashCode()else SystemClock.elapsedRealtime().toInt(),
                        builder.setSmallIcon(R.drawable.icon_notifications).setContentTitle(v(0)).setContentText(v(1)).setAutoCancel(v(3)=="true").build())
            }
            "ZIP_ARCHIVE"->out.put("成功",runCatching{archive(a)}.isSuccess)
            "UDP_SEND"->{
                val bytes=v(2).toByteArray()
                DatagramSocket().use{it.send(DatagramPacket(bytes,bytes.size,InetAddress.getByName(v(0)),n(1)))}
            }
            "HTTP_SERVER_RESPONSE"->return TaskServer.respond(id,a)
            "HTTP_REQUEST"->runCatching{http(a,out)}.onFailure{out.put("状态码",0).put("响应体","").put("响应头",JSONObject())}
            "WS_CONNECT","WS_SEND","WS_RECEIVE","WS_CLOSE"->return TaskSockets.run(kind,a,id)
            "WAIT_IN_APPLICATION","SENSOR_WATCH","INVERT_STATE","SWITCH_SCREEN","SCREEN_OFF","SYSTEM_SETTING"->return TaskSensors.run(c,kind,a,p,display,id)
            "TOUCH","TOUCH_POINT","GESTURE","MULTI_TOUCH_GESTURE"->TaskGestures.run(c,kind,a,display,id,out)
            "TEXT_TO_SPEECH"->TaskSpeech.say(c,v(0),v(1)=="true",id)
            "MOVE_APP_DISPLAY","WAIT_FREEFORM","CAST_APP","HOME_TAKEOVER"->return TaskDisplays.action(c,kind,a,display,id)
            "PICK_NODE","PICK_AREA","MARK_AREA","GET_WINDOWS","GET_VIEW_TEXT","EXPORT_UI_TREE","WAIT_NODE","NODE_TOUCH","FIND_NODE","IS_NODE_EXIST","GET_NODE_INFO","GET_NODE_CHILDREN","GET_NODE_PARENT","CHECK_NODE_VALID","TOUCH_NODE_FIND","EDITTEXT_INPUT","EDITTEXT_PASTE","SCROLL_CONTAINER"->return TaskNodes.run(c,kind,a,p,display,id)
            "CHOICE_LOGIC","LIST_CHOICE","SELECTION_DIALOG","STICK","CLOSE_STICK","INPUT_CONFIG"->return TaskChoices.run(c,kind,a,p,display,id)
            else->return TaskImages.run(c,kind,a,p,display,id)
        }
        return out
    }

    // 复用平台 TLS 验证。连接、流和响应均由当前执行线程释放。
    private fun http(a:JSONArray,out:JSONObject){
        val url=URL(a.getString(1))
        require(url.protocol in setOf("http","https"))
        val connection=url.openConnection() as HttpURLConnection
        try{
            val timeout=a.optInt(4,30).coerceIn(1,3600)*1000
            connection.connectTimeout=timeout;connection.readTimeout=timeout
            connection.instanceFollowRedirects=a.optBoolean(6,true)
            connection.requestMethod=a.getString(0)
            runCatching{JSONObject(a.optString(3))}.getOrNull()?.let{headers->
                for(k in headers.keys())connection.setRequestProperty(k,headers.getString(k))
            }
            if(connection.requestMethod in setOf("POST","PATCH","PUT","DELETE")&&a.optString(2).isNotEmpty()){
                connection.doOutput=true;connection.outputStream.use{it.write(a.getString(2).toByteArray())}
            }
            out.put("状态码",connection.responseCode)
            val headers=JSONObject()
            for((name,values) in connection.headerFields)if(name!=null)headers.put(name,values.joinToString(","))
            out.put("响应头",headers)
            val stream=if(connection.responseCode>=400)connection.errorStream else connection.inputStream
            stream?.use{
                val path=a.optString(8)
                if(path.isEmpty())out.put("响应体",it.bufferedReader().readText())
                else{val file=File(path);file.parentFile?.mkdirs();file.outputStream().use{dest->it.copyTo(dest)};out.put("已保存文件",path)}
            }
        }finally{connection.disconnect()}
    }

    // 解压路径始终限定在目标目录，压缩时不递归包含自身。
    private fun archive(a:JSONArray){
        val src=File(a.getString(1)).canonicalFile
        val dst=File(a.getString(2)).canonicalFile
        require(src.exists()&&src!=dst&&a.optString(3).isEmpty())
        if(a.getString(0)=="压缩"){
            require(!dst.path.startsWith(src.path+File.separator))
            dst.parentFile?.mkdirs()
            ZipOutputStream(dst.outputStream().buffered()).use{zip->
                zip.setLevel(when(a.optString(4)){"最快"->1;"更高"->7;"最强"->9;else->5})
                for(f in src.walkTopDown().onEnter{it.absoluteFile==it.canonicalFile}){
                    if(f.canonicalFile!=f.absoluteFile)continue
                    val name=f.relativeTo(requireNotNull(src.parentFile)).invariantSeparatorsPath
                    zip.putNextEntry(ZipEntry(if(f.isDirectory)"$name/" else name))
                    if(f.isFile)f.inputStream().use{it.copyTo(zip)}
                    zip.closeEntry()
                }
            }
        }else{
            dst.mkdirs()
            ZipInputStream(src.inputStream().buffered()).use{zip->
                while(true){
                    val entry=zip.nextEntry?:break
                    val file=File(dst,entry.name).canonicalFile
                    require(file.path.startsWith(dst.path+File.separator)&&file!=src)
                    if(entry.isDirectory)file.mkdirs()else{
                        file.parentFile?.mkdirs()
                        file.outputStream().use{zip.copyTo(it)}
                    }
                    zip.closeEntry()
                }
            }
        }
    }
}