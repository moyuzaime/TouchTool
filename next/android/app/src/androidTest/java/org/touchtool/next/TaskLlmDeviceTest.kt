package org.touchtool.next

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 只在隔离目录检查本地配置和合成响应，不访问任何网络服务。 */
class TaskLlmDeviceTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun validatesAndMapsOffline(){
        val t=TaskLlm
        assertEquals("https://example.invalid/v1",t.normalize(" example.invalid/v1/chat/completions/ "))
        assertFalse(t.validBase("https://user@example.invalid/v1"))
        assertFalse(t.validBase("https://example.invalid/v1?secret=x"))
        assertFalse(t.validBase("http://example.invalid/v1"))
        assertTrue(t.validBase("https://example.invalid/v1"))
        assertEquals("sample",t.apiKey(" Bearer sample "))
        val request=t.body("demo","输入","说明")
        assertEquals("demo",request.getString("model"))
        assertEquals("说明",request.getJSONArray("messages").getJSONObject(0).getString("content"))
        assertEquals("输入",request.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertEquals("内容",t.parse("""{"choices":[{"message":{"content":"内容"}}]}"""))
        assertEquals("错误",t.parse("""{"error":{"message":"错误"}}"""))
    }

    @Test fun encryptedConfigurationAndMissingProfile(){
        val root=requireNotNull(TaskStore.isolated).canonicalFile
        val c=context
        val file=TaskLlm.path(c).canonicalFile
        assertEquals(root,file.parentFile)
        assertFalse(file.exists())
        val secret="synthetic-"+java.util.UUID.randomUUID()
        try{
            val args=JSONArray(listOf("输入","说明"))
            val missing=TaskConnections.run(c,"LLM_QUERY",args,JSONObject(),0,0)
            assertTrue(missing.getString("hint").contains("未配置云端 LLM"))
            assertEquals("",missing.getString("输出文本"))
            val profile=TaskLlm.Profile(name="本地测试",base="https://example.invalid/v1",model="demo")
            val sealed=TaskLlm.seal(profile,secret)
            TaskLlm.persist(c,sealed)
            assertFalse(file.readText().contains(secret))
            val stored=requireNotNull(TaskLlm.load(c).selected)
            assertTrue(secret==TaskLlm.reveal(stored))
            assertTrue(TaskLlm.reveal(stored.copy(base="https://other.invalid/v1")).isEmpty())
            val summary=TaskLlmConfig.summary(c)
            assertFalse(summary.contains(secret))
            assertFalse(summary.contains("example.invalid"))
            assertTrue(summary.contains("Key 已配置"))
            TaskLlm.persist(c,stored,true)
            assertNull(TaskLlm.load(c).selected)
        }finally{android.util.AtomicFile(file).delete()}
    }
}
