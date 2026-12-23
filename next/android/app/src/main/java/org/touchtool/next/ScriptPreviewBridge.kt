package org.touchtool.next

import android.os.Handler
import android.os.Looper
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.NativeJSON
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.json.JsonParser
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 只读试运行使用独立解释器上下文。变量仅来自本次请求，宿主对象不传给脚本。 */
internal object ScriptPreviewBridge {
    private const val TIMEOUT_MS = 5_000L
    private const val MAX_OUTPUT = 16_384
    private const val NO_VALUE = "无返回值（脚本没有 return）"
    private const val TIMEOUT = "脚本执行超时"
    private val worker = Executors.newSingleThreadExecutor()

    private class Expired : Error()

    // 每次试运行单独计时，解释模式无需 Android 动态加载 JVM 字节码。
    private class Sandbox(private val deadline: Long) : ContextFactory() {
        override fun makeContext(): Context = super.makeContext().apply {
            optimizationLevel = -1
            languageVersion = Context.VERSION_ES6
            instructionObserverThreshold = 10_000
            maximumInterpreterStackDepth = 512
            setClassShutter { false }
        }

        override fun observeInstructionCount(cx: Context, instructionCount: Int) = checkDeadline()

        fun checkDeadline() {
            if (Thread.currentThread().isInterrupted || System.nanoTime() - deadline >= 0) throw Expired()
        }
    }

    // 除指令计数外另设回调截止时间，防止耗时内建函数或队列等待阻塞界面。
    fun run(request: String, done: (String) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val started = System.nanoTime()
        val finished = AtomicBoolean()
        val job = worker.submit {
            val output = evaluate(request, started)
            main.post { if (finished.compareAndSet(false, true)) done(output) }
        }
        main.postDelayed({
            if (finished.compareAndSet(false, true)) {
                job.cancel(true)
                done("错误：$TIMEOUT\n耗时 ${elapsed(started)} ms")
            }
        }, TIMEOUT_MS)
    }

    private fun elapsed(started: Long) = (System.nanoTime() - started) / 1_000_000L

    // 仅允许原生 JS 函数的单个字符串参数，禁止将 Kotlin 对象包装成可反射的 Java 对象。
    private class Binding(scope: Scriptable, private val invoke: (String?) -> Any?) :
        BaseFunction(scope, ScriptableObject.getFunctionPrototype(scope)) {
        override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<out Any?>): Any? =
            invoke(args.firstOrNull()?.let { Context.toString(it) })
    }

    // 在执行用户脚本前提取数据属性，避免脚本通过继承属性或访问器读到其他对象。
    private fun variables(cx: Context, scope: Scriptable, source: Scriptable?): Map<String, String?> {
        if (source == null) return emptyMap()
        return source.ids.associate { key ->
            val value = if (key is Int) source.get(key, source) else source.get(key.toString(), source)
            key.toString() to when (value) {
                null -> null
                is Scriptable -> NativeJSON.stringify(cx, scope, value, null, null).toString()
                else -> Context.toString(value)
            }
        }
    }

    internal fun evaluate(request: String, started: Long = System.nanoTime()): String {
        val sandbox = Sandbox(started + TIMEOUT_MS * 1_000_000L)
        val logs = StringBuilder()
        val result = try {
            sandbox.checkDeadline()
            val cx = sandbox.enterContext()
            try {
                val scope = cx.initSafeStandardObjects()
                scope.delete("Date")
                val input = JsonParser(cx, scope).parseValue(request) as? Scriptable
                    ?: throw IllegalArgumentException()
                val script = input.get("script", input) as? String ?: throw IllegalArgumentException()
                val values = variables(cx, scope, input.get("variables", input) as? Scriptable)
                val api = cx.newObject(scope) as ScriptableObject
                val flags = ScriptableObject.READONLY or ScriptableObject.PERMANENT
                api.defineProperty("log", Binding(scope) { line ->
                    sandbox.checkDeadline()
                    if (line != null && logs.length < MAX_OUTPUT) {
                        logs.append('\n').append(line.take(MAX_OUTPUT - logs.length))
                    }
                    Undefined.instance
                }, flags)
                api.defineProperty("getVariable", Binding(scope) { key ->
                    sandbox.checkDeadline()
                    values[key]
                }, flags)
                api.sealObject()
                scope.defineProperty("api", api, flags)
                val value = cx.evaluateString(scope, "(function(){${script}\n})()", "script", 1, null)
                val text = Context.toString(value).take(MAX_OUTPUT)
                sandbox.checkDeadline()
                if (text.isEmpty() || text == "undefined") NO_VALUE else "返回值：$text"
            } finally {
                Context.exit()
            }
        } catch (_: Expired) {
            "错误：$TIMEOUT"
        } catch (e: RhinoException) {
            "错误：${e.message.orEmpty().take(MAX_OUTPUT)}"
        } catch (_: StackOverflowError) {
            "错误：脚本递归过深"
        } catch (_: Exception) {
            "错误：脚本试运行失败"
        }
        return buildString {
            append(result).append("\n耗时 ").append(elapsed(started)).append(" ms")
            if (logs.isNotEmpty()) append("\n日志：").append(logs)
        }
    }
}
