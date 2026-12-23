package org.touchtool.next

import android.os.SystemClock
import android.util.Base64
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.*

/** 按运行编号隔离同名连接，迟到的回调只能写入原连接队列。 */
internal object TaskSockets {
    private val client=OkHttpClient()
    private val sessions=ConcurrentHashMap<Pair<Long,String>,Channel>()
    private class Channel:WebSocketListener(){
        lateinit var socket:WebSocket
        val ready=CountDownLatch(1)
        @Volatile var open=false
        val queue=LinkedBlockingQueue<Pair<String,Boolean>>(256)
        override fun onOpen(webSocket:WebSocket,response:Response){open=true;ready.countDown()}
        override fun onMessage(webSocket:WebSocket,text:String){queue.offer(text to false)}
        override fun onMessage(webSocket:WebSocket,bytes:ByteString){queue.offer(bytes.base64() to true)}
        override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){open=false;ready.countDown()}
        override fun onClosing(webSocket:WebSocket,code:Int,reason:String){open=false;webSocket.close(if(code==1005)1000 else code,reason)}
        override fun onClosed(webSocket:WebSocket,code:Int,reason:String){open=false}
    }
    fun close(id:Long){
        for(key in sessions.keys)if(key.first==id)sessions.remove(key)?.socket?.cancel()
    }
    fun run(kind:String,args:JSONArray,id:Long):JSONObject {
        val key=id to args.optString(0).ifBlank{"default"}
        val out=JSONObject()
        val ok=runCatching {
            when(kind){
                "WS_CONNECT"->{
                    val url=args.getString(1)
                    require(url.startsWith("ws://")||url.startsWith("wss://"))
                    val request=Request.Builder().url(url)
                    runCatching{JSONObject(args.optString(2))}.getOrNull()?.let{h->for(k in h.keys())request.header(k,h.getString(k))}
                    val duration=args.optLong(3,10).coerceIn(1,3600)*1000
                    var retries=args.optInt(4).coerceAtLeast(0)
                    var success=false
                    do{
                        if(!TaskRunner.valid(id))break
                        val channel=Channel()
                        channel.socket=client.newWebSocket(request.build(),channel)
                        sessions.put(key,channel)?.socket?.cancel()
                        val end=SystemClock.elapsedRealtime()+duration
                        while(TaskRunner.valid(id)&&SystemClock.elapsedRealtime()<end&&!channel.ready.await(100,TimeUnit.MILLISECONDS))Unit
                        success=channel.open&&TaskRunner.valid(id)
                        if(!success){channel.socket.cancel();sessions.remove(key,channel)}
                    }while(!success&&retries-->0)
                    success
                }
                "WS_SEND"->{
                    val socket=sessions[key]?.socket?:return@runCatching false
                    if(args.optBoolean(2))socket.send(Base64.decode(args.getString(1),Base64.DEFAULT).toByteString())
                    else socket.send(args.getString(1))
                }
                "WS_RECEIVE"->{
                    val channel=sessions[key]?:return@runCatching false
                    val end=SystemClock.elapsedRealtime()+args.optLong(1,30).coerceIn(1,3600)*1000
                    var item=channel.queue.poll()
                    while(item==null&&channel.open&&TaskRunner.valid(id)&&SystemClock.elapsedRealtime()<end)item=channel.queue.poll(100,TimeUnit.MILLISECONDS)
                    out.put("收到的消息",item?.first.orEmpty()).put("是二进制消息",item?.second==true)
                    item!=null
                }
                else->{sessions.remove(key)?.socket?.close(args.optInt(1,1000),args.optString(2));true}
            }
        }.getOrDefault(false)
        return out.put("连接成功",ok).put("branch",if(ok||kind=="WS_CLOSE")0 else 1)
    }
}