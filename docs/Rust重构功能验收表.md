# Rust 重构功能验收表

[实施方案](Rust重构实施方案.md) · [242 项动作](重写动作验收表.md) · [固定源码](https://github.com/moyuzaime/TouchTool/tree/916b6566d6b96f29a72424024302eabd56261853/app/src/main)

本表冻结 `test@916b6566` 的非动作范围。**全表待实现、待验证**。标识只用于核对功能，禁止拿旧键查用户数据。每行按实施方案第 1 节登记证据。合并实现时每个原始标识仍需能查到独立的操作结果。功能清单是最低范围，未列出的现有交互也须保留。

## 一、产品操作场景

每个场景都需在无旧数据条件下由新版自行创建样本。涉及交互的场景对照[组件说明](UI组件说明.md)与基线截图，横竖屏、明暗主题各跑一轮。系统服务另测拒权、撤权、重连和退出清理。

| 编号 | 阶段 | 操作和预期 |
|---|---|---|
| U01 | P0、P6 | 首次启动显示空任务库，服务状态与系统一致。权限自检、跳转、返回、保活、错误报告和诊断分享可用 |
| U02 | P3、P6 | 新建目录、标签和任务，筛选、搜索、排序、切换标签、批量选择、启停、移动、复制和删除后重开核对 |
| U03 | P3、P6 | 导入新版文件，分别按 ID 覆盖和创建副本。验证嵌套引用、全局变量、同名编号、取消和无效文件回滚 |
| U04 | P3、P5 | 按分组、名称和针脚类型加卡，拖线与改线、展开三态、备注、动态针脚增删和长按排序，检查存档与执行顺序 |
| U05 | P3 | 画布平移、双指和单手缩放、适应整图、搜索定位、跳回、跨屏连线、贴边滚动、拖卡吸附、选择和对齐均无错位 |
| U06 | P3、P6 | 编辑锁定、框选、剪切复制粘贴、批量删卡、撤销重做、窄屏顶栏和整图导出可用，切任务不串历史 |
| U07 | P6 | 任务代码、卡片代码、局部子任务、变量、标签和卡片管理，搜索定位、格式化、复制粘贴、校验、应用和撤销完整可用 |
| U08 | P5、P6 | 自定义任务、输入输出、局部和全局变量、动态参数、嵌套调用与返回，重命名和删除后引用明确 |
| U09 | P4、P6 | 手动运行可选屏，任务并发、排队、暂停、恢复、停止、超时与子任务收尾，实时树形日志定位和清空不串运行实例 |
| U10 | P4、P6 | 集合与单按钮悬浮窗、贴边箭头、侧滑细条、收放、位置、透明度和运行时隐藏。关闭任务后不残留按钮 |
| U11 | P4、P6 | 节点快照、路径回绑、拾取模式、应用信息、手势录制回放、区域标记、贴图与可交互预览，窗口退出后清理 |
| U12 | P4、P5 | 截屏、裁剪、找图、颜色、多点、OCR、条码、目标识别及模型管理。预览与运行结果一致，插件缺失可定位 |
| U13 | P4、P6 | 按[虚拟屏说明](虚拟屏使用说明.md)逐档测试创建、自定义参数、应用选择、镜像、触摸、旋转、保活、截图、录制和销毁 |
| U14 | P4、P6 | 回桌面托管、智能接管、主副屏切换、应用恢复及手柄配置和输入。目标屏消失不能误操作主屏 |
| U15 | P4、P5 | 时间、日出日落、Cron、通知、分享、应用、按键、广播、传感器、网络、电量和日志事件。任务编辑和重启后无重复订阅 |
| U16 | P4、P5 | Root、Shizuku 与无障碍的能力选择、断连恢复、指令取消、输出上限、文件目录选择与压缩包往返 |
| U17 | P5 | HTTP 客户端和服务端、MCP、UDP、WebSocket 分别做回环，验证端口占用、超时、结果变量、停止和连接释放 |
| U18 | P5、P6 | 脚本编辑和运行、表达式、插件安装状态与空态、模型提供商和自定义地址、连接测试、切换配置及密钥脱敏 |
| U19 | P6 | 下拉单选和多选、条件组、数字和文本弹窗、应用选择、颜色和手势编辑、语言输入、取消恢复、横屏双栏及动态色 |
| U20 | P6、P7 | 应用日志、任务日志、详细日志与录制，开始停止、清空、筛选、导出、缓存分类清理、备份和恢复不误删任务 |

## 二、系统组件与外部入口

按主 Manifest 的声明逐行核对。P4 打通接口，P6 对外联调，P7 对比最终合并清单的 intent-filter、权限、导出状态、进程和前台服务类型。实现类可调整，系统约定需保留。以下为 8 个 Activity、13 个 Service、5 个 Receiver、2 个 Provider。

| 类型 | 基线组件 | 最小验收 |
|---|---|---|
| activity | `.ui.MainActivity` | 启动、分享和打开新版文件均路由到正确页面 |
| activity | `.ui.display.ScreenActivity` | 目标屏打开与销毁后资源释放 |
| activity | `.ui.setting.DisplaySettingActivity` | 显示配置修改后重开仍生效 |
| activity | `.ui.FloatViewActivity` | 浮层窗口退出后焦点归还 |
| activity | `.ui.shortcut.ShortcutRunActivity` | 绑定新版任务，删除后快捷入口失效 |
| activity | `.ui.shortcut.TaskerPluginEditActivity` | Tasker 编辑、取消、保存与回读配置 |
| activity | `.ui.PermissionActivity` | 授权、拒绝与返回后的状态一致 |
| activity | `.ui.InstantActivity` | 外部快速调用只派发一次 |
| service | `com.google.android.accessibility.selecttospeak.SelectToSpeakService` | 服务连接、事件、手势、断开与开关关闭后不再重试 |
| service | `.service.capture.CaptureService` | 录屏同意、拒绝、撤销及帧释放 |
| service | `.service.A11yRecoveryJob` | 服务重连作业去重和取消 |
| service | `.service.KeepAliveService` | 保活通知、用户停止和资源收尾 |
| service | `.service.UdpReceiverService` | 收发报文、端口冲突和退订 |
| service | `.service.HttpServerService` | HTTP 与 MCP 随对应任务启停 |
| service | `.service.MonitorService` | 监测条件切换后旧订阅失效 |
| service | `.service.LogcatService` | 日志增量、去重、停止与输出上限 |
| service | `.service.notification.NotificationService` | 通知按条件逐条传递，撤权后停收 |
| service | `.service.tile.AppInfoFloatViewTileService` | 磁贴打开应用信息浮窗 |
| service | `.service.tile.LogFloatViewTileService` | 磁贴打开日志浮窗 |
| service | `.service.tile.NodeInfoFloatViewTileService` | 磁贴打开节点拾取窗口 |
| service | `.service.tile.TaskTileService` | 磁贴执行绑定任务且状态可刷新 |
| receiver | `.service.receiver.BootCompletedReceiver` | 重启仅重建已开启的新版订阅 |
| receiver | `.service.widget.TaskWidgetReceiver` | 组件点击传达对应任务 ID |
| receiver | `.service.widget.TaskWidgetProvider` | 多实例组件刷新与删除互不影响 |
| receiver | `.service.TaskerPluginReceiver` | Tasker 外部执行与结果核对 |
| provider | `androidx.core.content.FileProvider` | 分享授权文件，撤权后不可继续使用 |
| provider | `rikka.shizuku.ShizukuProvider` | Shizuku 服务可用、未授权与断连恢复 |
| receiver | `.service.BootReceiver` | 开机自启按开关打开界面并请求重连，避免和其他开机入口重复派发 |

## 三、针脚与编辑器

以 `PinInfo` 的 Type 和 SubType 为复核键。每项验证默认值、设值、清空、隐藏再展开、连线约束、复制、撤销和保存重开。临时对象只保存定义，重新运行取得新句柄。允许自定义的组合另测自定义任务传入和返回。执行、添加等特殊项按对应操作验收。控件名仅供查找[基线示例](针脚类型说明.md)。

| 组合 | 原控件或槽位 | 支持自定义 | 支持分支匹配标志 caseAble |
|---|---|---|---|
| `EXECUTE.NORMAL` | `ExecutePinSlotView` | 否 | 否 |
| `EXECUTE.WITH_ICON` | `PinWidgetExecute` | 否 | 否 |
| `EXECUTE.WITH_STRING` | `PinWidgetExecute` | 否 | 否 |
| `ADD.NORMAL` | `PinWidgetAdd` | 否 | 否 |
| `OBJECT.NORMAL` | `NormalPinSlotView` | 否 | 否 |
| `OBJECT.DYNAMIC` | `NormalPinSlotView` | 否 | 否 |
| `LIST.NORMAL` | `ListPinSlotView` | 否 | 否 |
| `LIST.MULTI_SELECT` | `PinWidgetList` | 否 | 否 |
| `LIST.MULTI_SELECT_DROPDOWN` | `PinWidgetMultiSelectDropdown` | 否 | 否 |
| `LIST.NODE_FILTER` | `PinWidgetNodeFilterList` | 否 | 否 |
| `MAP.NORMAL` | `MapPinSlotView` | 否 | 否 |
| `STRING.NORMAL` | `PinWidgetString` | 是 | 是 |
| `STRING.URL` | `PinWidgetString` | 否 | 否 |
| `STRING.SHORTCUT` | `PinWidgetString` | 否 | 否 |
| `STRING.RINGTONE` | `PinWidgetString` | 是 | 否 |
| `STRING.AUTO_PIN` | `PinWidgetString` | 否 | 否 |
| `STRING.FILE_CONTENT` | `PinWidgetString` | 是 | 是 |
| `STRING.SINGLE_LINE` | `PinWidgetString` | 是 | 是 |
| `STRING.NODE_PATH` | `PinWidgetString` | 是 | 是 |
| `STRING.NODE_PATH_TEXT` | `PinWidgetString` | 是 | 是 |
| `STRING.TASK_ID` | `PinWidgetString` | 否 | 否 |
| `STRING.ALL_TASK_ID` | `PinWidgetString` | 否 | 否 |
| `STRING.VARIABLE_ID` | `PinWidgetString` | 否 | 否 |
| `STRING.ALL_VARIABLE_ID` | `PinWidgetString` | 否 | 否 |
| `STRING.SINGLE_SELECT` | `PinWidgetSelect` | 是 | 是 |
| `NUMBER.INTEGER` | `PinWidgetNumber` | 否 | 是 |
| `NUMBER.FLOAT` | `PinWidgetNumber` | 否 | 是 |
| `NUMBER.LONG` | `PinWidgetNumber` | 否 | 是 |
| `NUMBER.DOUBLE` | `PinWidgetNumber` | 是 | 是 |
| `NUMBER.DATE` | `PinWidgetNumber` | 是 | 否 |
| `NUMBER.TIME` | `PinWidgetNumber` | 是 | 否 |
| `NUMBER.PERIODIC` | `PinWidgetNumber` | 否 | 否 |
| `BOOLEAN.NORMAL` | `PinWidgetBoolean` | 是 | 是 |
| `VALUE_AREA.NORMAL` | `PinWidgetValueArea` | 是 | 是 |
| `POINT.NORMAL` | `PinWidgetPoint` | 是 | 是 |
| `AREA.NORMAL` | `PinWidgetArea` | 是 | 是 |
| `TOUCH.NORMAL` | `PinWidgetTouch` | 是 | 是 |
| `NODE.NORMAL` | `NormalPinSlotView` | 是 | 否 |
| `IMAGE.NORMAL` | `PinWidgetImage` | 是 | 是 |
| `COLOR.NORMAL` | `PinWidgetColor` | 是 | 是 |
| `APP.NORMAL` | `PinWidgetApp` | 是 | 否 |
| `APPS.MULTI_APP_WITH_ACTIVITY` | `PinWidgetApps` | 是 | 否 |

## 四、设置与内部状态

基线来自 `SettingKeys`，下列默认值为源码参考，不能读取旧配置。P1 定义新版类型，P6 逐项验证。应用、任务、蓝图和悬浮窗设置要检查默认行为、修改生效点、重启及重置。权限按系统实际状态显示。自动记录用真实事件触发并检查清理。云端配置字段允许收归档案，密钥检查存储与导出脱敏。内部字段无需增设用户开关。

| 分类 | 基线键 | 用途 | 类型 | 基线默认值 |
|---|---|---|---|---|
| 自动记录 | `APP_RUN_TIMES` | 运行次数 | Integer | `0` |
| 自动记录 | `APP_RUNNING_ERROR` | 运行错误 | String | `""` |
| 自动记录 | `FLOAT_VIEW_POS` | 悬浮窗位置 | Point | `new Point(0, 0)` |
| 自动记录 | `NODE_PICKER_PICK_TYPE` | 控件选择器选择方式 | Integer | `0` |
| 应用 | `APP_SERVICE` | 服务是否已启用 | Boolean | `false` |
| 应用 | `APP_SERVICE_MANUAL_OFF` | 用户是否主动关闭过服务总开关：主动关过后系统无障碍重连也不自动开启 | Boolean | `false` |
| 自动记录 | `APP_SERVICE_LAST_CONNECTED` | 上次无障碍连接是否未收到正常的解绑回调 | Boolean | `false` |
| 应用 | `SHOW_APP_SERVICE_ENABLE_TIPS` | 是否已显示服务开启提示 | Boolean | `false` |
| 应用 | `APP_HIDE_ACTIVITY_BACKGROUND` | 隐藏应用后台 | Boolean | `false` |
| 应用 | `APP_KEEP_ALIVE_SERVICE` | 前台保活服务 | Boolean | `false` |
| 权限 | `PERMISSION_SUPER_USER` | 超级用户权限 | Integer | `0` |
| 权限 | `PERMISSION_NOTIFICATION` | 通知权限 | Integer | `0` |
| 权限 | `PERMISSION_EXACT_ALARM` | 精确时间权限 | Boolean | `false` |
| 权限 | `PERMISSION_BLUETOOTH` | 蓝牙权限 | Boolean | `false` |
| 权限 | `PERMISSION_LOCATION` | 定位权限 | Boolean | `false` |
| 任务 | `TASK_AUTO_BACKUP` | 自动备份 | Integer | `0` |
| 任务 | `TASK_AUTO_BACKUP_TIMES` | 自动备份次数 | Integer | `0` |
| 任务 | `TASK_GESTURE_TRACE` | 是否手势轨迹 | Boolean | `false` |
| 任务 | `TASK_TARGET_MARK` | 是否显示目标标记 | Boolean | `false` |
| 任务 | `TASK_RUNNING_TIPS` | 是否显示任务运行提示 | Boolean | `true` |
| 任务 | `TASK_DETAIL_LOG` | 是否记录任务详细日志 | Boolean | `true` |
| 任务 | `TASK_RESET_DETAIL_LOG` | 是否每次重置任务运行日志 | Boolean | `false` |
| 任务 | `TASK_VOLUME_KEY_STOP` | 是否启用音量键关闭任务 | Boolean | `false` |
| 任务 | `DISPLAY_SCREENS` | 虚拟屏配置列表 | String | `"[]"` |
| 任务 | `DISPLAY_DEFAULT_ID` | 默认屏幕标识 | String | `""` |
| 任务 | `DISPLAY_SHOW_TEMP` | 临时屏显示开关 | Boolean | `true` |
| 任务 | `DISPLAY_SHOW_THUMB` | 屏幕缩略图显示 | Boolean | `true` |
| 任务 | `DISPLAY_PARK_MAIN` | 主屏应用托管 | Boolean | `false` |
| 任务 | `TASK_DISPLAY_MODE` | 任务默认运行屏幕 | Integer | `0` |
| 任务 | `TASK_GESTURE_PACING` | 手势节奏（0 = 自然，1 = 瞬时；瞬时供回放/测试使用） | Integer | `0` |
| 任务 | `TASK_DISPLAY_PREVIEW` | 虚拟屏实时预览悬浮窗 | Boolean | `false` |
| 任务 | `TASK_DISPLAY_PREVIEW_CLICK_THROUGH` | 预览窗口点击穿透（F3，可选）：开启后预览只显示画面，触摸落到下面的应用 | Boolean | `false` |
| 任务 | `TASK_DISPLAY_RECORD` | 任务录制（C4，调试用）：把虚拟屏画面按 JPEG 序列 + 时间戳清单录到缓存目录；默认关闭 | Boolean | `false` |
| 任务 | `TASK_DISPLAY_PROFILE` | 建屏参数（A1）：JSON 字符串，空串表示跟随主屏 | String | `""` |
| 任务 | `TASK_DISPLAY_FLAGS_PRESET` | flags 预设（A4）：0 兼容 / 1 默认 / 2 独占 | Integer | `1` |
| 任务 | `TASK_DISPLAY_KEEP_ALIVE_MODE` | 屏生命周期默认策略（A3）：0 销毁 / 1 保留到空闲 / 2 保留指定分钟 | Integer | `0` |
| 任务 | `TASK_DISPLAY_KEEP_ALIVE_MINUTES` | 保留指定分钟策略的默认分钟数 | Integer | `5` |
| 任务 | `TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT` | 主屏接管超时（分钟，0 = 不超时） | Integer | `10` |
| 任务 | `TASK_DISPLAY_AUTO_MOVE_BACK` | 切走后自动把应用挪回虚拟屏（默认关闭，避免抢用户界面） | Boolean | `false` |
| 任务 | `TASK_DISPLAY_AUTO_MOVE_DELAY` | 自动移入屏幕的延迟 | Integer | `1` |
| 任务 | `TASK_DISPLAY_SMALL_WINDOW_TAKEOVER` | 小窗出现时自动收进虚拟屏（默认关闭，避免抢用户界面） | Boolean | `false` |
| 任务 | `TASK_DISPLAY_SMALL_WINDOW_DELAY` | 小窗收进前等待秒数（0 表示立即） | Integer | `2` |
| 任务 | `TASK_DISPLAY_ACTIVITY_KEEP` | 挂机保活方式（E1）：0 关闭 / 1 前台服务+白名单 / 2 定期活性触摸 / 3 PARTIAL_WAKE_LOCK | Integer | `0` |
| 任务 | `TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL` | 保活活性触摸间隔（分钟） | Integer | `5` |
| LLM | `LLM_BASE_URL` | 云端服务地址 | String | `"https://api.openai.com/v1"` |
| LLM | `LLM_MODEL` | 模型名称 | String | `"gpt-4o-mini"` |
| LLM | `LLM_API_KEY` | 访问密钥（新库仅持有凭据引用） | String | `""` |
| LLM | `LLM_PROFILES_JSON` | 多配置档案管理 | String | `""` |
| LLM | `LLM_ACTIVE_PROFILE_ID` | 当前启用的档案 | String | `""` |
| LLM | `LLM_PROFILES_MIGRATED` | 档案初始化状态（仅核对新库初始化，不迁移旧字段） | Boolean | `false` |
| 快捷 | `TASK_QUICK_TASK_ID` | 快捷执行的任务绑定 | String | `""` |
| 任务 | `TASK_BRANCH_LIMIT` | 单次任务运行的并行分支上限（0 = 不限制） | Integer | `0` |
| 蓝图 | `BLUEPRINT_EDITABLE` | 蓝图是否可编辑 | Boolean | `true` |
| 蓝图 | `BLUEPRINT_LAST_GROUP` | 蓝图最后打开的分组 | String | `""` |
| 应用 | `APP_AUTO_RESTART_SERVICE` | 无障碍服务自动重启 | Boolean | `false` |
| 应用 | `APP_AUTO_START` | 开机启动 | Boolean | `false` |
| 应用 | `APP_LOG_ENABLED` | 应用日志开关 | Boolean | `true` |
| 应用 | `APP_LOG_EVENT` | 事件日志 | Boolean | `false` |
| 蓝图 | `BLUEPRINT_LAST_SUB_GROUP` | 蓝图最后打开的子分组 | String | `""` |
| 任务 | `TASK_LAST_GROUP` | 任务页最后停留的分组 | String | `""` |
| 蓝图 | `BLUEPRINT_CARD_SEARCH_EXPAND` | 蓝图卡片搜索展开状态 | Boolean | `false` |
| 蓝图 | `BLUEPRINT_CARD_EXPAND_STATE` | 蓝图卡片默认展开状态 | Integer | `2` |
| 蓝图 | `BLUEPRINT_CARD_ARRANGE_PADDING` | 蓝图卡片整理时默认间距 | Integer | `2` |
| 蓝图 | `BLUEPRINT_SEARCH_WITH_PINYIN` | 蓝图搜索带拼音 | Boolean | `false` |
| 蓝图 | `BLUEPRINT_SEARCH_WITH_POSITION` | 蓝图搜索带位置 | Boolean | `false` |
| 蓝图 | `BLUEPRINT_SEARCH_WITH_CASE` | 蓝图搜索带大小写 | Boolean | `false` |
| 蓝图 | `BLUEPRINT_SEARCH_WITH_REGEX` | 蓝图搜索带正则 | Boolean | `false` |
| 偏好 | `FREE_FORM_OPTIMIZE` | 小窗优化 | Boolean | `false` |
| 偏好 | `NIGHT_MODE` | 夜间模式 | Integer | `0` |
| 偏好 | `DYNAMIC_COLOR` | 动态颜色 | Boolean | `true` |
| 偏好 | `DYNAMIC_COLOR_OPTIONS` | 动态配色选项 | Integer | `Color.BLACK` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_EXPAND_STATE` | 手动执行悬浮窗展开状态 | Boolean | `false` |
| 悬浮窗 | `MANUAL_PANEL_IDLE` | 手动执行悬浮窗位置 | Boolean | `false` |
| 悬浮窗 | `MANUAL_PANEL_SECONDS` | 空闲等待时长 | Integer | `5` |
| 悬浮窗 | `MANUAL_PANEL_RUN` | 运行时面板行为 | Boolean | `false` |
| 悬浮窗 | `MANUAL_PANEL_RESUME` | 恢复时面板行为 | Boolean | `true` |
| 悬浮窗 | `MANUAL_PANEL_SWIPE` | 侧滑呼出 | Integer | `0` |
| 悬浮窗 | `MANUAL_PANEL_DISTANCE` | 侧滑距离 | Integer | `24` |
| 悬浮窗 | `MANUAL_PANEL_LENGTH` | 侧边细条长度 | Integer | `40` |
| 悬浮窗 | `MANUAL_PANEL_THICKNESS` | 侧边细条厚度 | Integer | `4` |
| 悬浮窗 | `MANUAL_PANEL_SIDE` | 贴边方向 | Integer | `0` |
| 悬浮窗 | `MANUAL_PANEL_LOCK` | 面板位置锁定 | Boolean | `false` |
| 悬浮窗 | `MANUAL_PANEL_CUSTOM` | 自定义面板布局 | Boolean | `false` |
| 悬浮窗 | `MANUAL_PANEL_PORTRAIT` | 竖屏面板配置 | Integer | `50` |
| 悬浮窗 | `MANUAL_PANEL_LANDSCAPE` | 横屏面板配置 | Integer | `50` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_POS` | 手动执行浮窗坐标 | Point | `new Point(0, 0)` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_SHOW_TYPE` | 手动执行悬浮窗显示时机 | Integer | `2` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_BUTTON_PAUSE_TYPE` | 手动执行悬浮窗按钮暂停/停止 | Integer | `0` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_BUTTON_LONG_PRESS_JUMP` | 手动执行悬浮窗按钮长按跳转 | Boolean | `false` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_HIDE_TYPE` | 手动执行悬浮窗隐藏策略 | Integer | `0` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT` | 手动执行悬浮窗是否截屏时隐藏 | Boolean | `false` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_BUTTON_HIDE_WHEN_EXECUTE` | 手动执行悬浮窗按钮是否执行时隐藏 | Boolean | `false` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_NOT_USED_FADE` | 手动执行悬浮窗是否未使用时淡化 | Boolean | `true` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_NOT_USED_FADE_LEVEL` | 手动执行悬浮窗淡化程度 | Integer | `50` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_PADDING` | 手动执行悬浮窗贴边距离 | Integer | `0` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_BUTTON_WIDTH` | 手动执行悬浮窗按钮宽度 | Integer | `1` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_BUTTON_HEIGHT` | 手动执行悬浮窗按钮高度 | Integer | `1` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_SINGLE_BUTTON_SIZE` | 手动执行悬浮窗独立按钮大小 | Integer | `1` |
| 悬浮窗 | `MANUAL_PLAY_VIEW_ZOOM_SIZE` | 手动执行悬浮窗收起时宽度 | Integer | `1` |
