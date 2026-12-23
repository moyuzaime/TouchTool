package org.touchtool.next

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

/** 只验证输入和传感器换算，不写设置、不申请权限、不切换屏幕。 */
class TaskSensorsDeviceTest {
    @Test fun axisAndOrientation(){
        assertTrue(TaskSensors.reached(floatArrayOf(-3f,0f),3f))
        assertFalse(TaskSensors.reached(floatArrayOf(1f,2f),3f))
        assertEquals(0.0,TaskSensors.degrees(floatArrayOf(0f,-9.81f,0f)),0.01)
        assertEquals(90.0,TaskSensors.degrees(floatArrayOf(9.81f,0f,0f)),0.01)
        assertEquals(180.0,TaskSensors.degrees(floatArrayOf(0f,0f,0f)),0.01)
    }
    @Test fun exclusionAndActivity(){
        val apps=JSONArray("""[{"pkg":"test.app","classes":["X"]}]""")
        assertTrue(TaskSensors.contains(apps,"test.app","X"))
        assertFalse(TaskSensors.contains(apps,"test.app","Y"))
        apps.put(org.json.JSONObject().put("pkg","top.bogey.common"))
        assertFalse(TaskSensors.contains(apps,"test.app","X"))
        assertTrue(TaskSensors.contains(apps,"test.app","Y"))
    }
    @Test fun validatedSettingTypes(){
        assertEquals("42",TaskSensors.settingValue(0,"42"))
        assertNull(TaskSensors.settingValue(0,"3.4"))
        assertEquals("1.25",TaskSensors.settingValue(4,"1.25"))
        assertNull(TaskSensors.settingValue(4,"NaN"))
        assertNull(TaskSensors.settingValue(19,""))
        assertNull(TaskSensors.settingValue(99,"1"))
    }
}
