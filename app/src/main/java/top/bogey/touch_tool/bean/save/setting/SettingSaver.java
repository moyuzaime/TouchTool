package top.bogey.touch_tool.bean.save.setting;

import android.app.Activity;
import android.app.Application;
import android.graphics.Point;

import top.bogey.touch_tool.bean.save.setting.special.AppHideActivityBackground;
import top.bogey.touch_tool.bean.save.setting.special.AppKeepAliveService;
import top.bogey.touch_tool.bean.save.setting.special.AppRunTimes;
import top.bogey.touch_tool.bean.save.setting.special.DynamicColor;
import top.bogey.touch_tool.bean.save.setting.special.DynamicColorOption;
import top.bogey.touch_tool.bean.save.setting.special.NightMode;
import top.bogey.touch_tool.bean.save.setting.special.PermissionExactAlarm;

public class SettingSaver {
    private static SettingSaver instance;

    public static SettingSaver getInstance() {
        synchronized (SettingSaver.class) {
            if (instance == null) {
                instance = new SettingSaver();
            }
        }
        return instance;
    }

    /// 自动记录型

    /// 运行次数
    public final static AppRunTimes APP_RUN_TIMES = new AppRunTimes(SettingKeys.APP_RUN_TIMES);
    /// 运行错误
    public final static SettingSave<String> APP_RUNNING_ERROR = new SettingSave<>(SettingKeys.APP_RUNNING_ERROR);

    /// 悬浮窗位置
    public final static SettingSave<Point> FLOAT_VIEW_POS = new SettingSave<>(SettingKeys.FLOAT_VIEW_POS);
    /// 控件选择器选择方式
    public final static SettingSave<Integer> NODE_PICKER_PICK_TYPE = new SettingSave<>(SettingKeys.NODE_PICKER_PICK_TYPE);


    /// 应用设置
    /// 服务是否已启用
    public final static SettingSave<Boolean> APP_SERVICE = new SettingSave<>(SettingKeys.APP_SERVICE);
    /// 用户是否主动关闭过服务总开关
    public final static SettingSave<Boolean> APP_SERVICE_MANUAL_OFF = new SettingSave<>(SettingKeys.APP_SERVICE_MANUAL_OFF);
    /// 是否已显示服务开启提示
    public final static SettingSave<Boolean> SHOW_APP_SERVICE_ENABLE_TIPS = new SettingSave<>(SettingKeys.SHOW_APP_SERVICE_ENABLE_TIPS);
    /// 隐藏应用后台
    public final static AppHideActivityBackground APP_HIDE_ACTIVITY_BACKGROUND = new AppHideActivityBackground(SettingKeys.APP_HIDE_ACTIVITY_BACKGROUND);
    /// 前台保活服务
    public final static AppKeepAliveService APP_KEEP_ALIVE_SERVICE = new AppKeepAliveService(SettingKeys.APP_KEEP_ALIVE_SERVICE);

    /// 权限
    /// 超级用户权限
    public final static SettingSave<Integer> PERMISSION_SUPER_USER = new SettingSave<>(SettingKeys.PERMISSION_SUPER_USER);
    /// 通知权限
    public final static SettingSave<Integer> PERMISSION_NOTIFICATION = new SettingSave<>(SettingKeys.PERMISSION_NOTIFICATION);
    /// 精确时间权限
    public final static PermissionExactAlarm PERMISSION_EXACT_ALARM = new PermissionExactAlarm(SettingKeys.PERMISSION_EXACT_ALARM);
    /// 蓝牙权限
    public final static SettingSave<Boolean> PERMISSION_BLUETOOTH = new SettingSave<>(SettingKeys.PERMISSION_BLUETOOTH);
    /// 定位权限
    public final static SettingSave<Boolean> PERMISSION_LOCATION = new SettingSave<>(SettingKeys.PERMISSION_LOCATION);

    /// 任务设置
    /// 自动备份
    public final static SettingSave<Integer> TASK_AUTO_BACKUP = new SettingSave<>(SettingKeys.TASK_AUTO_BACKUP);
    public final static SettingSave<Integer> TASK_AUTO_BACKUP_TIMES = new SettingSave<>(SettingKeys.TASK_AUTO_BACKUP_TIMES);
    /// 是否手势轨迹
    public final static SettingSave<Boolean> TASK_GESTURE_TRACE = new SettingSave<>(SettingKeys.TASK_GESTURE_TRACE);
    /// 是否显示目标标记
    public final static SettingSave<Boolean> TASK_TARGET_MARK = new SettingSave<>(SettingKeys.TASK_TARGET_MARK);
    /// 是否显示任务运行提示
    public final static SettingSave<Boolean> TASK_RUNNING_TIPS = new SettingSave<>(SettingKeys.TASK_RUNNING_TIPS);
    /// 是否记录任务详细日志
    public final static SettingSave<Boolean> TASK_DETAIL_LOG = new SettingSave<>(SettingKeys.TASK_DETAIL_LOG);
    /// 是否每次重置任务运行日志
    public final static SettingSave<Boolean> TASK_RESET_DETAIL_LOG = new SettingSave<>(SettingKeys.TASK_RESET_DETAIL_LOG);
    /// 是否启用音量键关闭任务
    public final static SettingSave<Boolean> TASK_VOLUME_KEY_STOP = new SettingSave<>(SettingKeys.TASK_VOLUME_KEY_STOP);

    // 云端 LLM（OpenAI 兼容协议三件套）
    public final static SettingSave<String> LLM_BASE_URL = new SettingSave<>(SettingKeys.LLM_BASE_URL);
    public final static SettingSave<String> LLM_MODEL = new SettingSave<>(SettingKeys.LLM_MODEL);
    public final static SettingSave<String> LLM_API_KEY = new SettingSave<>(SettingKeys.LLM_API_KEY);
    public final static SettingSave<String> LLM_PROFILES_JSON = new SettingSave<>(SettingKeys.LLM_PROFILES_JSON);
    public final static SettingSave<String> LLM_ACTIVE_PROFILE_ID = new SettingSave<>(SettingKeys.LLM_ACTIVE_PROFILE_ID);
    public final static SettingSave<Boolean> LLM_PROFILES_MIGRATED = new SettingSave<>(SettingKeys.LLM_PROFILES_MIGRATED);

    // 快捷任务（磁贴与桌面小部件共享的任务配置）
    public final static SettingSave<String> TASK_QUICK_TASK_ID = new SettingSave<>(SettingKeys.TASK_QUICK_TASK_ID);
    /// 单次任务运行的并行分支上限（0 = 不限制）
    public final static SettingSave<Integer> TASK_BRANCH_LIMIT = new SettingSave<>(SettingKeys.TASK_BRANCH_LIMIT);

    /// 蓝图设置
    /// 蓝图是否可编辑
    public final static SettingSave<Boolean> BLUEPRINT_EDITABLE = new SettingSave<>(SettingKeys.BLUEPRINT_EDITABLE);
    /// 蓝图最后打开的分组
    public final static SettingSave<String> BLUEPRINT_LAST_GROUP = new SettingSave<>(SettingKeys.BLUEPRINT_LAST_GROUP);
    // 是否记录无障碍界面事件（逐条格式化开销大，默认关闭）
    // 服务掉线时自动重绑
    public final static SettingSave<Boolean> APP_AUTO_RESTART_SERVICE = new SettingSave<>(SettingKeys.APP_AUTO_RESTART_SERVICE);
    // 开机自启
    public final static SettingSave<Boolean> APP_AUTO_START = new SettingSave<>(SettingKeys.APP_AUTO_START);
    public final static SettingSave<Boolean> APP_LOG_EVENT = new SettingSave<>(SettingKeys.APP_LOG_EVENT);
    /// 蓝图最后打开的子分组
    public final static SettingSave<String> BLUEPRINT_LAST_SUB_GROUP = new SettingSave<>(SettingKeys.BLUEPRINT_LAST_SUB_GROUP);
    /// 蓝图卡片搜索展开状态
    public final static SettingSave<Boolean> BLUEPRINT_CARD_SEARCH_EXPAND = new SettingSave<>(SettingKeys.BLUEPRINT_CARD_SEARCH_EXPAND);
    /// 蓝图卡片默认展开状态
    public final static SettingSave<Integer> BLUEPRINT_CARD_EXPAND_STATE = new SettingSave<>(SettingKeys.BLUEPRINT_CARD_EXPAND_STATE);
    /// 蓝图卡片整理时默认间距
    public final static SettingSave<Integer> BLUEPRINT_CARD_ARRANGE_PADDING = new SettingSave<>(SettingKeys.BLUEPRINT_CARD_ARRANGE_PADDING);

    public final static SettingSave<Boolean> COMPOSE_BLUEPRINT = new SettingSave<>(SettingKeys.COMPOSE_BLUEPRINT);
    /// 蓝图搜索带拼音
    public final static SettingSave<Boolean> BLUEPRINT_SEARCH_WITH_PINYIN = new SettingSave<>(SettingKeys.BLUEPRINT_SEARCH_WITH_PINYIN);
    /// 蓝图搜索带位置
    public final static SettingSave<Boolean> BLUEPRINT_SEARCH_WITH_POSITION = new SettingSave<>(SettingKeys.BLUEPRINT_SEARCH_WITH_POSITION);
    /// 蓝图搜索带大小写
    public final static SettingSave<Boolean> BLUEPRINT_SEARCH_WITH_CASE = new SettingSave<>(SettingKeys.BLUEPRINT_SEARCH_WITH_CASE);
    /// 蓝图搜索带正则
    public final static SettingSave<Boolean> BLUEPRINT_SEARCH_WITH_REGEX = new SettingSave<>(SettingKeys.BLUEPRINT_SEARCH_WITH_REGEX);

    /// 偏好设置
    /// 小窗优化
    public final static SettingSave<Boolean> FREE_FORM_OPTIMIZE = new SettingSave<>(SettingKeys.FREE_FORM_OPTIMIZE);
    /// 夜间模式
    public final static NightMode NIGHT_MODE = new NightMode(SettingKeys.NIGHT_MODE);
    /// 动态颜色
    public final static DynamicColor DYNAMIC_COLOR = new DynamicColor(SettingKeys.DYNAMIC_COLOR);
    public final static DynamicColorOption DYNAMIC_COLOR_OPTIONS = new DynamicColorOption(SettingKeys.DYNAMIC_COLOR_OPTIONS);

    /// 智能主题（C11）：策略位与时段
    public final static SettingSave<Integer> THEME_SCHEDULER_STRATEGY = new SettingSave<>(SettingKeys.THEME_SCHEDULER_STRATEGY);
    public final static SettingSave<String> THEME_PERIOD_DAY_START = new SettingSave<>(SettingKeys.THEME_PERIOD_DAY_START);
    public final static SettingSave<String> THEME_PERIOD_NIGHT_START = new SettingSave<>(SettingKeys.THEME_PERIOD_NIGHT_START);

    /// 手动执行悬浮窗
    /// 手动执行悬浮窗展开状态
    public final static SettingSave<Boolean> MANUAL_PLAY_VIEW_EXPAND_STATE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_EXPAND_STATE);
    /// 手动执行悬浮窗位置
    public final static SettingSave<Point> MANUAL_PLAY_VIEW_POS = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_POS);
    /// 手动执行悬浮窗显示时机
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_SHOW_TYPE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_SHOW_TYPE);
    /// 手动执行悬浮窗按钮暂停/停止
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_BUTTON_PAUSE_TYPE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_BUTTON_PAUSE_TYPE);
    /// 手动执行悬浮窗按钮长按跳转
    public final static SettingSave<Boolean> MANUAL_PLAY_VIEW_BUTTON_LONG_PRESS_JUMP = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_BUTTON_LONG_PRESS_JUMP);
    /// 手动执行悬浮窗隐藏策略
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_HIDE_TYPE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_HIDE_TYPE);
    /// 手动执行悬浮窗是否截屏时隐藏
    public final static SettingSave<Boolean> MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT);
    /// 手动执行悬浮窗按钮是否执行时隐藏
    public final static SettingSave<Boolean> MANUAL_PLAY_VIEW_BUTTON_HIDE_WHEN_EXECUTE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_BUTTON_HIDE_WHEN_EXECUTE);
    /// 手动执行悬浮窗是否未使用时淡化
    public final static SettingSave<Boolean> MANUAL_PLAY_VIEW_NOT_USED_FADE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_NOT_USED_FADE);
    /// 手动执行悬浮窗淡化程度
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_NOT_USED_FADE_LEVEL = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_NOT_USED_FADE_LEVEL);
    /// 手动执行悬浮窗贴边距离
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_PADDING = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_PADDING);
    /// 手动执行悬浮窗按钮宽度
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_BUTTON_WIDTH = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_BUTTON_WIDTH);
    /// 手动执行悬浮窗按钮高度
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_BUTTON_HEIGHT = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_BUTTON_HEIGHT);
    /// 手动执行悬浮窗独立按钮大小
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_SINGLE_BUTTON_SIZE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_SINGLE_BUTTON_SIZE);
    /// 手动执行悬浮窗收起时宽度
    public final static SettingSave<Integer> MANUAL_PLAY_VIEW_ZOOM_SIZE = new SettingSave<>(SettingKeys.MANUAL_PLAY_VIEW_ZOOM_SIZE);

    /// 倒立息屏
    public final static SettingSave<Boolean> INVERT_SLEEP_ENABLED = new SettingSave<>(SettingKeys.INVERT_SLEEP_ENABLED);
    public final static SettingSave<Integer> INVERT_SLEEP_ANGLE = new SettingSave<>(SettingKeys.INVERT_SLEEP_ANGLE);
    public final static SettingSave<Integer> INVERT_SLEEP_DWELL = new SettingSave<>(SettingKeys.INVERT_SLEEP_DWELL);
    public final static SettingSave<Boolean> INVERT_SLEEP_SCOPE = new SettingSave<>(SettingKeys.INVERT_SLEEP_SCOPE);
    public final static SettingSave<String> INVERT_SLEEP_OWNER = new SettingSave<>(SettingKeys.INVERT_SLEEP_OWNER);

    public void init(Activity activity) {
        APP_HIDE_ACTIVITY_BACKGROUND.handle(activity);
        NIGHT_MODE.handle();
        APP_KEEP_ALIVE_SERVICE.handle(activity);
    }

    public void init(Application application) {
        DYNAMIC_COLOR.handle(application);
    }
}
