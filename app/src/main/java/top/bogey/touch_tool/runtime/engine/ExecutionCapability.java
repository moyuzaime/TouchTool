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
            case SEND_BROADCAST -> actual == top.bogey.touch_tool.bean.action.system.SendBroadcastAction.class ? HOST : JAVA;
            case SEND_TOAST -> actual == top.bogey.touch_tool.bean.action.system.SendToastAction.class ? HOST : JAVA;
            case GET_CURRENT_TIME -> actual == top.bogey.touch_tool.bean.action.system.GetTimeAction.class ? VALUE : JAVA;
            case HTTP_REQUEST -> actual == top.bogey.touch_tool.bean.action.network.HttpRequestAction.class ? HOST : JAVA;
            case HTTP_SERVER_RESPONSE -> actual == top.bogey.touch_tool.bean.action.network.HttpServerResponseAction.class ? HOST : JAVA;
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
            case STRING_FROM_OBJECT -> actual == top.bogey.touch_tool.bean.action.string.StringFromObjectAction.class ? VALUE : JAVA;
            case STRING_TO_NUMBER -> actual == top.bogey.touch_tool.bean.action.string.StringToNumberAction.class ? VALUE : JAVA;
            case STRING_APPEND -> actual == top.bogey.touch_tool.bean.action.string.StringAppendAction.class ? VALUE : JAVA;
            case STRING_SUBSTRING -> actual == top.bogey.touch_tool.bean.action.string.StringSubStringAction.class ? VALUE : JAVA;
            case STRING_SPLIT -> actual == top.bogey.touch_tool.bean.action.string.StringSplitAction.class ? VALUE : JAVA;
            case STRING_EQUAL -> actual == top.bogey.touch_tool.bean.action.string.StringEqualAction.class ? VALUE : JAVA;
            case STRING_REPLACE -> actual == top.bogey.touch_tool.bean.action.string.StringReplaceAction.class ? VALUE : JAVA;
            case PARSE_JSON -> actual == top.bogey.touch_tool.bean.action.string.ParseJsonAction.class ? VALUE : JAVA;
            case READ_SCREEN_TEXT -> actual == top.bogey.touch_tool.bean.action.string.ReadScreenTextAction.class ? HOST : JAVA;
            case BOOLEAN_AND -> actual == top.bogey.touch_tool.bean.action.bool.BooleanAndAction.class ? VALUE : JAVA;
            case BOOLEAN_NOT -> actual == top.bogey.touch_tool.bean.action.bool.BooleanNotAction.class ? VALUE : JAVA;
            case CROP_IMAGE -> actual == top.bogey.touch_tool.bean.action.image.CropImageAction.class ? HOST : JAVA;
            case COLOR_EQUAL -> actual == top.bogey.touch_tool.bean.action.image.ColorEqualAction.class ? VALUE : JAVA;
            case AREA_TO_INT -> actual == top.bogey.touch_tool.bean.action.area.AreaToIntegerAction.class ? VALUE : JAVA;
            case AREA_FROM_INT -> actual == top.bogey.touch_tool.bean.action.area.AreaFromIntegerAction.class ? VALUE : JAVA;
            case AREA_OFFSET -> actual == top.bogey.touch_tool.bean.action.area.AreaOffsetAction.class ? VALUE : JAVA;
            case CHECK_AREA_CONTAIN_POS -> actual == top.bogey.touch_tool.bean.action.area.CheckAreaContainPosAction.class ? VALUE : JAVA;
            case CHECK_AREA_RELATION -> actual == top.bogey.touch_tool.bean.action.area.CheckAreaRelationAction.class ? VALUE : JAVA;
            case GET_AREA_INTERSECTION -> actual == top.bogey.touch_tool.bean.action.area.GetAreaIntersectionAction.class ? VALUE : JAVA;
            case GET_AREA_CENTER -> actual == top.bogey.touch_tool.bean.action.area.GetAreaCenterAction.class ? VALUE : JAVA;
            case POINT_TO_INT -> actual == top.bogey.touch_tool.bean.action.point.PointToIntegerAction.class ? VALUE : JAVA;
            case POINT_FROM_INT -> actual == top.bogey.touch_tool.bean.action.point.PointFromIntegerAction.class ? VALUE : JAVA;
            case POINT_OFFSET -> actual == top.bogey.touch_tool.bean.action.point.PointOffsetAction.class ? VALUE : JAVA;
            case TOUCH -> actual == top.bogey.touch_tool.bean.action.point.TouchAction.class ? HOST : JAVA;
            case LIST_MAKE -> actual == top.bogey.touch_tool.bean.action.list.MakeListAction.class ? VALUE : JAVA;
            case LIST_SIZE -> actual == top.bogey.touch_tool.bean.action.list.ListSizeAction.class ? VALUE : JAVA;
            case LIST_IS_EMPTY -> actual == top.bogey.touch_tool.bean.action.list.ListIsEmptyAction.class ? VALUE : JAVA;
            case LIST_CONTAIN -> actual == top.bogey.touch_tool.bean.action.list.ListContainAction.class ? VALUE : JAVA;
            case LIST_ADD -> actual == top.bogey.touch_tool.bean.action.list.ListAddAction.class ? CONTROL : JAVA;
            case LIST_REMOVE -> actual == top.bogey.touch_tool.bean.action.list.ListRemoveAction.class ? CONTROL : JAVA;
            case LIST_REMOVE_OBJECT -> actual == top.bogey.touch_tool.bean.action.list.ListRemoveObjectAction.class ? CONTROL : JAVA;
            case LIST_APPEND -> actual == top.bogey.touch_tool.bean.action.list.ListAppendAction.class ? CONTROL : JAVA;
            case LIST_CLEAR -> actual == top.bogey.touch_tool.bean.action.list.ListClearAction.class ? CONTROL : JAVA;
            case LIST_GET -> actual == top.bogey.touch_tool.bean.action.list.ListGetAction.class ? VALUE : JAVA;
            case LIST_SET -> actual == top.bogey.touch_tool.bean.action.list.ListSetAction.class ? CONTROL : JAVA;
            case LIST_INDEX_OF -> actual == top.bogey.touch_tool.bean.action.list.ListIndexOfAction.class ? VALUE : JAVA;
            case LIST_SUBLIST -> actual == top.bogey.touch_tool.bean.action.list.ListSubListAction.class ? VALUE : JAVA;
            case LIST_REVERSE -> actual == top.bogey.touch_tool.bean.action.list.ListReverseAction.class ? CONTROL : JAVA;
            case MAP_MAKE -> actual == top.bogey.touch_tool.bean.action.map.MakeMapAction.class ? VALUE : JAVA;
            case MAP_SIZE -> actual == top.bogey.touch_tool.bean.action.map.MapSizeAction.class ? VALUE : JAVA;
            case MAP_IS_EMPTY -> actual == top.bogey.touch_tool.bean.action.map.MapIsEmptyAction.class ? VALUE : JAVA;
            case MAP_CONTAIN_KEY -> actual == top.bogey.touch_tool.bean.action.map.MapContainKeyAction.class ? VALUE : JAVA;
            case MAP_CONTAIN_VALUE -> actual == top.bogey.touch_tool.bean.action.map.MapContainValueAction.class ? VALUE : JAVA;
            case MAP_SET -> actual == top.bogey.touch_tool.bean.action.map.MapSetAction.class ? CONTROL : JAVA;
            case MAP_REMOVE -> actual == top.bogey.touch_tool.bean.action.map.MapRemoveAction.class ? CONTROL : JAVA;
            case MAP_APPEND -> actual == top.bogey.touch_tool.bean.action.map.MapAppendAction.class ? CONTROL : JAVA;
            case MAP_CLEAR -> actual == top.bogey.touch_tool.bean.action.map.MapClearAction.class ? CONTROL : JAVA;
            case MAP_GET -> actual == top.bogey.touch_tool.bean.action.map.MapGetAction.class ? VALUE : JAVA;
            case MAP_KEYS -> actual == top.bogey.touch_tool.bean.action.map.MapGetKeysAction.class ? VALUE : JAVA;
            case MAP_VALUES -> actual == top.bogey.touch_tool.bean.action.map.MapGetValuesAction.class ? VALUE : JAVA;
            case WRITE_FILE -> actual == top.bogey.touch_tool.bean.action.file.WriteFileAction.class ? HOST : JAVA;
            case COPY_FILE -> actual == top.bogey.touch_tool.bean.action.file.CopyFileAction.class ? HOST : JAVA;
            default -> JAVA;
        };
    }
}
