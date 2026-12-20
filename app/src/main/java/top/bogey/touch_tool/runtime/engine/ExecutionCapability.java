package top.bogey.touch_tool.runtime.engine;

import top.bogey.touch_tool.bean.action.Action;

// 由 tools/bench/engine_matrix.py 从 ActionInfo 生成。只有声明的业务类可以进入后续图预检。
public enum ExecutionCapability {
    JAVA, CONTROL, FORMULA, VALUE, HOST;

    // 未声明动作和派生实现均在产生外部效果前选择 Java。
    public static ExecutionCapability of(Action action) {
        Class<?> actual = action.getClass();
        return switch (action.getType()) {
            case MANUAL_START -> actual == top.bogey.touch_tool.bean.action.start.ManualStartAction.class ? CONTROL : JAVA;
            case CUSTOM_START -> actual == top.bogey.touch_tool.bean.action.task.CustomStartAction.class ? CONTROL : JAVA;
            case CUSTOM_END -> actual == top.bogey.touch_tool.bean.action.task.CustomEndAction.class ? CONTROL : JAVA;
            case EXECUTE_TASK -> actual == top.bogey.touch_tool.bean.action.task.ExecuteTaskAction.class ? CONTROL : JAVA;
            case SWITCH_TASK -> actual == top.bogey.touch_tool.bean.action.task.SwitchTaskAction.class ? HOST : JAVA;
            case GET_VARIABLE -> actual == top.bogey.touch_tool.bean.action.variable.GetVariableAction.class ? CONTROL : JAVA;
            case SET_VARIABLE -> actual == top.bogey.touch_tool.bean.action.variable.SetVariableAction.class ? CONTROL : JAVA;
            case IF_LOGIC -> actual == top.bogey.touch_tool.bean.action.logic.IfConditionAction.class ? CONTROL : JAVA;
            case WAIT_IF_LOGIC -> actual == top.bogey.touch_tool.bean.action.logic.WaitConditionAction.class ? CONTROL : JAVA;
            case FOR_LOGIC -> actual == top.bogey.touch_tool.bean.action.logic.ForLoopAction.class ? CONTROL : JAVA;
            case SEQUENCE_LOGIC -> actual == top.bogey.touch_tool.bean.action.logic.SequenceExecuteAction.class ? CONTROL : JAVA;
            case PARALLEL_LOGIC -> actual == top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction.class ? CONTROL : JAVA;
            case DELAY -> actual == top.bogey.touch_tool.bean.action.normal.DelayAction.class ? CONTROL : JAVA;
            case LOG -> actual == top.bogey.touch_tool.bean.action.normal.LoggerAction.class ? HOST : JAVA;
            case MOVE_APP_DISPLAY -> actual == top.bogey.touch_tool.bean.action.app.MoveAppDisplayAction.class ? HOST : JAVA;
            case SEND_TOAST -> actual == top.bogey.touch_tool.bean.action.system.SendToastAction.class ? HOST : JAVA;
            case GET_CURRENT_TIME -> actual == top.bogey.touch_tool.bean.action.system.GetTimeAction.class ? VALUE : JAVA;
            case WS_CLOSE -> actual == top.bogey.touch_tool.bean.action.network.WebSocketCloseAction.class ? HOST : JAVA;
            case NUMBER_ADD -> actual == top.bogey.touch_tool.bean.action.number.NumberAddAction.class ? FORMULA : JAVA;
            case NUMBER_SUB -> actual == top.bogey.touch_tool.bean.action.number.NumberSubAction.class ? FORMULA : JAVA;
            case NUMBER_MUL -> actual == top.bogey.touch_tool.bean.action.number.NumberMulAction.class ? FORMULA : JAVA;
            case NUMBER_DIV -> actual == top.bogey.touch_tool.bean.action.number.NumberDivAction.class ? FORMULA : JAVA;
            case NUMBER_MOD -> actual == top.bogey.touch_tool.bean.action.number.NumberModAction.class ? FORMULA : JAVA;
            case NUMBER_ABS -> actual == top.bogey.touch_tool.bean.action.number.NumberAbsAction.class ? FORMULA : JAVA;
            case NUMBER_GREATER -> actual == top.bogey.touch_tool.bean.action.number.NumberGreaterAction.class ? VALUE : JAVA;
            case NUMBER_RANDOM -> actual == top.bogey.touch_tool.bean.action.number.NumberRandomAction.class ? VALUE : JAVA;
            case NUMBER_TO_INT -> actual == top.bogey.touch_tool.bean.action.number.NumberToIntegerAction.class ? FORMULA : JAVA;
            case CHECK_NUMBER_IN_VALUE_AREA -> actual == top.bogey.touch_tool.bean.action.number.CheckNumberInValueArea.class ? VALUE : JAVA;
            case NUMBER_TO_VALUE_AREA -> actual == top.bogey.touch_tool.bean.action.number.NumberToValueArea.class ? VALUE : JAVA;
            case MATH_EXPRESSION -> actual == top.bogey.touch_tool.bean.action.number.MathExpressionAction.class ? VALUE : JAVA;
            case READ_SCREEN_TEXT -> actual == top.bogey.touch_tool.bean.action.string.ReadScreenTextAction.class ? HOST : JAVA;
            case BOOLEAN_AND -> actual == top.bogey.touch_tool.bean.action.bool.BooleanAndAction.class ? VALUE : JAVA;
            case BOOLEAN_NOT -> actual == top.bogey.touch_tool.bean.action.bool.BooleanNotAction.class ? VALUE : JAVA;
            case CROP_IMAGE -> actual == top.bogey.touch_tool.bean.action.image.CropImageAction.class ? HOST : JAVA;
            case TOUCH -> actual == top.bogey.touch_tool.bean.action.point.TouchAction.class ? HOST : JAVA;
            case WRITE_FILE -> actual == top.bogey.touch_tool.bean.action.file.WriteFileAction.class ? HOST : JAVA;
            case COPY_FILE -> actual == top.bogey.touch_tool.bean.action.file.CopyFileAction.class ? HOST : JAVA;
            default -> JAVA;
        };
    }
}
