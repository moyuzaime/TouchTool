package top.bogey.touch_tool.ui.blueprint.compose.util

import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase

// Pin.getValue() 是 Java 泛型方法，Kotlin 里直接写 pin.value 会被解析到私有字段；
// 统一走这里，拿到非泛型的 PinBase 视图。
fun Pin.pinValue(): PinBase? = getValue(PinBase::class.java)

fun Pin.pinValueString(): String = pinValue()?.toString().orEmpty()
