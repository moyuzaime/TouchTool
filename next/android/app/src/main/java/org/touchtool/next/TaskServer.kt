package org.touchtool.next

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** 订阅和释放由启动卡生命周期驱动。令牌、路径与内容的最终判定由 Rust 逐卡完成。 */
internal object TaskServer {
    private const val HTTP="HTTP_SERVER_START"
    private const val UDP="UDP_RECEIVE_START"
    private const val MAX=1024*1024
    private const val TEXT="text/plain; charset=utf-8"
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val registry=mutableMapOf<Key,Listener>()
    private val waiting=ConcurrentHashMap<Long,Pending>()
    private val packets=Semaphore(32)
    internal data class Key(val kind:String,val port:Int)
    internal data class Reply(val status:Int,val type:String=TEXT,val body:String)

    // 端口小于等于零只匹配已启动端口，不自行开端口。
    internal fun bindings(plans:List<JSONObject>):Map<Key,Boolean>{
        val ports=mutableMapOf<Key,Boolean>()
        for(p in plans){
            val key=Key(p.optString("kind"),p.optInt("port"))
            if(key.kind !in setOf(HTTP,UDP)||key.port !in 1..65535)continue
            ports[key]=ports[key]==true||p.optBoolean("lan")
        }
        return ports
    }

    fun configure(context:Context,plans:List<JSONObject>){
        val requested=bindings(plans)
        for((key,listener) in registry.toMap()){
            if(requested[key]!=listener.lan)registry.remove(key)?.close()
        }
        for((key,lan) in requested){
            if(key in registry)continue
            val listener=Listener(key,lan)
            registry[key]=listener
            kotlin.concurrent.thread(name="TouchTool-"+key.kind+"-"+key.port,isDaemon=true){
                try{listener.listen()}catch(_:Exception){
                    main.post{
                        if(registry[key]===listener){
                            registry.remove(key)
                            Toast.makeText(context,"无法监听端口 "+key.port,Toast.LENGTH_SHORT).show()
                        }
                    }
                }finally{listener.close()}
            }
        }
    }

    fun close(){
        registry.values.forEach{it.close()}
        registry.clear()
    }

    // 请求只绑定本次派发产生的运行编号。多个命中共享一个响应，首个结果生效。
    internal class Pending{
        val result=CompletableFuture<Reply>()
        private val ids=mutableSetOf<Long>()
        @Synchronized fun attach(jobs:JSONArray){
            if(result.isDone)return
            repeat(jobs.length()){
                val id=jobs.getJSONObject(it).optLong("run")
                if(id>0){ids.add(id);waiting[id]=this}
            }
        }
        // 任务结束只释放编号。未响应的请求仍按原服务等待满 30 秒。
        @Synchronized fun detach(id:Long){
            ids.remove(id)
        }
        @Synchronized fun cancel(){
            result.cancel(false)
            ids.forEach{waiting.remove(it,this)}
            ids.clear()
        }
    }

    fun finish(id:Long){waiting.remove(id)?.detach(id)}

    fun respond(id:Long,a:JSONArray):JSONObject{
        val pending=waiting[id]?:return JSONObject().put("warning","没有待响应的请求")
        val type=a.optString(1).ifEmpty{TEXT}
        val code=a.optInt(0,200)
        if(code !in 100..599||type.any{it.code !in 32..255 || it.code==127}){
            pending.result.complete(Reply(500,body="Internal Server Error"))
            return JSONObject().put("warning","HTTP 响应参数无效")
        }
        pending.result.complete(Reply(code,type,a.optString(2)))
        return JSONObject()
    }

    // 原版只接受单次请求，按 Content-Length 的字节数读取 UTF-8 正文。
    internal fun parse(input:InputStream):JSONObject?{
        val head=ByteArrayOutputStream()
        var tail=0
        while(tail!=0x0d0a0d0a){
            if(head.size()>=MAX)return null
            val c=input.read()
            if(c<0)return null
            head.write(c)
            tail=(tail shl 8) or c
        }
        val lines=head.toString("ISO-8859-1").dropLast(4).split("\r\n")
        val line=lines.first().split(' ')
        if(line.size!=3||!line[1].startsWith('/')||line[2] !in listOf("HTTP/1.0","HTTP/1.1"))return null
        val headers=JSONObject()
        var length:Int?=null
        for(i in 1 until lines.size){
            val pair=lines[i].split(':',limit=2)
            if(pair.size!=2||pair[0].isBlank())return null
            val name=pair[0].trim()
            val value=pair[1].trim()
            if(name.equals("Content-Length",true)){
                if(length!=null)return null
                length=value.toIntOrNull()?.takeIf{it in 0..MAX}?:return null
            }
            if(name.equals("Transfer-Encoding",true)||name=="Token"&&headers.has(name))return null
            headers.put(name,value)
        }
        val body=ByteArray(length?:0)
        var n=0
        while(n<body.size){
            val count=input.read(body,n,body.size-n)
            if(count<=0)return null
            n+=count
        }
        return JSONObject().put("method",line[0]).put("path",line[1].substringBefore('?'))
            .put("headers",headers).put("body",String(body,Charsets.UTF_8))
    }

    // 保留原服务的控制路径，不把远程控制接口映射为普通任务入口。
    internal fun reserved(data:JSONObject):Boolean{
        val path=data.optString("path")
        return path=="/mcp" || data.optString("method").equals("GET",true) &&
            (path=="/"||path=="/index.html"||path.startsWith("/run"))
    }

    private class Listener(val key:Key,val lan:Boolean){
        private val resources=ConcurrentHashMap.newKeySet<Closeable>()
        @Volatile private var stopped=false
        private fun track(socket:Closeable):Boolean{
            resources.add(socket)
            if(!stopped)return true
            resources.remove(socket)
            socket.close()
            return false
        }
        fun close(){
            stopped=true
            resources.forEach{runCatching{it.close()}}
            resources.clear()
        }

        fun listen(){
            val endpoint=if(lan)InetSocketAddress(key.port) else InetSocketAddress(InetAddress.getLoopbackAddress(),key.port)
            if(key.kind==UDP){
                DatagramSocket(null).use{socket->
                    if(!track(socket))return
                    socket.bind(endpoint)
                    val buffer=ByteArray(65535)
                    while(!stopped){
                        val packet=DatagramPacket(buffer,buffer.size)
                        socket.receive(packet)
                        while(!packets.tryAcquire(100,TimeUnit.MILLISECONDS)){if(stopped)return}
                        val event=JSONObject().put("port",key.port).put("loopback",packet.address.isLoopbackAddress)
                            .put("address",packet.address.hostAddress).put("content",String(buffer,0,packet.length,Charsets.UTF_8))
                        main.post{
                            try{if(!stopped)TaskTriggers.network(UDP,event,null)}
                            finally{packets.release()}
                        }
                    }
                }
            }else{
                ServerSocket().use{server->
                    if(!track(server))return
                    server.reuseAddress=true
                    server.bind(endpoint)
                    while(!stopped){
                        val client=server.accept()
                        if(!track(client))return
                        // 每个端口只有一个处理线程，写完本次响应后再接受下一个连接。
                        try{
                            client.use{
                                client.soTimeout=30000
                                write(client,request(client))
                            }
                        }catch(_:java.io.IOException){
                            // 对端中止或订阅释放后无需重试。
                        }finally{
                            resources.remove(client)
                        }
                    }
                }
            }
        }

        private fun request(client:Socket):Reply{
            val data=parse(client.getInputStream().buffered())?:return Reply(400,body="Bad Request")
            if(reserved(data))return Reply(404,body="Not Found")
            data.put("port",key.port).put("loopback",client.inetAddress.isLoopbackAddress)
            val pending=Pending()
            val abort=Closeable{pending.cancel()}
            if(!track(abort))return Reply(503,body="Service Unavailable")
            val dispatch=Runnable{
                if(stopped||pending.result.isDone)return@Runnable
                runCatching{TaskTriggers.network(HTTP,data,pending)}.onFailure{
                    pending.result.complete(Reply(500,body="Internal Server Error"))
                }
            }
            try{
                if(!main.post(dispatch))return Reply(503,body="Service Unavailable")
                return pending.result.get(30,TimeUnit.SECONDS)
            }catch(_:Exception){
                return Reply(500,body="Internal Server Error")
            }finally{
                main.removeCallbacks(dispatch)
                pending.cancel()
                resources.remove(abort)
            }
        }

        private fun write(client:Socket,r:Reply){
            val reason=when(r.status){
                400->"Bad Request"
                404->"Not Found"
                500->"Internal Server Error"
                503->"Service Unavailable"
                else->"OK"
            }
            val bytes=r.body.toByteArray()
            val head="HTTP/1.1 "+r.status+" "+reason+"\r\nContent-Type: "+r.type+
                "\r\nContent-Length: "+bytes.size+"\r\nConnection: close\r\n\r\n"
            client.getOutputStream().apply{write(head.toByteArray(Charsets.ISO_8859_1));write(bytes);flush()}
        }
    }
}
