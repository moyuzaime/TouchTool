package org.touchtool.next

import android.app.Activity
import android.content.ComponentName
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.ExternalResource

/** 让离屏回归跟随真实前台页面，避免 HyperOS 冻结只有 ImageReader 的测试进程。 */
class ForegroundRenderRule : ExternalResource() {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private var host: Activity? = null
    val activity: Activity get() = checkNotNull(host)

    override fun before() {
        val context = inst.targetContext
        check(!context.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked) {
            "前台设备回归需要解锁屏幕"
        }
        val monitor = inst.addMonitor(MainActivity::class.java.name, null, false)
        try {
            val name = ComponentName(context, MainActivity::class.java).flattenToString()
            val automation = if (InstrumentationRegistry.getArguments().getString("selfSample") == "true")
                inst.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            else inst.uiAutomation
            val fd = automation.executeShellCommand("am start -n $name")
            ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes() }
            host = checkNotNull(monitor.waitForActivityWithTimeout(8000)) { "主页面未启动" }
        } finally {
            inst.removeMonitor(monitor)
        }
        inst.waitForIdleSync()
    }

    override fun after() {
        inst.runOnMainSync { host?.finish() }
        inst.waitForIdleSync()
    }
}
