package org.touchtool.next

import android.content.Context
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 仅使用当前应用的独立配置，不从任务、旧版偏好或导入文件提取凭据。 */
internal object TaskLlm {
    data class Provider(val id:String,val title:String,val base:String,val models:List<String>)
    val providers=listOf(
        Provider("openai","OpenAI","https://api.openai.com/v1",listOf("gpt-4o-mini","gpt-4o","gpt-4.1-mini")),
        Provider("deepseek","DeepSeek","https://api.deepseek.com/v1",listOf("deepseek-chat","deepseek-reasoner")),
        Provider("qwen","通义千问","https://dashscope.aliyuncs.com/compatible-mode/v1",listOf("qwen-plus","qwen-turbo","qwen-max")),
        Provider("siliconflow","硅基流动","https://api.siliconflow.cn/v1",listOf("Qwen/Qwen2.5-7B-Instruct")),
        Provider("openrouter","OpenRouter","https://openrouter.ai/api/v1",listOf("openai/gpt-4o-mini")),
        Provider("ollama","本地 Ollama","",listOf("qwen2.5:7b","llama3.1")),
        Provider("custom","自定义","",emptyList())
    )
    data class Profile(val id:String=UUID.randomUUID().toString(),val name:String="默认",val provider:String="openai",
                       val base:String=providers.first().base,val model:String=providers.first().models.first(),val encrypted:String=""){
        val item get()=providers.find{it.id==provider}?:providers.last()
        val title get()=name.ifBlank{"${item.title} · $model"}
        fun json()=JSONObject().put("id",id).put("name",name).put("provider",provider)
            .put("base",base).put("model",model).put("encrypted",encrypted)
    }
    data class Config(val profiles:List<Profile>,val active:String){
        val selected get()=profiles.firstOrNull{it.id==active}
    }
    internal fun path(c:Context)=File(TaskStore.isolated?:c.noBackupFilesDir,"next-llm.json")
    @Synchronized fun load(c:Context):Config{
        val o=try{JSONObject(AtomicFile(path(c)).openRead().bufferedReader().use{it.readText()})}
            catch(_:Exception){return Config(emptyList(),"")}
        val rows=o.optJSONArray("profiles")?:JSONArray()
        return Config(List(rows.length()){i->rows.optJSONObject(i)}.mapNotNull{
            if(it==null||it.optString("id").isBlank())null
            else Profile(it.optString("id"),it.optString("name"),it.optString("provider"),it.optString("base"),it.optString("model"),it.optString("encrypted"))
        },o.optString("active"))
    }
    @Synchronized fun persist(c:Context,profile:Profile,remove:Boolean=false){
        val data=load(c)
        val list=data.profiles.toMutableList()
        val i=list.indexOfFirst{it.id==profile.id}
        if(remove){if(i>=0)list.removeAt(i)}
        else if(i>=0)list[i]=profile else list.add(profile)
        val active=if(!remove)profile.id else if(data.active==profile.id)list.firstOrNull()?.id.orEmpty() else data.active
        val json=JSONObject().put("profiles",JSONArray(list.map{it.json()})).put("active",active)
        val file=AtomicFile(path(c))
        val out=file.startWrite()
        try{out.write(json.toString().toByteArray());file.finishWrite(out)}
        catch(e:Exception){file.failWrite(out);throw e}
    }
    // 测试目录使用单独的临时别名，永不打开正式凭据。
    private val alias get()=if(TaskStore.isolated==null)"org.touchtool.next.llm.1" else "org.touchtool.next.llm.instrumentation"
    @Synchronized private fun key():SecretKey{
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey(alias,null) as? SecretKey)?.let{return it}
        val generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }
    fun seal(p:Profile,secret:String):Profile{
        require(secret.isNotBlank())
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD(p.base.toByteArray())
        return p.copy(encrypted=Base64.encodeToString(cipher.iv+cipher.doFinal(secret.toByteArray()),Base64.NO_WRAP))
    }
    fun reveal(p:Profile):String=runCatching{
        val bytes=Base64.decode(p.encrypted,Base64.NO_WRAP)
        require(bytes.size>28)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        cipher.updateAAD(p.base.toByteArray())
        String(cipher.doFinal(bytes,12,bytes.size-12),Charsets.UTF_8)
    }.getOrDefault("")
    fun normalize(value:String):String{
        val v=value.trim().trimEnd('/')
        if(v.isBlank())return ""
        val url=if("://" in v)v else "https://$v"
        return url.replace(Regex("(?i)/chat/completions$"),"").trimEnd('/')
    }
    fun validBase(base:String)=runCatching{
        val uri=URI(base)
        uri.scheme.equals("https",true)&&!uri.host.isNullOrEmpty()&&uri.rawUserInfo==null&&uri.query==null&&uri.fragment==null
    }.getOrDefault(false)
    fun apiKey(value:String)=value.trim().replaceFirst(Regex("(?i)^Bearer +"),"").trim()
    fun body(model:String,prompt:String,system:String)=JSONObject().put("model",model).put("messages",JSONArray()
        .put(JSONObject().put("role","system").put("content",system)).put(JSONObject().put("role","user").put("content",prompt)))
    fun parse(text:String):String{
        val o=runCatching{JSONObject(text)}.getOrNull()?:return text
        return o.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
            ?:o.optJSONObject("error")?.optString("message").orEmpty()
    }
    private val client by lazy{OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(30,TimeUnit.SECONDS).build()}
    private fun request(p:Profile,secret:String,data:JSONObject?,active:()->Boolean):Pair<Int,String>{
        check(TaskStore.isolated==null&&active()&&validBase(p.base)&&secret.isNotBlank()&&!secret.any{it.isWhitespace()})
        val route=if(data==null)"/models" else "/chat/completions"
        val builder=Request.Builder().url(p.base+route).header("Authorization","Bearer $secret")
        if(data!=null)builder.post(data.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        val call=client.newCall(builder.build())
        if(data==null)call.timeout().timeout(12,TimeUnit.SECONDS)
        return call.execute().use{response->
            check(active())
            val bytes=response.peekBody(4_194_305).bytes()
            require(bytes.size<=4_194_304)
            response.code to String(bytes,Charsets.UTF_8).replace(secret,"***")
        }
    }
    fun run(c:Context,args:JSONArray,id:Long):JSONObject{
        fun fail(text:String)=JSONObject().put("输出文本","").put("branch",0).put("hint","云端 LLM 查询失败，$text")
        val prompt=args.optString(0)
        if(prompt.isEmpty())return fail("提示词为空")
        val p=load(c).selected?:return fail("未配置云端 LLM，请到设置中选择服务商并填写 API Key")
        if(!validBase(p.base)||p.model.isBlank())return fail("接口地址或模型无效")
        val secret=reveal(p)
        if(secret.isEmpty())return fail("当前配置没有 API Key，请重新填写")
        return try{
            val (status,text)=request(p,secret,body(p.model,prompt,args.optString(1))){TaskRunner.valid(id)}
            val answer=parse(text)
            if(status !in 200..299&&answer.isBlank())fail("请求失败（$status）")
            else JSONObject().put("branch",0).put("输出文本",answer)
        }catch(_:Exception){fail("网络错误或超时，请检查网络与地址")}
    }
    fun test(c:Context,p:Profile,secret:String,active:()->Boolean):Pair<Boolean,String>{
        val start=SystemClock.elapsedRealtime()
        var (code,response)=request(p,secret,null,active)
        if(code==200){
            val models=runCatching{JSONObject(response).optJSONArray("data")}.getOrNull()
            if(models!=null&&models.length()>0&&(0 until models.length()).none{models.optJSONObject(it)?.optString("id")==p.model})
                return false to c.getString(R.string.llm_config_test_model_missing,p.model)
        }else if(code in setOf(400,404,405,501)){
            val payload=JSONObject().put("model",p.model).put("max_tokens",1)
                .put("messages",JSONArray().put(JSONObject().put("role","user").put("content","ping")))
            code=request(p,secret,payload,active).first
        }
        if(code==200)return true to c.getString(R.string.llm_config_test_success,SystemClock.elapsedRealtime()-start)
        return false to c.getString(when(code){
            401,403->R.string.llm_config_test_invalid_key
            400,404->R.string.llm_config_test_not_found
            429->R.string.llm_config_test_quota
            else->R.string.llm_config_test_server
        })
    }
}
