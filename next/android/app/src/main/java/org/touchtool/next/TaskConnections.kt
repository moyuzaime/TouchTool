package org.touchtool.next

import android.Manifest
import android.app.ActivityOptions
import android.bluetooth.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.*
import android.net.wifi.*
import android.os.*
import android.provider.Settings
import android.speech.*
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** 只调用已授权的公开 API，系统确认窗口交由用户操作。 */
@Suppress("DEPRECATION")
internal object TaskConnections {
    private val main=Handler(Looper.getMainLooper())
    @Volatile private var foreground=WeakReference<MainActivity>(null)
    private var cancelSpeech:(()->Unit)?=null

    // 活动失去前台时立即销毁识别器。
    fun resume(activity:MainActivity){foreground=WeakReference(activity)}
    fun pause(activity:MainActivity){
        if(foreground.get()===activity){
            foreground.clear()
            cancelSpeech?.invoke()
        }
    }
    private fun selection(value:String)=runCatching{JSONArray(value).optJSONObject(0)}.getOrNull()
    fun firstPkg(value:String):String{
        val v=value.trim()
        if(v.startsWith("["))return selection(v)?.optString("pkg").orEmpty()
        return v.substringBefore('/').substringBefore(':').trim()
    }
    internal fun shortcut(value:String):Intent{
        val app=requireNotNull(selection(value))
        val pkg=app.getString("pkg")
        val uri=app.getJSONArray("classes").getString(0)
        val intent=Intent.parseUri(uri,Intent.URI_INTENT_SCHEME)
        require(pkg.isNotEmpty()&&intent.component?.packageName==pkg&&intent.selector==null)
        require(intent.`package`==null||intent.`package`==pkg)
        return intent.setPackage(pkg).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    private fun open(c:Context,value:String,display:Int,id:Long){
        val intent=shortcut(value)
        val pkg=firstPkg(value)
        require(pkg!=c.packageName)
        val uri=selection(value)!!.getJSONArray("classes").getString(0)
        // 任务代码可能被编辑过，只允许目标应用当前仍公开声明的快捷方式。
        val verified=CompletableFuture<Boolean>()
        AppPickerBridge.load(c,JSONObject().put("id",id).put("pkg",pkg).put("kind","shortcut").toString()){
            val rows=JSONObject(it).optJSONArray("rows")?:JSONArray()
            verified.complete((0 until rows.length()).any{i->rows.optJSONObject(i)?.optString("name")==uri})
        }
        check(verified.get(8,TimeUnit.SECONDS)&&TaskRunner.valid(id))
        check(c.packageManager.getActivityInfo(requireNotNull(intent.component),0).exported)
        if(display==0)c.startActivity(intent)
        else{
            if(Build.VERSION.SDK_INT<26)error("此版本不支持副屏")
            c.startActivity(intent,ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle())
        }
    }
    internal fun speechIntent(args:JSONArray)=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply{
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        val lang=when(args.optString(0)){
            "中文（zh-CN）","zh-CN","1"->"zh-CN"
            "英文（en-US）","en-US","2"->"en-US"
            else->null
        }
        if(lang!=null)putExtra(RecognizerIntent.EXTRA_LANGUAGE,lang)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,args.optInt(2,1).coerceIn(1,10))
    }
    internal fun speechResult(text:String,final:Boolean,error:Int)=JSONObject().put("文本",text)
        .put("是否最终",final).put("错误码",error).put("branch",if(final)0 else 1)

    private fun recognize(c:Context,args:JSONArray,id:Long):JSONObject{
        val owner=foreground.get()?:return speechResult("",false,-1)
        fun allowed()=TaskRunner.manual(id)&&TaskRunner.valid(id)&&foreground.get()===owner&&
            c.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
        if(!allowed())return speechResult("",false,-1)
        val task=CompletableFuture<JSONObject>()
        val deadline=SystemClock.elapsedRealtime()+args.optInt(1,10).coerceAtLeast(1)*1000L
        val listener=object:RecognitionListener{
            var text=""
            var recognizer:SpeechRecognizer?=null
            var finished=false
            fun finish(final:Boolean,error:Int){
                if(finished)return
                finished=true
                if(recognizer!=null){
                    cancelSpeech=null
                    if(!final)runCatching{recognizer?.cancel()}
                    runCatching{recognizer?.destroy()}
                    recognizer=null
                }
                task.complete(speechResult(text,final,error))
            }
            override fun onPartialResults(results:Bundle?){
                results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let{text=it}
            }
            override fun onResults(results:Bundle?){
                if(!allowed())return finish(false,-1)
                onPartialResults(results)
                finish(true,0)
            }
            override fun onError(error:Int)=finish(false,error)
            override fun onReadyForSpeech(params:Bundle?)=Unit
            override fun onBeginningOfSpeech()=Unit
            override fun onRmsChanged(rmsdB:Float)=Unit
            override fun onBufferReceived(buffer:ByteArray?)=Unit
            override fun onEndOfSpeech()=Unit
            override fun onEvent(eventType:Int,params:Bundle?)=Unit
        }
        main.post{
            if(task.isDone||!allowed()||!owner.hasWindowFocus()||owner.isFinishing||owner.isDestroyed)
                listener.finish(false,-1)
            else if(cancelSpeech!=null)listener.finish(false,SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
            else try{
                check(SpeechRecognizer.isRecognitionAvailable(c))
                val engine=SpeechRecognizer.createSpeechRecognizer(c.applicationContext)
                listener.recognizer=engine
                cancelSpeech={listener.finish(false,SpeechRecognizer.ERROR_CLIENT)}
                engine.setRecognitionListener(listener)
                engine.startListening(speechIntent(args))
            }catch(_:Exception){listener.finish(false,SpeechRecognizer.ERROR_CLIENT)}
        }
        return try{
            while(!task.isDone&&allowed()&&SystemClock.elapsedRealtime()<deadline)Thread.sleep(60)
            if(!task.isDone)main.post{listener.finish(false,0)}
            task.get(2,TimeUnit.SECONDS)
        }finally{
            task.cancel(false)
            main.post{listener.finish(false,0)}
        }
    }

    internal fun ssidMatches(candidate:String?,target:String)=target.isNotEmpty()&&
        !candidate.isNullOrEmpty()&&candidate!=WifiManager.UNKNOWN_SSID&&candidate.removeSurrounding("\"")==target
    internal fun bluetoothMatches(name:String?,address:String?,target:String)=target.isNotEmpty()&&
        (target.equals(address,true)||target==name)
    internal fun wifiSettings(args:JSONArray):Intent{
        val ssid=args.optString(0).trim()
        val secret=args.optString(1)
        val security=args.optString(2)
        if(Build.VERSION.SDK_INT<30||security in setOf("WEP","3")||
            (security !in setOf("开放","0")&&secret.isEmpty()))return Intent(Settings.ACTION_WIFI_SETTINGS)
        val builder=WifiNetworkSuggestion.Builder().setSsid(ssid)
        when(security){
            "WPA3","2"->builder.setWpa3Passphrase(secret)
            "WPA2","1",""->builder.setWpa2Passphrase(secret)
            "开放","0"->Unit
            else->return Intent(Settings.ACTION_WIFI_SETTINGS)
        }
        // 仅将口令交给系统网络保存界面，由系统显示确认提示。
        return Intent(Settings.ACTION_WIFI_ADD_NETWORKS)
            .putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST,arrayListOf(builder.build()))
    }
    private fun settings(c:Context,intent:Intent,id:Long):Boolean{
        val owner=foreground.get()?:return false
        val info=c.packageManager.resolveActivity(intent,PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?:return false
        if(info.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM==0)return false
        intent.setClassName(info.packageName,info.name)
        val opened=CompletableFuture<Boolean>()
        main.post{
            opened.complete(!opened.isDone&&owner===foreground.get()&&TaskRunner.valid(id)&&owner.hasWindowFocus()&&
                runCatching{owner.startActivity(intent)}.isSuccess)
        }
        return try{opened.get(3,TimeUnit.SECONDS)}finally{opened.cancel(false)}
    }
    private fun poll(id:Long,seconds:Int,check:()->Boolean):Boolean{
        val deadline=SystemClock.elapsedRealtime()+seconds.coerceAtLeast(1)*1000L
        while(TaskRunner.valid(id)){
            if(check())return true
            val left=deadline-SystemClock.elapsedRealtime()
            if(left<=0)return false
            Thread.sleep(minOf(250,left))
        }
        return false
    }
    private fun wifi(c:Context,args:JSONArray,id:Long):Boolean{
        val ssid=args.optString(0).trim()
        if(ssid.isEmpty()||c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)return false
        val wifi=c.applicationContext.getSystemService(WifiManager::class.java)?:return false
        val network=c.getSystemService(ConnectivityManager::class.java)
        fun connected():Boolean{
            val active=network.getNetworkCapabilities(network.activeNetwork)
            return active?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true&&ssidMatches(wifi.connectionInfo?.ssid,ssid)
        }
        if(connected())return true
        if(!settings(c,wifiSettings(args),id))return false
        return poll(id,args.optInt(3,20),::connected)
    }

    /** 公开蓝牙接口没有通用的静默连接能力，系统设置返回后核实具体设备。 */
    private fun bluetooth(c:Context,args:JSONArray,id:Long):Boolean{
        val target=args.optString(0).trim()
        if(target.isEmpty()||(Build.VERSION.SDK_INT>=31&&
            c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED))return false
        val manager=c.getSystemService(BluetoothManager::class.java)?:return false
        val adapter=manager.adapter?:return false
        val profiles=ConcurrentHashMap<Int,BluetoothProfile>()
        var closed=false
        val listener=object:BluetoothProfile.ServiceListener{
            override fun onServiceConnected(profile:Int,proxy:BluetoothProfile){
                synchronized(profiles){
                    if(closed)runCatching{adapter.closeProfileProxy(profile,proxy)}else profiles[profile]=proxy
                }
            }
            override fun onServiceDisconnected(profile:Int){profiles.remove(profile)}
        }
        fun connected():Boolean=try{
            fun match(device:BluetoothDevice)=bluetoothMatches(device.name,device.address,target)
            profiles.values.any{it.connectedDevices.any(::match)}||
                manager.getConnectedDevices(BluetoothProfile.GATT).any(::match)
        }catch(_:SecurityException){false}
        return try{
            for(type in listOf(BluetoothProfile.HEADSET,BluetoothProfile.A2DP))
                adapter.getProfileProxy(c.applicationContext,listener,type)
            if(connected()||pollShort(id,::connected))true
            else settings(c,Intent(Settings.ACTION_BLUETOOTH_SETTINGS),id)&&poll(id,args.optInt(1,15),::connected)
        }catch(_:SecurityException){false}
        finally{
            synchronized(profiles){
                closed=true
                profiles.forEach{(type,proxy)->runCatching{adapter.closeProfileProxy(type,proxy)}}
                profiles.clear()
            }
        }
    }
    private fun pollShort(id:Long,connected:()->Boolean):Boolean{
        repeat(4){
            if(!TaskRunner.valid(id))return false
            Thread.sleep(75)
            if(connected())return true
        }
        return false
    }

    /** 仪表测试只检验参数映射，不启动外部页面或录音。 */
    @Suppress("UNUSED_PARAMETER")
    fun run(context:Context,kind:String,args:JSONArray,params:JSONObject,displayId:Int,id:Long):JSONObject{
        fun fail()=if(kind=="SPEECH_RECOGNIZE")speechResult("",false,-1)else JSONObject().put("branch",1)
        if(kind=="LLM_QUERY")return TaskLlm.run(context,args,id)
        if(TaskStore.isolated!=null||!TaskRunner.valid(id)||Looper.myLooper()==Looper.getMainLooper())return fail()
        return try{
            val ok=when(kind){
                "CONNECT_WIFI"->displayId==0&&wifi(context,args,id)
                "CONNECT_BLUETOOTH"->displayId==0&&bluetooth(context,args,id)
                "SPEECH_RECOGNIZE"->return if(displayId==0)recognize(context,args,id)else fail()
                "OPEN_SHORTCUT"->{open(context,args.getString(0),displayId,id);true}
                else->false
            }
            JSONObject().put("branch",if(ok)0 else 1)
        }catch(e:InterruptedException){Thread.currentThread().interrupt();fail()}
        catch(_:Exception){fail()}
    }
}
