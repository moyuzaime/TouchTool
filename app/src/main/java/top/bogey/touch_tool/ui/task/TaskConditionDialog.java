package top.bogey.touch_tool.ui.task;

import android.content.Context;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.AppCompatEditText;
import androidx.appcompat.widget.AppCompatTextView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.variable.GetOrSetVariableAction;
import top.bogey.touch_tool.bean.save.variable.VariableSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.bean.task.condition.TaskCondition;
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionByVariableDialog;
import top.bogey.touch_tool.utils.DisplayUtil;

/**
 * 任务级前置约束编辑对话框：列出、添加、编辑、删除任务的执行条件。
 * 主对话框展示摘要列表，添加/编辑走叠加的编辑表单对话框，确认后回写参数并重建列表。
 */
public class TaskConditionDialog {

    // 变量比较操作码，与 R.array.task_condition_compare_op 下标一一对应
    private static final String[] VARIABLE_OPS = {"eq", "ne", "gt", "lt", "contains"};
    // 数值比较操作码，与 R.array.task_condition_number_op 下标一一对应
    private static final String[] NUMBER_OPS = {"eq", "ne", "gt", "lt", "ge", "le"};
    // 时间格式校验：1~2 位小时 + 2 位分钟
    private static final Pattern TIME_PATTERN = Pattern.compile("^\\d{1,2}:\\d{2}$");

    private TaskConditionDialog() {
    }

    /**
     * 显示任务级前置约束编辑对话框
     */
    public static void show(Context context, Task task) {
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) DisplayUtil.dp2px(context, 16);
        content.setPadding(padding, padding, padding, padding);

        // 条件行与添加按钮所在的列表容器
        LinearLayout listBox = new LinearLayout(context);
        listBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(listBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scrollView = new ScrollView(context);
        scrollView.addView(content, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 条件变化后重建列表并刷新滚动高度
        Runnable[] onDone = {null};
        onDone[0] = () -> {
            rebuildList(context, task, listBox, onDone[0]);
            resizeScrollView(context, content, scrollView);
        };

        // 先建好内容再弹窗
        onDone[0].run();

        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.task_condition_title)
                .setView(scrollView)
                .setPositiveButton(R.string.enter, (dialog, which) -> task.save())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // 重建条件列表与添加按钮
    private static void rebuildList(Context context, Task task, LinearLayout listBox, Runnable onDone) {
        listBox.removeAllViews();

        List<TaskCondition> conditions = task.getConditions();
        if (conditions == null || conditions.isEmpty()) {
            // 空列表灰色提示
            AppCompatTextView empty = new AppCompatTextView(context);
            empty.setText(R.string.task_condition_empty);
            empty.setTextColor(DisplayUtil.getAttrColor(context, android.R.attr.textColorSecondary));
            empty.setGravity(Gravity.CENTER);
            listBox.addView(empty, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            for (int i = 0; i < conditions.size(); i++) {
                TaskCondition condition = conditions.get(i);
                LinearLayout row = buildConditionRow(context, task, condition, i, onDone);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) params.topMargin = (int) DisplayUtil.dp2px(context, 8);
                listBox.addView(row, params);
            }
        }

        // 底部添加按钮
        MaterialButton addButton = new MaterialButton(context);
        addButton.setText(R.string.task_condition_add);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = (int) DisplayUtil.dp2px(context, 8);
        listBox.addView(addButton, params);
        addButton.setOnClickListener(v -> showTypeSelect(context, task, onDone));
    }

    // 单条条件的摘要行
    private static LinearLayout buildConditionRow(Context context, Task task, TaskCondition condition, int index, Runnable onDone) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        // 摘要文案，第 2 条起加与上一条的关系前缀
        String summary = getSummary(context, task, condition);
        if (index > 0) {
            String logic = condition.getLogic() == TaskCondition.Logic.OR
                    ? context.getString(R.string.task_condition_logic_or)
                    : context.getString(R.string.task_condition_logic_and);
            summary = logic + " · " + summary;
        }
        AppCompatTextView text = new AppCompatTextView(context);
        text.setText(summary);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        // 编辑按钮
        MaterialButton edit = makeIconButton(context, R.drawable.icon_edit, context.getString(R.string.task_condition_edit),
                v -> showEdit(context, task, condition, false, onDone));
        row.addView(edit);

        // 删除按钮
        MaterialButton delete = makeIconButton(context, R.drawable.icon_delete, context.getString(R.string.task_condition_delete), v -> {
            task.getConditions().remove(condition);
            onDone.run();
        });
        row.addView(delete);

        return row;
    }

    // 图标样式的操作按钮，仿 CardLayoutView.makeSavedGroupActionButton
    private static MaterialButton makeIconButton(Context context, int iconRes, String desc, View.OnClickListener listener) {
        int size = (int) DisplayUtil.dp2px(context, 48);
        MaterialButton button = new MaterialButton(context, null, com.google.android.material.R.attr.materialIconButtonStyle);
        button.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        button.setIconResource(iconRes);
        button.setIconTint(ColorStateList.valueOf(DisplayUtil.getAttrColor(context, androidx.appcompat.R.attr.colorPrimary)));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setPadding(0, 0, 0, 0);
        button.setContentDescription(desc);
        button.setOnClickListener(listener);
        return button;
    }

    // 条件类型选择对话框
    private static void showTypeSelect(Context context, Task task, Runnable onDone) {
        TaskCondition.ConditionType[] types = TaskCondition.ConditionType.values();
        String[] names = new String[types.length];
        for (int i = 0; i < types.length; i++) {
            names[i] = getTypeName(context, types[i]);
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.task_condition_type)
                .setItems(names, (dialog, which) -> showEdit(context, task, new TaskCondition(types[which]), true, onDone))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // 类型中文名
    private static String getTypeName(Context context, TaskCondition.ConditionType type) {
        return switch (type) {
            case TIME_RANGE -> context.getString(R.string.task_condition_type_time_range);
            case WEEK_DAY -> context.getString(R.string.task_condition_type_week_day);
            case BATTERY_RANGE -> context.getString(R.string.task_condition_type_battery_range);
            case FOREGROUND_APP -> context.getString(R.string.task_condition_type_foreground_app);
            case WIFI_STATE -> context.getString(R.string.task_condition_type_wifi_state);
            case SCREEN_STATE -> context.getString(R.string.task_condition_type_screen_state);
            case VARIABLE_COMPARE -> context.getString(R.string.task_condition_type_variable_compare);
            case NUMBER_COMPARE -> context.getString(R.string.task_condition_type_number_compare);
        };
    }

    // 单条条件的摘要文案
    private static String getSummary(Context context, Task task, TaskCondition condition) {
        switch (condition.getType()) {
            case TIME_RANGE:
                return context.getString(R.string.task_condition_summary_time, condition.arg(0), condition.arg(1));
            case WEEK_DAY: {
                String arg0 = condition.arg(0);
                if (arg0.isEmpty()) return context.getString(R.string.task_condition_type_week_day);
                String[] weekNames = context.getResources().getStringArray(R.array.task_condition_week);
                StringBuilder builder = new StringBuilder();
                for (String part : arg0.split(",")) {
                    try {
                        int day = Integer.parseInt(part.trim());
                        // 数字即 DAY_OF_WEEK，数组下标为数字减一
                        if (day >= 1 && day <= 7) builder.append(weekNames[day - 1]).append(",");
                    } catch (NumberFormatException ignored) {
                    }
                }
                if (builder.length() == 0) return context.getString(R.string.task_condition_type_week_day);
                builder.setLength(builder.length() - 1);
                return context.getString(R.string.task_condition_summary_week, builder);
            }
            case BATTERY_RANGE:
                return context.getString(R.string.task_condition_summary_battery, condition.arg(0), condition.arg(1));
            case FOREGROUND_APP: {
                String arg0 = condition.arg(0);
                return context.getString(R.string.task_condition_summary_foreground, arg0.isEmpty() ? "未设置" : arg0);
            }
            case WIFI_STATE:
                return context.getString("true".equals(condition.arg(0)) ? R.string.task_condition_summary_wifi_on : R.string.task_condition_summary_wifi_off);
            case SCREEN_STATE:
                return context.getString("true".equals(condition.arg(0)) ? R.string.task_condition_summary_screen_on : R.string.task_condition_summary_screen_off);
            case VARIABLE_COMPARE: {
                Variable variable = findVariable(task, condition.arg(0));
                String name = variable == null ? "未找到变量" : variable.getTitle();
                return context.getString(R.string.task_condition_summary_variable, name,
                        opName(context, condition.arg(1), VARIABLE_OPS, R.array.task_condition_compare_op), condition.arg(2));
            }
            case NUMBER_COMPARE:
                return context.getString(R.string.task_condition_summary_number, condition.arg(0),
                        opName(context, condition.arg(2), NUMBER_OPS, R.array.task_condition_number_op), condition.arg(1));
        }
        return "";
    }

    // 查找变量：先任务树内向上找，再找全局变量
    private static Variable findVariable(Task task, String varId) {
        Variable variable = task.upFindVariable(varId);
        if (variable == null) variable = VariableSaver.getInstance().getVar(varId);
        return variable;
    }

    // 变量按钮显示文本：变量标题，找不到显示「变量」
    private static String getVariableButtonText(Context context, Task task, String varId) {
        Variable variable = findVariable(task, varId);
        return variable == null ? context.getString(R.string.task_condition_variable) : variable.getTitle();
    }

    // 操作码转中文文案
    private static String opName(Context context, String code, String[] codes, int arrayRes) {
        String[] names = context.getResources().getStringArray(arrayRes);
        for (int i = 0; i < codes.length; i++) {
            if (codes[i].equals(code)) return names[i];
        }
        return code;
    }

    // 操作码对应下标，未匹配默认取 0
    private static int opIndex(String code, String[] codes) {
        for (int i = 0; i < codes.length; i++) {
            if (codes[i].equals(code)) return i;
        }
        return 0;
    }

    // 添加/编辑单条条件的编辑对话框
    private static void showEdit(Context context, Task task, TaskCondition condition, boolean isNew, Runnable onDone) {
        LinearLayout form = new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) DisplayUtil.dp2px(context, 16);
        form.setPadding(padding, padding, padding, padding);

        // 按类型构建表单，collector 负责校验并回写参数
        Collector collector = switch (condition.getType()) {
            case TIME_RANGE -> buildTimeRange(context, form, condition);
            case WEEK_DAY -> buildWeekDay(context, form, condition);
            case BATTERY_RANGE -> buildBatteryRange(context, form, condition);
            case FOREGROUND_APP -> buildForegroundApp(context, form, condition);
            case WIFI_STATE -> buildBooleanToggle(context, form, condition, context.getString(R.string.task_condition_type_wifi_state),
                    R.string.task_condition_wifi_on, R.string.task_condition_wifi_off);
            case SCREEN_STATE -> buildBooleanToggle(context, form, condition, context.getString(R.string.task_condition_type_screen_state),
                    R.string.task_condition_screen_on, R.string.task_condition_screen_off);
            case VARIABLE_COMPARE -> buildVariableCompare(context, form, task, condition);
            case NUMBER_COMPARE -> buildNumberCompare(context, form, condition);
        };

        // 所有类型末尾追加与上一条的关系
        addLabel(context, form, context.getString(R.string.task_condition_logic));
        BooleanToggle logicToggle = makeBooleanToggle(context, R.string.task_condition_logic_and, R.string.task_condition_logic_or,
                condition.getLogic() == TaskCondition.Logic.OR);
        form.addView(logicToggle.group, formParams(context, true));

        showFormDialog(context, task, condition, isNew, onDone, form, collector, logicToggle);
    }

    // 弹出编辑表单对话框，校验通过才回写
    private static void showFormDialog(Context context, Task task, TaskCondition condition, boolean isNew, Runnable onDone,
                                       LinearLayout form, Collector collector, BooleanToggle logicToggle) {
        ScrollView scrollView = new ScrollView(context);
        scrollView.addView(form, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        resizeScrollView(context, form, scrollView);

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(isNew ? R.string.task_condition_add : R.string.task_condition_edit)
                .setView(scrollView)
                .setPositiveButton(R.string.enter, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        // 校验失败时保持对话框打开
        dialog.setOnShowListener(d -> dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!collector.collect()) return;
            condition.setLogic(logicToggle.isSecond() ? TaskCondition.Logic.OR : TaskCondition.Logic.AND);
            if (isNew) task.getConditions().add(condition);
            dialog.dismiss();
            onDone.run();
        }));
        dialog.show();
    }

    // 时间区间表单
    private static Collector buildTimeRange(Context context, LinearLayout form, TaskCondition condition) {
        AppCompatEditText start = new AppCompatEditText(context);
        start.setHint(R.string.task_condition_time_start);
        start.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        start.setText(condition.arg(0).isEmpty() ? "00:00" : condition.arg(0));
        form.addView(start, formParams(context, true));

        AppCompatEditText end = new AppCompatEditText(context);
        end.setHint(R.string.task_condition_time_end);
        end.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        end.setText(condition.arg(1).isEmpty() ? "23:59" : condition.arg(1));
        form.addView(end, formParams(context, true));

        return () -> {
            String startText = textOf(start);
            String endText = textOf(end);
            if (!TIME_PATTERN.matcher(startText).matches() || !TIME_PATTERN.matcher(endText).matches()) {
                Toast.makeText(context, "时间需为 HH:mm 格式", Toast.LENGTH_SHORT).show();
                return false;
            }
            condition.getArgs().clear();
            condition.getArgs().add(startText);
            condition.getArgs().add(endText);
            return true;
        };
    }

    // 星期表单：7 个可勾选按钮
    private static Collector buildWeekDay(Context context, LinearLayout form, TaskCondition condition) {
        // 解析已选中的星期
        Set<Integer> selected = new HashSet<>();
        for (String part : condition.arg(0).split(",")) {
            try {
                int day = Integer.parseInt(part.trim());
                if (day >= 1 && day <= 7) selected.add(day);
            } catch (NumberFormatException ignored) {
            }
        }

        String[] weekNames = context.getResources().getStringArray(R.array.task_condition_week);
        MaterialButton[] buttons = new MaterialButton[7];
        for (int i = 0; i < buttons.length; i++) {
            MaterialButton button = new MaterialButton(context);
            button.setText(weekNames[i]);
            button.setCheckable(true);
            button.setChecked(selected.contains(i + 1));
            form.addView(button, formParams(context, true));
            buttons[i] = button;
        }

        return () -> {
            // 收集勾选的下标加一，逗号连接
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < buttons.length; i++) {
                if (buttons[i].isChecked()) builder.append(i + 1).append(",");
            }
            if (builder.length() > 0) builder.setLength(builder.length() - 1);
            condition.getArgs().clear();
            condition.getArgs().add(builder.toString());
            return true;
        };
    }

    // 电量区间表单
    private static Collector buildBatteryRange(Context context, LinearLayout form, TaskCondition condition) {
        AppCompatEditText min = new AppCompatEditText(context);
        min.setHint(R.string.task_condition_battery_min);
        min.setInputType(InputType.TYPE_CLASS_NUMBER);
        min.setText(condition.arg(0).isEmpty() ? "0" : condition.arg(0));
        form.addView(min, formParams(context, true));

        AppCompatEditText max = new AppCompatEditText(context);
        max.setHint(R.string.task_condition_battery_max);
        max.setInputType(InputType.TYPE_CLASS_NUMBER);
        max.setText(condition.arg(1).isEmpty() ? "100" : condition.arg(1));
        form.addView(max, formParams(context, true));

        return () -> {
            // 空值回退默认，非整数不通过
            String minText = textOf(min);
            String maxText = textOf(max);
            if (minText.isEmpty()) minText = "0";
            if (maxText.isEmpty()) maxText = "100";
            try {
                Integer.parseInt(minText);
                Integer.parseInt(maxText);
            } catch (NumberFormatException e) {
                Toast.makeText(context, "电量需为整数", Toast.LENGTH_SHORT).show();
                return false;
            }
            condition.getArgs().clear();
            condition.getArgs().add(minText);
            condition.getArgs().add(maxText);
            return true;
        };
    }

    // 前台应用表单
    private static Collector buildForegroundApp(Context context, LinearLayout form, TaskCondition condition) {
        AppCompatEditText edit = new AppCompatEditText(context);
        edit.setHint(R.string.task_condition_foreground_pkg);
        edit.setText(condition.arg(0));
        form.addView(edit, formParams(context, true));

        return () -> {
            condition.getArgs().clear();
            condition.getArgs().add(textOf(edit));
            return true;
        };
    }

    // WiFi/屏幕等二选一开关表单
    private static Collector buildBooleanToggle(Context context, LinearLayout form, TaskCondition condition, String labelText, int onRes, int offRes) {
        addLabel(context, form, labelText);
        // 预选：arg0=="true" 选中第一项
        BooleanToggle toggle = makeBooleanToggle(context, onRes, offRes, !"true".equals(condition.arg(0)));
        form.addView(toggle.group, formParams(context, true));

        return () -> {
            condition.getArgs().clear();
            condition.getArgs().add(toggle.isSecond() ? "false" : "true");
            return true;
        };
    }

    // 变量比较表单
    private static Collector buildVariableCompare(Context context, LinearLayout form, Task task, TaskCondition condition) {
        String[] varId = {condition.arg(0)};
        int[] opIndex = {opIndex(condition.arg(1), VARIABLE_OPS)};

        addLabel(context, form, context.getString(R.string.task_condition_variable));
        MaterialButton variableButton = new MaterialButton(context);
        variableButton.setText(getVariableButtonText(context, task, varId[0]));
        form.addView(variableButton, formParams(context, true));
        variableButton.setOnClickListener(v -> new SelectActionByVariableDialog(context, task, action -> {
            if (action instanceof GetOrSetVariableAction getAction) {
                varId[0] = getAction.getVarId();
                variableButton.setText(getVariableButtonText(context, task, varId[0]));
            }
        }).show());

        addLabel(context, form, context.getString(R.string.task_condition_op));
        addOpSelect(context, form, R.array.task_condition_compare_op, opIndex[0], opIndex);

        AppCompatEditText expected = new AppCompatEditText(context);
        expected.setHint(R.string.task_condition_expected);
        expected.setText(condition.arg(2));
        form.addView(expected, formParams(context, true));

        return () -> {
            condition.getArgs().clear();
            condition.getArgs().add(varId[0]);
            condition.getArgs().add(VARIABLE_OPS[opIndex[0]]);
            condition.getArgs().add(textOf(expected));
            return true;
        };
    }

    // 数值比较表单
    private static Collector buildNumberCompare(Context context, LinearLayout form, TaskCondition condition) {
        // 左值/右值并列输入
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.HORIZONTAL);
        form.addView(box, formParams(context, true));

        AppCompatEditText left = new AppCompatEditText(context);
        left.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        left.setText(condition.arg(0));
        AppCompatEditText right = new AppCompatEditText(context);
        right.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        right.setText(condition.arg(1));

        box.addView(makeLabeledColumn(context, "左值", left), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        rightParams.leftMargin = (int) DisplayUtil.dp2px(context, 8);
        box.addView(makeLabeledColumn(context, "右值", right), rightParams);

        // 操作码存在 arg2
        int[] opIndex = {opIndex(condition.arg(2), NUMBER_OPS)};
        addLabel(context, form, context.getString(R.string.task_condition_op));
        addOpSelect(context, form, R.array.task_condition_number_op, opIndex[0], opIndex);

        return () -> {
            // 空值回退 0，非数字不通过
            String leftText = textOf(left);
            String rightText = textOf(right);
            if (leftText.isEmpty()) leftText = "0";
            if (rightText.isEmpty()) rightText = "0";
            try {
                Double.parseDouble(leftText);
                Double.parseDouble(rightText);
            } catch (NumberFormatException e) {
                Toast.makeText(context, "数值需为数字", Toast.LENGTH_SHORT).show();
                return false;
            }
            condition.getArgs().clear();
            condition.getArgs().add(leftText);
            condition.getArgs().add(rightText);
            condition.getArgs().add(NUMBER_OPS[opIndex[0]]);
            return true;
        };
    }

    // 比较方式选择按钮，indexHolder 记录选中下标
    private static void addOpSelect(Context context, LinearLayout form, int arrayRes, int initialIndex, int[] indexHolder) {
        String[] names = context.getResources().getStringArray(arrayRes);
        MaterialButton button = new MaterialButton(context);
        button.setText(names[initialIndex]);
        form.addView(button, formParams(context, true));
        button.setOnClickListener(v -> new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.task_condition_op)
                .setItems(names, (dialog, which) -> {
                    indexHolder[0] = which;
                    button.setText(names[which]);
                })
                .setNegativeButton(R.string.cancel, null)
                .show());
    }

    // 带小字标签的竖排输入列
    private static LinearLayout makeLabeledColumn(Context context, String labelText, AppCompatEditText edit) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        AppCompatTextView label = new AppCompatTextView(context);
        label.setText(labelText);
        label.setTextSize(12);
        label.setTextColor(DisplayUtil.getAttrColor(context, android.R.attr.textColorSecondary));
        column.addView(label);
        column.addView(edit, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return column;
    }

    // 小字标签
    private static void addLabel(Context context, LinearLayout form, String text) {
        AppCompatTextView label = new AppCompatTextView(context);
        label.setText(text);
        label.setTextSize(12);
        label.setTextColor(DisplayUtil.getAttrColor(context, android.R.attr.textColorSecondary));
        form.addView(label, formParams(context, true));
    }

    // 表单控件的整行布局参数
    private static LinearLayout.LayoutParams formParams(Context context, boolean topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (topMargin) params.topMargin = (int) DisplayUtil.dp2px(context, 8);
        return params;
    }

    // 输入框文本
    private static String textOf(AppCompatEditText edit) {
        return edit.getText() == null ? "" : edit.getText().toString().trim();
    }

    // 按内容实际高度设定滚动视图高度，超过屏幕六成才限高滚动
    private static void resizeScrollView(Context context, View content, ScrollView scrollView) {
        android.graphics.Rect screenArea = DisplayUtil.getScreenArea(context);
        int widthSpec = View.MeasureSpec.makeMeasureSpec(screenArea.width() - (int) DisplayUtil.dp2px(context, 64), View.MeasureSpec.AT_MOST);
        content.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int maxHeight = (int) (screenArea.height() * 0.6);
        int height = Math.max((int) DisplayUtil.dp2px(context, 1), Math.min(content.getMeasuredHeight(), maxHeight));
        scrollView.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
    }

    // 构建二选一的 checkable 按钮组，secondSelected 为 true 时选中第二项
    private static BooleanToggle makeBooleanToggle(Context context, int firstRes, int secondRes, boolean secondSelected) {
        MaterialButtonToggleGroup group = new MaterialButtonToggleGroup(context);
        group.setSingleSelection(true);
        group.setSelectionRequired(true);
        MaterialButton first = new MaterialButton(context);
        first.setText(firstRes);
        first.setId(View.generateViewId());
        group.addView(first, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        MaterialButton second = new MaterialButton(context);
        second.setText(secondRes);
        second.setId(View.generateViewId());
        group.addView(second, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        group.check(secondSelected ? second.getId() : first.getId());
        return new BooleanToggle(group, second.getId());
    }

    // 二选一按钮组封装
    private static class BooleanToggle {
        final MaterialButtonToggleGroup group;
        // 第二个选项的按钮 id
        final int secondId;

        private BooleanToggle(MaterialButtonToggleGroup group, int secondId) {
            this.group = group;
            this.secondId = secondId;
        }

        // 是否选中第二项
        boolean isSecond() {
            return group.getCheckedButtonId() == secondId;
        }
    }

    // 表单收集器：校验并回写参数，失败返回 false
    @FunctionalInterface
    private interface Collector {
        boolean collect();
    }
}
