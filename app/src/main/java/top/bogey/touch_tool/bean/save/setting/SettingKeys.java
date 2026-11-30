package top.bogey.touch_tool.bean.save.setting;

// 设置键的单一事实源：SettingSaver 里每个键都引用这里的常量，
// 新增设置项必须在这里登记，键名与使用方不一致由 SettingGuardTest 拦下
public class SettingKeys {
    private SettingKeys() {
    }

    /// 运行次数
    public final static String APP_RUN_TIMES = "APP_RUN_TIMES";

    /// 运行错误
    public final static String APP_RUNNING_ERROR = "APP_RUNNING_ERROR";

    /// 悬浮窗位置
    public final static String FLOAT_VIEW_POS = "FLOAT_VIEW_POS";

    /// 控件选择器选择方式
    public final static String NODE_PICKER_PICK_TYPE = "NODE_PICKER_PICK_TYPE";

    /// 服务是否已启用
    public final static String APP_SERVICE = "APP_SERVICE";

    /// 是否已显示服务开启提示
    public final static String SHOW_APP_SERVICE_ENABLE_TIPS = "SHOW_APP_SERVICE_ENABLE_TIPS";

    /// 隐藏应用后台
    public final static String APP_HIDE_ACTIVITY_BACKGROUND = "APP_HIDE_ACTIVITY_BACKGROUND";

    /// 前台保活服务
    public final static String APP_KEEP_ALIVE_SERVICE = "APP_KEEP_ALIVE_SERVICE";

    /// 超级用户权限
    public final static String PERMISSION_SUPER_USER = "PERMISSION_SUPER_USER";

    /// 通知权限
    public final static String PERMISSION_NOTIFICATION = "PERMISSION_NOTIFICATION";

    /// 精确时间权限
    public final static String PERMISSION_EXACT_ALARM = "PERMISSION_EXACT_ALARM";

    /// 蓝牙权限
    public final static String PERMISSION_BLUETOOTH = "PERMISSION_BLUETOOTH";

    /// 定位权限
    public final static String PERMISSION_LOCATION = "PERMISSION_LOCATION";

    /// 自动备份
    public final static String TASK_AUTO_BACKUP = "AUTO_BACKUP";

    public final static String TASK_AUTO_BACKUP_TIMES = "AUTO_BACKUP_TIMES";

    /// 是否手势轨迹
    public final static String TASK_GESTURE_TRACE = "TASK_GESTURE_TRACE";

    /// 是否显示目标标记
    public final static String TASK_TARGET_MARK = "TASK_TARGET_MARK";

    /// 是否显示任务运行提示
    public final static String TASK_RUNNING_TIPS = "TASK_RUNNING_TIPS";

    /// 是否记录任务详细日志
    public final static String TASK_DETAIL_LOG = "TASK_DETAIL_LOG";

    /// 是否每次重置任务运行日志
    public final static String TASK_RESET_DETAIL_LOG = "TASK_RESET_DETAIL_LOG";

    /// 是否启用音量键关闭任务
    public final static String TASK_VOLUME_KEY_STOP = "TASK_VOLUME_KEY_STOP";

    public final static String LLM_BASE_URL = "LLM_BASE_URL";

    public final static String LLM_MODEL = "LLM_MODEL";

    public final static String LLM_API_KEY = "LLM_API_KEY";

    public final static String LLM_PROFILES_JSON = "LLM_PROFILES_JSON";

    public final static String LLM_ACTIVE_PROFILE_ID = "LLM_ACTIVE_PROFILE_ID";

    public final static String LLM_PROFILES_MIGRATED = "LLM_PROFILES_MIGRATED";

    public final static String TASK_QUICK_TASK_ID = "TASK_TILE_TASK_ID";

    /// 单次任务运行的并行分支上限（0 = 不限制）
    public final static String TASK_BRANCH_LIMIT = "TASK_BRANCH_LIMIT";

    /// 蓝图是否可编辑
    public final static String BLUEPRINT_EDITABLE = "BLUEPRINT_EDITABLE";

    /// 蓝图最后打开的分组
    public final static String BLUEPRINT_LAST_GROUP = "BLUEPRINT_LAST_GROUP";

    public final static String APP_AUTO_RESTART_SERVICE = "APP_AUTO_RESTART_SERVICE";

    public final static String APP_AUTO_START = "APP_AUTO_START";

    public final static String APP_LOG_EVENT = "APP_LOG_EVENT";

    /// 蓝图最后打开的子分组
    public final static String BLUEPRINT_LAST_SUB_GROUP = "BLUEPRINT_LAST_SUB_GROUP";

    /// 蓝图卡片搜索展开状态
    public final static String BLUEPRINT_CARD_SEARCH_EXPAND = "BLUEPRINT_CARD_SEARCH_EXPAND";

    /// 蓝图卡片默认展开状态
    public final static String BLUEPRINT_CARD_EXPAND_STATE = "BLUEPRINT_CARD_EXPAND_STATE";

    /// 蓝图卡片整理时默认间距
    public final static String BLUEPRINT_CARD_ARRANGE_PADDING = "BLUEPRINT_CARD_ARRANGE_PADDING";

    /// 蓝图搜索带拼音
    public final static String BLUEPRINT_SEARCH_WITH_PINYIN = "BLUEPRINT_SEARCH_WITH_PINYIN";

    /// 蓝图搜索带位置
    public final static String BLUEPRINT_SEARCH_WITH_POSITION = "BLUEPRINT_SEARCH_WITH_POSITION";

    /// 蓝图搜索带大小写
    public final static String BLUEPRINT_SEARCH_WITH_CASE = "BLUEPRINT_SEARCH_WITH_CASE";

    /// 蓝图搜索带正则
    public final static String BLUEPRINT_SEARCH_WITH_REGEX = "BLUEPRINT_SEARCH_WITH_REGEX";

    /// 小窗优化
    public final static String FREE_FORM_OPTIMIZE = "FREE_FORM_OPTIMIZE";

    /// 夜间模式
    public final static String NIGHT_MODE = "NIGHT_MODE";

    /// 动态颜色
    public final static String DYNAMIC_COLOR = "DYNAMIC_COLOR";

    public final static String DYNAMIC_COLOR_OPTIONS = "DYNAMIC_COLOR_OPTIONS";

    /// 手动执行悬浮窗展开状态
    public final static String MANUAL_PLAY_VIEW_EXPAND_STATE = "MANUAL_PLAY_VIEW_EXPAND_STATE";

    /// 手动执行悬浮窗位置
    public final static String MANUAL_PLAY_VIEW_POS = "MANUAL_PLAY_VIEW_POS";

    /// 手动执行悬浮窗显示时机
    public final static String MANUAL_PLAY_VIEW_SHOW_TYPE = "MANUAL_PLAY_VIEW_SHOW_TYPE";

    /// 手动执行悬浮窗按钮暂停/停止
    public final static String MANUAL_PLAY_VIEW_BUTTON_PAUSE_TYPE = "MANUAL_PLAY_VIEW_BUTTON_PAUSE_TYPE";

    /// 手动执行悬浮窗按钮长按跳转
    public final static String MANUAL_PLAY_VIEW_BUTTON_LONG_PRESS_JUMP = "MANUAL_PLAY_VIEW_BUTTON_LONG_PRESS_JUMP";

    /// 手动执行悬浮窗隐藏策略
    public final static String MANUAL_PLAY_VIEW_HIDE_TYPE = "MANUAL_PLAY_VIEW_HIDE_TYPE";

    /// 手动执行悬浮窗是否截屏时隐藏
    public final static String MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT = "MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT";

    /// 手动执行悬浮窗按钮是否执行时隐藏
    public final static String MANUAL_PLAY_VIEW_BUTTON_HIDE_WHEN_EXECUTE = "MANUAL_PLAY_VIEW_HIDE_WHEN_EXECUTE";

    /// 手动执行悬浮窗是否未使用时淡化
    public final static String MANUAL_PLAY_VIEW_NOT_USED_FADE = "MANUAL_PLAY_VIEW_NOT_USED_FADE";

    /// 手动执行悬浮窗淡化程度
    public final static String MANUAL_PLAY_VIEW_NOT_USED_FADE_LEVEL = "MANUAL_PLAY_VIEW_NOT_USED_FADE_LEVEL";

    /// 手动执行悬浮窗贴边距离
    public final static String MANUAL_PLAY_VIEW_PADDING = "MANUAL_PLAY_VIEW_PADDING";

    /// 手动执行悬浮窗按钮宽度
    public final static String MANUAL_PLAY_VIEW_BUTTON_WIDTH = "MANUAL_PLAY_VIEW_BUTTON_WIDTH";

    /// 手动执行悬浮窗按钮高度
    public final static String MANUAL_PLAY_VIEW_BUTTON_HEIGHT = "MANUAL_PLAY_VIEW_BUTTON_HEIGHT";

    /// 手动执行悬浮窗独立按钮大小
    public final static String MANUAL_PLAY_VIEW_SINGLE_BUTTON_SIZE = "MANUAL_PLAY_VIEW_SINGLE_BUTTON_SIZE";

    /// 手动执行悬浮窗收起时宽度
    public final static String MANUAL_PLAY_VIEW_ZOOM_SIZE = "MANUAL_PLAY_VIEW_ZOOM_SIZE";
}
