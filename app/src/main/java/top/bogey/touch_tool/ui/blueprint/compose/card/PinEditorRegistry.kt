package top.bogey.touch_tool.ui.blueprint.compose.card

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController

// 值编辑器分派处需要提交撤销命令，但方案 §5.4 的 PinEditor 签名不带 controller；
// 由卡片层用 CompositionLocal 注入，保持文档签名不变。
val LocalBlueprintController = staticCompositionLocalOf<BlueprintController?> { null }

/**
 * 值控件分派（方案 §5.4 / §6.2）：不再走 PinInfo.getWidget() 反射，改 Compose 类型分派；
 * 内联/对话框/经典桥接三种模式由 [PinEditorHost] 统一归类，这里只保留「按 revision 强制重建」。
 */
@Composable
fun PinEditor(
    pin: Pin,
    task: Task,
    enabled: Boolean,
    revision: Int,
    onChanged: () -> Unit,
) {
    // 值的可变对象被原地修改：revision 变化时强制重建编辑区，避免强跳过留下旧摘要
    key(revision) {
        PinEditorHost.Editor(pin = pin, task = task, enabled = enabled, onChanged = onChanged)
    }
}
