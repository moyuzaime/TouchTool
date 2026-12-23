package org.touchtool.next

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 用系统解析器核对工具链接，不能仅在收到网络地址后再忽略其他工具。 */
class ModelLinkDeviceTest {
    @Test
    @Suppress("DEPRECATION")
    fun exactModelManagerRoute() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        fun view(uri: String) = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            .setPackage(ctx.packageName)
            .addCategory(Intent.CATEGORY_BROWSABLE)
        fun accepts(intent: Intent) = ctx.packageManager
            .queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .any { it.activityInfo.name == MainActivity::class.java.name }

        val link = view("tt://open_tool?model_manager")
        assertTrue(accepts(link))
        assertTrue(link.opensModelManager())
        for (uri in listOf("tt://open_tool", "tt://open_tool?capture_service",
            "tt://do_action?model_manager", "tt://open_tool?model_manager&other=true",
            "tt://open_tool/model_manager", "https://open_tool?model_manager")) {
            val unrelated = view(uri)
            assertFalse(uri, accepts(unrelated))
            assertFalse(uri, unrelated.opensModelManager())
        }
        assertFalse(view("tt://open_tool?model_manager#other").opensModelManager())
        assertFalse(link.setAction(Intent.ACTION_SEND).opensModelManager())
    }
}
