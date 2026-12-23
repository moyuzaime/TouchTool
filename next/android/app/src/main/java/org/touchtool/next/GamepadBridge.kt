package org.touchtool.next

import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject

/** 只在配置弹窗存在期间订阅设备，键位映射、阈值、计时和草稿全部由 Rust 处理。 */
internal class GamepadBridge(
    private val view: View,
    private val id: () -> Long,
    private val refresh: () -> Unit
) : InputManager.InputDeviceListener {
    private val manager = view.context.getSystemService(InputManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var listening = false
    private var capturing = false
    private val codes = intArrayOf(
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
        KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT
    )
    private val axes = intArrayOf(
        MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER,
        MotionEvent.AXIS_BRAKE, MotionEvent.AXIS_GAS, MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ
    )
    private val tick = object : Runnable {
        override fun run() {
            if (!capturing) return
            send("tick")
            if (capturing) main.postDelayed(this, 32)
        }
    }

    // 低两位对应关闭、配置、采集；其它位分别请求重绘与消费事件。
    private fun send(payload: String): Int {
        val handle = id()
        val value = if (handle == 0L) 0 else Bridge.gamepad(handle, payload)
        if (value and 4 != 0) refresh()
        val active = value and 3 == 2
        if (capturing != active) {
            capturing = active
            main.removeCallbacks(tick)
            if (active) {
                view.requestFocus()
                main.postDelayed(tick, 32)
            }
        }
        return value
    }

    fun sync() {
        if (send("") and 3 == 0) {
            if (listening) close()
        } else if (!listening) {
            manager?.registerInputDeviceListener(this, main)
            listening = true
            devices()
        }
    }

    fun close() {
        main.removeCallbacks(tick)
        if (listening) manager?.unregisterInputDeviceListener(this)
        listening = false
        capturing = false
    }

    // 检查完整来源位，排除普通键盘及应用自己的虚拟手柄。
    private fun gamepad(device: InputDevice?, fallback: Int): Boolean {
        if (device?.name?.startsWith("TouchTool Virtual Pad") == true) return false
        val sources = device?.sources ?: fallback
        return sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
    }

    private fun devices() {
        if (!listening) return
        val list = JSONArray()
        for (number in manager?.inputDeviceIds ?: intArrayOf()) {
            val device = manager?.getInputDevice(number) ?: continue
            if (!gamepad(device, 0)) continue
            val supported = device.hasKeys(*codes)
            val keys = JSONArray()
            codes.forEachIndexed { i, code -> if (supported[i]) keys.put(code) }
            val ranges = JSONArray()
            for (axis in axes) {
                val range = device.getMotionRange(axis) ?: continue
                ranges.put(JSONArray().put(axis).put(range.min.toDouble()).put(range.max.toDouble()).put(range.flat.toDouble()))
            }
            list.put(JSONObject().put("id", number).put("name", device.name.orEmpty())
                .put("descriptor", device.descriptor.orEmpty()).put("keys", keys).put("ranges", ranges))
        }
        send(JSONObject().put("devices", list).toString())
    }

    override fun onInputDeviceAdded(deviceId: Int) = devices()
    override fun onInputDeviceRemoved(deviceId: Int) = devices()
    override fun onInputDeviceChanged(deviceId: Int) = devices()

    fun key(e: KeyEvent): Boolean {
        if (!capturing || e.keyCode !in codes || !gamepad(e.device, e.source)) return false
        if (e.action != KeyEvent.ACTION_DOWN && e.action != KeyEvent.ACTION_UP) return false
        return send(JSONObject().put("id", e.deviceId).put("code", e.keyCode)
            .put("down", e.action == KeyEvent.ACTION_DOWN).put("repeat", e.repeatCount).toString()) and 8 != 0
    }

    fun motion(e: MotionEvent): Boolean {
        if (!capturing || e.actionMasked != MotionEvent.ACTION_MOVE || !gamepad(e.device, e.source)) return false
        val device = e.device ?: return false
        val values = JSONArray()
        for (axis in axes) {
            if (device.getMotionRange(axis) == null) continue
            val value = e.getAxisValue(axis)
            if (value.isFinite()) values.put(JSONArray().put(axis).put(value.toDouble()))
        }
        if (values.length() == 0) return false
        return send(JSONObject().put("id", e.deviceId).put("axes", values).toString()) and 8 != 0
    }
}
