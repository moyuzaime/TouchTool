package top.bogey.touch_tool.ui.blueprint.compose.card.editors

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction
import top.bogey.touch_tool.bean.action.variable.GetOrSetVariableAction
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea
import top.bogey.touch_tool.bean.pin.pin_objects.pin_application.PinApplication
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinApplications
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDate
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinLong
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinPeriodic
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinTime
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinColor
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathString
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinTaskString
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinVariableString
import top.bogey.touch_tool.bean.save.task.TaskSaver
import top.bogey.touch_tool.bean.save.variable.VariableSaver
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.card.LocalBlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.util.pinValue
import top.bogey.touch_tool.ui.blueprint.picker.AreaPickerPreview
import top.bogey.touch_tool.ui.blueprint.picker.ColorPickerPreview
import top.bogey.touch_tool.ui.blueprint.picker.ImagePickerPreview
import top.bogey.touch_tool.ui.blueprint.picker.NodePickerPreview
import top.bogey.touch_tool.ui.blueprint.picker.PointPickerPreview
import top.bogey.touch_tool.ui.blueprint.picker.TouchPickerPreview
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionByAllActionDialog
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionByCustomActionDialog
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionByVariableDialog
import top.bogey.touch_tool.ui.blueprint.selecter.select_app.SelectAppDialog
import top.bogey.touch_tool.utils.AppUtil
import top.bogey.touch_tool.utils.callback.ResultCallback
import top.bogey.touch_tool.utils.callback.StringResultCallback

// ===== 字符串 =====

@Composable
fun StringEditor(
    pin: Pin,
    value: PinString,
    task: Task,
    enabled: Boolean,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val controller = LocalBlueprintController.current
    var textDialog by remember(pin.id) { mutableStateOf(false) }
    var inline by remember(pin.id) { mutableStateOf(false) }
    var draft by remember(pin.id) { mutableStateOf("") }
    var touched by remember(pin.id) { mutableStateOf(false) }

    when (value.subType) {
        PinSubType.TASK_ID, PinSubType.ALL_TASK_ID -> {
            val taskId = value.value.orEmpty()
            val title = TaskSaver.getInstance().upFindTask(task, taskId)?.title ?: taskId
            PinValueRow(title, enabled && !pin.isLinked) {
                controller?.beginValueEdit(pin)
                val callback = ResultCallback<Action> { action ->
                    if (action is ExecuteTaskAction) {
                        val executeTask = action.getTask(task)
                        value.setValue(executeTask.id)
                        (controller?.findAction(pin.ownerId.orEmpty()) as? ExecuteTaskAction)
                            ?.sync(task, executeTask)
                        onChanged()
                    }
                }
                if (value.subType == PinSubType.TASK_ID) {
                    SelectActionByCustomActionDialog(context, task, callback).show()
                } else {
                    SelectActionByAllActionDialog(context, task, callback).show()
                }
            }
        }

        PinSubType.VARIABLE_ID, PinSubType.ALL_VARIABLE_ID -> {
            val varId = value.value.orEmpty()
            val title = task.upFindVariable(varId)?.title
                ?: VariableSaver.getInstance().getVar(varId)?.title
                ?: varId
            PinValueRow(title, enabled && !pin.isLinked) {
                controller?.beginValueEdit(pin)
                SelectActionByVariableDialog(context, task) { action ->
                    if (action is GetOrSetVariableAction) {
                        value.setValue(action.varId)
                        onChanged()
                    }
                }.show()
            }
        }

        PinSubType.NODE_PATH -> {
            val nodePath = value as? PinNodePathString
            PinValueRow(nodePath?.simpleValue ?: value.value.orEmpty(), enabled && !pin.isLinked) {
                controller?.beginValueEdit(pin)
                NodePickerPreview(context, StringResultCallback { result ->
                    nodePath?.setValue(result)
                    onChanged()
                }, nodePath?.value).show()
            }
        }

        PinSubType.NORMAL, PinSubType.SINGLE_LINE, PinSubType.AUTO_PIN -> {
            if (!inline) {
                PinValueRow(value.value.orEmpty(), enabled && !pin.isLinked) {
                    if (!enabled || pin.isLinked) return@PinValueRow
                    controller?.beginValueEdit(pin)
                    draft = value.value.orEmpty()
                    touched = false
                    inline = true
                }
            } else {
                val focusRequester = remember(pin.id) { FocusRequester() }
                val keyboard = LocalSoftwareKeyboardController.current
                val commit = {
                    if (inline) {
                        inline = false
                        value.setValue(draft)
                        onChanged()
                    }
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.labelSmall,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = {
                        commit()
                        keyboard?.hide()
                    }),
                    modifier = Modifier
                        .widthIn(min = 64.dp, max = 120.dp)
                        .focusRequester(focusRequester)
                        .onFocusChanged {
                            if (!it.isFocused && touched) commit()
                        }
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
                LaunchedEffect(pin.id, inline) {
                    focusRequester.requestFocus()
                    touched = true
                }
            }
        }

        PinSubType.NODE_PATH_TEXT, PinSubType.FILE_CONTENT -> {
            PinValueRow(value.value.orEmpty(), enabled && !pin.isLinked) {
                if (!enabled || pin.isLinked) return@PinValueRow
                controller?.beginValueEdit(pin)
                textDialog = true
            }
            if (textDialog) {
                TextEditDialog(
                    title = "编辑 ${pin.title.orEmpty()}",
                    initial = value.value.orEmpty(),
                    numeric = false,
                    multiline = value.subType == PinSubType.NODE_PATH_TEXT ||
                        value.subType == PinSubType.FILE_CONTENT,
                    onDismiss = {
                        textDialog = false
                        controller?.cancelValueEdit()
                    },
                    onConfirm = { text ->
                        value.setValue(text)
                        textDialog = false
                        onChanged()
                    },
                )
            }
        }

        else -> {
            // URL / 快捷方式 / 铃声 / UI 录制：阶段 2 只出摘要行，专用 Picker 见方案 §6 阶段 4
            PinValueRow(value.value.orEmpty(), enabled = false)
        }
    }
}

// ===== 数字 =====

@Composable
fun NumberEditor(
    pin: Pin,
    value: PinNumber<*>,
    task: Task,
    enabled: Boolean,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val controller = LocalBlueprintController.current
    var textDialog by remember(pin.id) { mutableStateOf(false) }
    var inline by remember(pin.id) { mutableStateOf(false) }
    var draft by remember(pin.id) { mutableStateOf("") }
    var touched by remember(pin.id) { mutableStateOf(false) }

    val readOnlySubType = value.subType == PinSubType.DATE ||
        value.subType == PinSubType.TIME ||
        value.subType == PinSubType.PERIODIC
    val summary = when (value) {
        is PinDate -> AppUtil.formatDate(context, value.value, true)
        is PinTime -> AppUtil.formatTime(context, value.value, true)
        is PinPeriodic -> AppUtil.formatDuration(context, value.value)
        else -> value.toString()
    }

    // 日期/时间/周期走专用 Picker（方案阶段 1.3）
    if (readOnlySubType) {
        DateTimePeriodicEditor(pin, value, summary, enabled, onChanged)
        return
    }

    // 只在卡片内编辑普通数字
    if (!inline) {
        PinValueRow(summary, enabled && !pin.isLinked) {
            controller?.beginValueEdit(pin)
            draft = value.toString()
            touched = false
            inline = true
        }
    } else {
        val focusRequester = remember(pin.id) { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        val decimal = value is PinFloat || value is PinDouble
        val commit = {
            if (inline) {
                if (applyNumberValue(value, draft)) {
                    inline = false
                    onChanged()
                } else {
                    // 非法输入保持旧值，与经典编辑器一致
                    inline = false
                    controller?.cancelValueEdit()
                }
            }
        }
        BasicTextField(
            value = draft,
            onValueChange = { draft = it },
            singleLine = true,
            textStyle = MaterialTheme.typography.labelSmall,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = {
                commit()
                keyboard?.hide()
            }),
            modifier = Modifier
                .widthIn(min = 64.dp, max = 120.dp)
                .focusRequester(focusRequester)
                .onFocusChanged {
                    if (!it.isFocused && touched) commit()
                }
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 4.dp, vertical = 2.dp),
        )
        LaunchedEffect(pin.id, inline) {
            focusRequester.requestFocus()
            touched = true
        }
    }
}

/**
 * 日期 / 时间 / 周期（方案阶段 1.3）：复用经典 MaterialDatePicker / MaterialTimePicker，
 * 取值约定与 `PinWidgetNumber` 保持一致（日期按 UTC 零点存毫秒、周期按 24h 时钟选时长）。
 */
@Composable
private fun DateTimePeriodicEditor(
    pin: Pin,
    value: PinNumber<*>,
    summary: String,
    enabled: Boolean,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val controller = LocalBlueprintController.current
    var menu by remember(pin.id) { mutableStateOf(false) }

    PinValueRow(summary, enabled && !pin.isLinked) {
        controller?.beginValueEdit(pin)
        menu = true
    }

    DropdownMenu(expanded = menu, onDismissRequest = {
        menu = false
        controller?.cancelValueEdit()
    }) {
        DropdownMenuItem(
            text = { Text("选择…") },
            onClick = {
                menu = false
                when (value) {
                    is PinDate -> showDatePicker(context, value, onChanged)
                    is PinTime -> showTimePicker(context, value, onChanged)
                    is PinPeriodic -> showPeriodicPicker(context, value, onChanged)
                    else -> Unit
                }
            },
        )
        if (value is PinDate) {
            DropdownMenuItem(
                text = { Text("今天") },
                onClick = {
                    menu = false
                    // 取本地当天日期再换算成 UTC 零点，与 MaterialDatePicker 的取值约定一致
                    val local = java.util.Calendar.getInstance()
                    val utc = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
                    utc.clear()
                    utc.set(
                        local.get(java.util.Calendar.YEAR),
                        local.get(java.util.Calendar.MONTH),
                        local.get(java.util.Calendar.DAY_OF_MONTH),
                    )
                    value.value = utc.timeInMillis
                    onChanged()
                },
            )
        }
    }
}

private fun showDatePicker(
    context: android.content.Context,
    pin: PinDate,
    onChanged: () -> Unit,
) {
    val activity = findFragmentActivity(context) ?: return
    val constraints = com.google.android.material.datepicker.CalendarConstraints.Builder()
        .setValidator(
            com.google.android.material.datepicker.DateValidatorPointForward.from(
                System.currentTimeMillis() - 48 * 60 * 60 * 1000
            )
        )
        .build()
    val picker = com.google.android.material.datepicker.MaterialDatePicker.Builder
        .datePicker()
        .setSelection(pin.value)
        .setInputMode(com.google.android.material.datepicker.MaterialDatePicker.INPUT_MODE_CALENDAR)
        .setCalendarConstraints(constraints)
        .build()
    picker.show(activity.supportFragmentManager, null)
    picker.addOnPositiveButtonClickListener { selection ->
        pin.value = selection ?: pin.value
        onChanged()
    }
}

private fun showTimePicker(
    context: android.content.Context,
    pin: PinTime,
    onChanged: () -> Unit,
) {
    val activity = findFragmentActivity(context) ?: return
    val calendar = java.util.Calendar.getInstance()
    calendar.timeInMillis = pin.value
    val picker = com.google.android.material.timepicker.MaterialTimePicker.Builder()
        .setInputMode(com.google.android.material.timepicker.MaterialTimePicker.INPUT_MODE_CLOCK)
        .setTimeFormat(com.google.android.material.timepicker.TimeFormat.CLOCK_24H)
        .setHour(calendar.get(java.util.Calendar.HOUR_OF_DAY))
        .setMinute(calendar.get(java.util.Calendar.MINUTE))
        .build()
    picker.show(activity.supportFragmentManager, null)
    picker.addOnPositiveButtonClickListener {
        calendar.set(java.util.Calendar.HOUR_OF_DAY, picker.hour)
        calendar.set(java.util.Calendar.MINUTE, picker.minute)
        calendar.set(java.util.Calendar.SECOND, 0)
        pin.value = calendar.timeInMillis
        onChanged()
    }
}

private fun showPeriodicPicker(
    context: android.content.Context,
    pin: PinPeriodic,
    onChanged: () -> Unit,
) {
    val activity = findFragmentActivity(context) ?: return
    val totalMinutes = java.util.concurrent.TimeUnit.MILLISECONDS.toMinutes(pin.value)
    val picker = com.google.android.material.timepicker.MaterialTimePicker.Builder()
        .setInputMode(com.google.android.material.timepicker.MaterialTimePicker.INPUT_MODE_CLOCK)
        .setTimeFormat(com.google.android.material.timepicker.TimeFormat.CLOCK_24H)
        .setHour((totalMinutes / 60 % 24).toInt())
        .setMinute((totalMinutes % 60).toInt())
        .build()
    picker.show(activity.supportFragmentManager, null)
    picker.addOnPositiveButtonClickListener {
        val last = pin.value
        pin.value = java.util.concurrent.TimeUnit.HOURS.toMillis(picker.hour.toLong()) +
            java.util.concurrent.TimeUnit.MINUTES.toMillis(picker.minute.toLong())
        // 与经典一致：选 0:00 时在「0 时长」和「24 小时」之间切换
        if (picker.hour == 0 && picker.minute == 0) {
            pin.value = if (last == 0L) {
                java.util.concurrent.TimeUnit.HOURS.toMillis(24)
            } else {
                0L
            }
        }
        onChanged()
    }
}

private fun findFragmentActivity(context: android.content.Context): androidx.fragment.app.FragmentActivity? {
    var current: android.content.Context? = context
    while (current is android.content.ContextWrapper) {
        if (current is androidx.fragment.app.FragmentActivity) return current
        current = current.baseContext
    }
    return null
}

private fun applyNumberValue(value: PinNumber<*>, text: String): Boolean {
    return when (value) {
        is PinInteger -> text.trim().toIntOrNull()?.let { value.setValue(it); true } ?: false
        is PinFloat -> text.trim().toFloatOrNull()?.let { value.setValue(it); true } ?: false
        is PinDouble -> text.trim().toDoubleOrNull()?.let { value.setValue(it); true } ?: false
        is PinLong -> text.trim().toLongOrNull()?.let { value.setValue(it); true } ?: false
        else -> false
    }
}

// ===== 布尔 =====

@Composable
fun BooleanEditor(
    pin: Pin,
    value: PinBoolean,
    enabled: Boolean,
    onChanged: () -> Unit,
) {
    val controller = LocalBlueprintController.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(2.dp))
        Switch(
            checked = value.value,
            enabled = enabled && !pin.isLinked,
            onCheckedChange = { checked ->
                controller?.beginValueEdit(pin)
                value.setValue(checked)
                onChanged()
            },
            modifier = Modifier.scale(0.7f),
        )
    }
}

// ===== 下拉 =====

@Composable
fun SelectEditor(
    pin: Pin,
    value: PinSingleSelect,
    task: Task,
    enabled: Boolean,
    onChanged: () -> Unit,
) {
    val controller = LocalBlueprintController.current
    var expanded by remember(pin.id) { mutableStateOf(false) }
    Box {
        PinValueRow(value.value.orEmpty(), enabled && !pin.isLinked) {
            expanded = true
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            for (option in value.options) {
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        expanded = false
                        controller?.beginValueEdit(pin)
                        value.setValue(option)
                        onChanged()
                    },
                )
            }
        }
    }
}

// ===== 值区域（最小~最大） =====

@Composable
fun ValueAreaEditor(
    pin: Pin,
    value: PinValueArea,
    enabled: Boolean,
    onChanged: () -> Unit,
) {
    val controller = LocalBlueprintController.current
    var dialog by remember(pin.id) { mutableStateOf(false) }
    PinValueRow("(${value.min}~${value.max})", enabled && !pin.isLinked) {
        controller?.beginValueEdit(pin)
        dialog = true
    }
    if (dialog) {
        ValueAreaDialog(
            title = "编辑 ${pin.title.orEmpty()}",
            minValue = value.min,
            maxValue = value.max,
            onDismiss = {
                dialog = false
                controller?.cancelValueEdit()
            },
            onConfirm = { minValue, maxValue ->
                value.setMin(minValue)
                value.setMax(maxValue)
                dialog = false
                onChanged()
            },
        )
    }
}

// ===== 颜色 =====

@Composable
fun ColorEditor(
    pin: Pin,
    value: PinColor,
    enabled: Boolean,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val controller = LocalBlueprintController.current
    val info = value.value
    PinValueRow(info.colorString, enabled && !pin.isLinked) {
        controller?.beginValueEdit(pin)
        ColorPickerPreview(context, ResultCallback { result ->
            if (result != null) {
                value.setValue(result)
                onChanged()
            }
        }, info).show()
    }
}

// ===== 应用 =====

@Composable
fun AppEditor(
    pin: Pin,
    value: PinApplication,
    enabled: Boolean,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val controller = LocalBlueprintController.current
    val subType = if (value.subType == PinSubType.NORMAL) PinSubType.SINGLE_APP_WITH_ACTIVITY else value.subType
    val applications = PinApplications(subType)
    if (!value.packageName.isNullOrEmpty()) applications.add(value)
    PinValueRow(value.packageName.orEmpty(), enabled && !pin.isLinked) {
        controller?.beginValueEdit(pin)
        SelectAppDialog(context, applications) {
            val app = applications.firstOrNull() as? PinApplication
            if (app != null) {
                value.setPackageName(app.packageName)
                value.setActivityClasses(app.activityClasses)
            }
            onChanged()
        }.show()
    }
}

// ===== 坐标/区域/触摸/图片/节点 =====

@Composable
fun PointEditor(
    pin: Pin,
    value: PinPoint,
    enabled: Boolean,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val controller = LocalBlueprintController.current
    val point = value.value
    PinValueRow("(${point.x},${point.y})", enabled && !pin.isLinked) {
        controller?.beginValueEdit(pin)
        PointPickerPreview(context, ResultCallback { result ->
            if (result != null) {
                value.setValue(result)
                onChanged()
            }
        }, point).show()
    }
}

@Composable
fun AreaEditor(
    pin: Pin,
    value: PinArea,
    enabled: Boolean,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val controller = LocalBlueprintController.current
    val area = value.value
    PinValueRow("(${area.left},${area.top},${area.right},${area.bottom})", enabled && !pin.isLinked) {
        controller?.beginValueEdit(pin)
        AreaPickerPreview(context, ResultCallback { result ->
            if (result != null) {
                value.setValue(result)
                onChanged()
            }
        }, area).show()
    }
}

@Composable
fun TouchEditor(
    pin: Pin,
    value: PinTouchPath,
    enabled: Boolean,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val controller = LocalBlueprintController.current
    PinValueRow("触摸路径", enabled && !pin.isLinked) {
        controller?.beginValueEdit(pin)
        TouchPickerPreview(context, ResultCallback { result ->
            if (result != null) {
                value.setValue(result.value)
                value.setAnchor(result.anchor)
                onChanged()
            }
        }, value).show()
    }
}

@Composable
fun ImageEditor(
    pin: Pin,
    value: PinImage,
    enabled: Boolean,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val controller = LocalBlueprintController.current
    val bitmap = value.image
    PinValueRow(if (bitmap == null) "未选择图片" else "图片 ${bitmap.width}x${bitmap.height}", enabled && !pin.isLinked) {
        controller?.beginValueEdit(pin)
        ImagePickerPreview(context, ResultCallback { result ->
            if (result != null) {
                value.setImage(result)
                onChanged()
            }
        }, bitmap).show()
    }
}

// ===== 执行/添加/复杂类型 =====

@Composable
fun ExecuteEditor(pin: Pin, value: PinBase) {
    val text = when (value) {
        is top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinStringExecute -> value.value.orEmpty()
        is top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinIconExecute -> value.value.orEmpty()
        else -> "执行"
    }
    PinValueRow(text.ifEmpty { "执行" }, enabled = false)
}

@Composable
fun ComplexRow(pin: Pin, value: PinBase?) {
    // 多选列表（方案阶段 1.3「列表摘要编辑」）：复用经典 MultiSelectDialog
    if (value is PinMultiSelect) {
        val context = LocalContext.current
        val controller = LocalBlueprintController.current
        PinValueRow(value.toString(), enabled = !pin.isLinked) {
            controller?.beginValueEdit(pin)
            showMultiSelectDialog(context, value) {
                controller?.onPinValueChanged(pin)
            }
        }
        return
    }
    val text = when (value) {
        is PinList -> "列表 (${value.size})"
        null -> "—"
        else -> value.toString()
    }
    PinValueRow(text, enabled = false)
}

// 经典多选对话框：确定时把选中项写回 PinMultiSelect
private fun showMultiSelectDialog(
    context: android.content.Context,
    value: PinMultiSelect,
    onChanged: () -> Unit,
) {
    val dialog = top.bogey.touch_tool.ui.blueprint.selecter.multi_select.MultiSelectDialog(context, value)
    com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
        .setTitle(top.bogey.touch_tool.R.string.multi_select)
        .setNegativeButton(top.bogey.touch_tool.R.string.cancel, null)
        .setPositiveButton(top.bogey.touch_tool.R.string.enter) { _, _ ->
            value.clear()
            value.addAll(dialog.selectedObjects)
            onChanged()
        }
        .setView(dialog)
        .show()
}

@Composable
fun AddPinRow(enabled: Boolean = true, onClick: () -> Unit = {}) {
    PinValueRow("＋ 添加针脚", enabled, onClick)
}
