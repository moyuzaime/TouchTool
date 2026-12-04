package top.bogey.touch_tool.ui.blueprint.compose.card.editors

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// 阶段 2 的值控件统一形态：只画摘要行，点击弹现有/简单 Dialog（见方案 §5.4、§6.2）
@Composable
fun PinValueRow(
    text: String,
    enabled: Boolean,
    onClick: (() -> Unit)? = null,
) {
    val canClick = enabled && onClick != null
    val background = if (enabled) {
        MaterialTheme.colorScheme.surfaceVariant
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    }
    Box(
        modifier = Modifier
            .heightIn(min = 24.dp)
            .widthIn(max = 150.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .then(if (canClick) Modifier.clickable { onClick?.invoke() } else Modifier)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = text.ifEmpty { "—" },
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// 字符串/数字共用的文本编辑对话框；numeric 时确定按钮要求可解析
@Composable
fun TextEditDialog(
    title: String,
    initial: String,
    numeric: Boolean,
    multiline: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(initial) { mutableStateOf(initial) }
    val valid = !numeric || parseNumberOrNull(text) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = !multiline,
                minLines = if (multiline) 3 else 1,
                isError = numeric && text.isNotEmpty() && !valid,
                label = if (numeric) {
                    { Text("数字") }
                } else {
                    null
                },
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }, enabled = valid) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

fun parseNumberOrNull(text: String): Number? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    trimmed.toIntOrNull()?.let { return it }
    trimmed.toLongOrNull()?.let { return it }
    trimmed.toFloatOrNull()?.let { return it }
    return trimmed.toDoubleOrNull()
}

// 值区域针脚（最小~最大）：两个整数输入框
@Composable
fun ValueAreaDialog(
    title: String,
    minValue: Int,
    maxValue: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit,
) {
    var minText by remember(minValue) { mutableStateOf(minValue.toString()) }
    var maxText by remember(maxValue) { mutableStateOf(maxValue.toString()) }
    val minInt = minText.trim().toIntOrNull()
    val maxInt = maxText.trim().toIntOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = minText,
                    onValueChange = { minText = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("最小") },
                    isError = minText.isNotEmpty() && minInt == null,
                )
                OutlinedTextField(
                    value = maxText,
                    onValueChange = { maxText = it },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    singleLine = true,
                    label = { Text("最大") },
                    isError = maxText.isNotEmpty() && maxInt == null,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(minInt ?: 0, maxInt ?: 0) },
                enabled = minInt != null && maxInt != null,
            ) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

// 下拉针脚：单选列表对话框
@Composable
fun SelectOptionDialog(
    title: String,
    options: List<String>,
    current: String?,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = option == current) { onSelect(option) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = option == current,
                            onClick = { onSelect(option) },
                        )
                        Text(option)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
