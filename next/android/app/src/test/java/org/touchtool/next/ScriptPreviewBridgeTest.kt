package org.touchtool.next

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 与设备一致的 Rhino 解释器，JVM 测试无需 Android 主线程。 */
class ScriptPreviewBridgeTest {
    private fun evaluate(script: String, variables: String = "{}"): String {
        val escaped = script.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
        return ScriptPreviewBridge.evaluate("""{"script":"$escaped","variables":$variables}""")
    }

    @Test fun sampleUsesOnlyRequestValues() {
        val result = evaluate(
            "const n = Number(api.getVariable('计数') || '0'); api.log(`当前值：${'$'}{n}`); return String(n+1);",
            """{"计数":41}"""
        )
        assertTrue(result.startsWith("返回值：42\n耗时 "))
        assertTrue(result.endsWith(" ms\n日志：\n当前值：41"))
        assertTrue(evaluate("return api.getVariable('计数') === null;").startsWith("返回值：true"))
        assertTrue(evaluate("return api.getVariable('toString') === null;").startsWith("返回值：true"))
        assertTrue(evaluate("return api.getVariable('数据');", """{"数据":[1,2]}""").startsWith("返回值：[1,2]"))
    }

    @Test fun scopeIsReadOnlyAndHasNoHostObjects() {
        val names = listOf("Packages", "java", "JavaAdapter", "JavaImporter", "getClass", "Date",
            "api.getClass", "api.log.getClass", "api.setVariable", "api.runTask", "api.httpPost", "api.httpGet")
        val probe = names.joinToString(",") { "typeof $it" }
        val output = evaluate("return [$probe].every(v => v === 'undefined');")
        assertEquals("返回值：true", output.lineSequence().first())
        assertTrue(evaluate("return api.getVariable('x');", """{"x":"原值"}""").startsWith("返回值：原值"))
        assertFalse(evaluate("return typeof injected;").startsWith("返回值：number"))
    }

    @Test fun errorsAndNoValuePreserveLogs() {
        assertTrue(evaluate("api.log('开始');").startsWith("无返回值（脚本没有 return）"))
        val failure = evaluate("api.log('第一行'); throw new Error('失败');")
        assertTrue(failure.startsWith("错误："))
        assertTrue(failure.endsWith("日志：\n第一行"))
        assertTrue(evaluate("return (").startsWith("错误："))
    }

    @Test(timeout = 9000) fun loopStoppedAndNextContextWorks() {
        assertTrue(evaluate("while(true){}").startsWith("错误：脚本执行超时"))
        assertTrue(evaluate("return 6 * 7;").startsWith("返回值：42"))
    }
}
