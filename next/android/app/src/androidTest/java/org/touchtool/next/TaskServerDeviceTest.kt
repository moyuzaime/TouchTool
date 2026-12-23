package org.touchtool.next

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 只在内存解析字节和响应编号，不创建任何监听端口，也不启动任务。 */
class TaskServerDeviceTest {
    private val kind="HTTP_SERVER_START"
    private fun job(id:Long)=JSONObject().put("run",id)
    private fun parse(raw:String)=TaskServer.parse(raw.byteInputStream())

    @Test fun subscriptionScopes(){
        fun plan(port:Int,lan:Boolean)=JSONObject().put("kind",kind).put("port",port).put("lan",lan)
        val key=TaskServer.Key(kind,8801)
        assertEquals(mapOf(key to false),TaskServer.bindings(listOf(plan(0,true),plan(8801,false),plan(65536,true))))
        assertEquals(mapOf(key to true),TaskServer.bindings(listOf(plan(8801,true),plan(8801,false))))
        assertTrue(TaskServer.bindings(emptyList()).isEmpty())
    }
    @Test fun requestFieldsAndReservedEndpoints(){
        val data=parse("POST /api/test?a=b HTTP/1.1\r\nToken: alpha\r\nContent-Length: 6\r\n\r\n你好")!!
        assertEquals("/api/test",data.getString("path"))
        assertEquals("alpha",data.getJSONObject("headers").getString("Token"))
        assertEquals("你好",data.getString("body"))
        assertFalse(TaskServer.reserved(data))
        assertTrue(TaskServer.reserved(data.put("path","/mcp")))
        assertTrue(TaskServer.reserved(data.put("method","GET").put("path","/run")))
    }
    @Test fun invalidOrIncompleteRequests(){
        val head="POST /api HTTP/1.1\r\n"
        for(header in listOf("Content-Length: -1","Content-Length: 1048577","Content-Length: 9",
            "Content-Length: 0\r\ncontent-length: 0","Token: a\r\nToken: b","Transfer-Encoding: chunked")){
            assertNull(parse(head+header+"\r\n\r\n"))
        }
        assertNull(parse(head))
    }
    @Test fun independentRequestsAndFirstReply(){
        val x=TaskServer.Pending()
        val y=TaskServer.Pending()
        try{
            x.attach(JSONArray().put(job(91000001)).put(job(91000002)))
            y.attach(JSONArray().put(job(91000003)))
            fun reply(id:Long,body:String)=TaskServer.respond(id,JSONArray().put("201").put("").put(body))
            reply(91000001,"一")
            reply(91000002,"二")
            assertEquals("一",x.result.get(1,java.util.concurrent.TimeUnit.SECONDS).body)
            assertEquals("text/plain; charset=utf-8",x.result.get(1,java.util.concurrent.TimeUnit.SECONDS).type)
            assertFalse(y.result.isDone)
            TaskServer.finish(91000003)
            assertFalse(y.result.isDone)
            assertTrue(reply(91000003,"晚到").has("warning"))
        }finally{x.cancel();y.cancel()}
    }
    @Test fun unmatchedRequestWaitsForTimeout(){
        val request=TaskServer.Pending()
        request.attach(JSONArray())
        assertFalse(request.result.isDone)
        request.cancel()
        assertTrue(request.result.isCancelled)
    }
    @Test fun closedRequestRejectsLateCallbacks(){
        val request=TaskServer.Pending()
        request.cancel()
        request.attach(JSONArray().put(job(91000004)))
        assertTrue(TaskServer.respond(91000004,JSONArray()).has("warning"))
    }
}
