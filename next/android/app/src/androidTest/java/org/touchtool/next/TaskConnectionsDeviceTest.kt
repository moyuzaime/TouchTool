package org.touchtool.next

import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 只用合成针脚检查参数，不提交网络配置、不请求权限、不启动录音或外部界面。 */
class TaskConnectionsDeviceTest{
    @Test fun targetAndIntentMapping(){
        val t=TaskConnections
        assertTrue(t.ssidMatches("\"Example\"","Example"))
        assertFalse(t.ssidMatches("EXAMPLE","Example"))
        assertFalse(t.ssidMatches("<unknown ssid>","<unknown ssid>"))
        assertTrue(t.bluetoothMatches(null,"00:aa:bb:cc:dd:ee","00:AA:BB:CC:DD:EE"))
        assertFalse(t.bluetoothMatches("Headset 1",null,"Headset"))
        assertTrue(t.bluetoothMatches("Headset",null,"Headset"))
        val input=JSONArray(listOf("Example","","开放","10"))
        assertEquals(if(Build.VERSION.SDK_INT>=30)Settings.ACTION_WIFI_ADD_NETWORKS else Settings.ACTION_WIFI_SETTINGS,
            t.wifiSettings(input).action)
        input.put(2,"WEP")
        assertEquals(Settings.ACTION_WIFI_SETTINGS,t.wifiSettings(input).action)
        val shortcut=Intent(Intent.ACTION_VIEW).setClassName("sample.demo","sample.demo.Start")
            .putExtra("value","ok").toUri(Intent.URI_INTENT_SCHEME)
        val app=JSONObject().put("pkg","sample.demo").put("classes",JSONArray().put(shortcut))
        val apps=JSONArray().put(app)
        assertEquals("sample.demo",t.firstPkg(apps.toString()))
        assertEquals("sample.demo",t.firstPkg("sample.demo/.Start"))
        assertEquals("",t.firstPkg("[]"))
        val parsed=t.shortcut(apps.toString())
        assertEquals("sample.demo.Start",parsed.component?.className)
        assertEquals("ok",parsed.getStringExtra("value"))
        app.put("pkg","invalid.other")
        assertTrue(runCatching{t.shortcut(apps.toString())}.isFailure)
    }
    @Test fun languageAndResultMapping(){
        val t=TaskConnections
        val request=t.speechIntent(JSONArray(listOf("中文（zh-CN）","5","22")))
        assertEquals("zh-CN",request.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        assertEquals(10,request.getIntExtra(RecognizerIntent.EXTRA_MAX_RESULTS,0))
        assertFalse(t.speechIntent(JSONArray()).hasExtra(RecognizerIntent.EXTRA_LANGUAGE))
        assertEquals("en-US",t.speechIntent(JSONArray().put("2")).getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        val partial=t.speechResult("部分",false,0)
        assertEquals(1,partial.getInt("branch"))
        assertEquals("部分",partial.getString("文本"))
        assertFalse(partial.getBoolean("是否最终"))
        assertEquals(0,t.speechResult("完成",true,0).getInt("branch"))
    }
    @Test fun isolatedConnectionsAlwaysBlocked(){
        assertNotNull(TaskStore.isolated)
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        for(kind in listOf("OPEN_SHORTCUT","CONNECT_WIFI","CONNECT_BLUETOOTH","SPEECH_RECOGNIZE")){
            val result=TaskConnections.run(context,kind,JSONArray(),JSONObject(),0,0)
            assertEquals(1,result.getInt("branch"))
            if(kind=="SPEECH_RECOGNIZE")assertEquals(-1,result.getInt("错误码"))
        }
    }
}
