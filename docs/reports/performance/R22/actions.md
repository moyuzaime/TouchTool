# R22 动作执行路径

注册表共 242 项，A/B 10 张、B 73 张、C 2 张、D 157 张。内部起点 INNER_START 不在卡片注册表中，只跟随父任务已经确定的路径。任意一项不满足预检，整任务在启动前选择 Java。默认仍关闭 Rust 任务引擎。

A 由 Rust 执行数值或控制指令。B 由 Rust 控制流程并调用 Java 业务。C 沿用 Java 或已有图像能力。D 保持 Java 调度。A/B 表示支持范围随任务形态变化。

表中列出适用范围和用例意图。请求与出口协议只覆盖编译、动作下标、入口针脚、步数、恢复和释放，不执行真实外部操作。测试结果、未覆盖项和真机证据在对应阶段报告中另列。不能据此推断某张卡片在全部设备、针脚配置或异常路径上通过。

| 卡片 | 动作标识 | 业务类 | 路径 | 条件 | 夹具 | 断言或限制 |
|---|---|---|---|---|---|---|
| 手动执行 | `MANUAL_START` | `ManualStartAction` | B | 单入口，无数据连线 | Sequence | 启动、停止、记录定位 |
| 进应用或界面时执行 | `APPLICATION_START` | `ApplicationStartAction` | D | 依据窗口、包名或小窗事件触发任务 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 退出应用时执行 | `APPLICATION_QUIT_START` | `ApplicationQuitStartAction` | D | 依据窗口、包名或小窗事件触发任务 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 应用进入小窗时执行 | `APPLICATION_FREEFORM_START` | `ApplicationFreeformStartAction` | D | 依据窗口、包名或小窗事件触发任务 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 定时执行 | `TIME_START` | `TimeStartAction` | D | 定时入口，检查注册和后续调度 | Trigger | 事件入口由 Java 筛选并捕获输入，不转移外部事件所有权 |
| 收到新通知时执行 | `NOTIFICATION_START` | `NotificationStartAction` | D | 通知事件按通知内容过滤并触发 | Trigger | 事件入口由 Java 筛选并捕获输入，不转移外部事件所有权 |
| 网络状态变更时执行 | `NETWORK_START` | `NetworkStartAction` | D | 系统状态或应用安装事件触发 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 电池状态变更时执行 | `BATTERY_START` | `BatteryStartAction` | D | 系统状态或应用安装事件触发 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 屏幕状态变更时执行 | `SCREEN_START` | `ScreenStartAction` | D | 系统状态或应用安装事件触发 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 蓝牙连接变更时执行 | `BLUETOOTH_START` | `BluetoothStartAction` | D | 系统状态或应用安装事件触发 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 收到分享时执行 | `RECEIVED_SHARE_START` | `ReceivedShareStartAction` | D | 接收分享、外部启动参数或注册广播 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 收到广播时执行 | `BROADCAST_START` | `BroadcastStartAction` | D | 接收分享、外部启动参数或注册广播 | Trigger | 事件入口由 Java 筛选并捕获输入，不转移外部事件所有权 |
| 外部调用 | `OUT_CALL_START` | `OutCallStartAction` | D | 接收分享、外部启动参数或注册广播 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| UDP 接收 | `UDP_RECEIVE_START` | `UdpReceiveStartAction` | D | 端口监听和收包触发 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 变量变化 | `VARIABLE_CHANGE_START` | `VariableChangeStartAction` | D | 变量变更投递触发 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 本地 HTTP 服务器 | `HTTP_SERVER_START` | `HttpServerStartAction` | D | 端口监听和收包触发 | Trigger | 事件入口由 Java 筛选并捕获输入，不转移外部事件所有权 |
| 倒计时 | `COUNTDOWN_START` | `CountdownStartAction` | D | 定时入口，检查注册和后续调度 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 日出日落 | `SUNRISE_SUNSET_START` | `SunriseSunsetStartAction` | D | 定时入口，检查注册和后续调度 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 传感器 | `SENSOR_START` | `SensorStartAction` | D | 传感器、翻转或输入事件触发 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 倒立开始 | `INVERT_START` | `InvertStartAction` | D | 传感器、翻转或输入事件触发 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 音量键 | `VOLUME_KEY_START` | `VolumeKeyStartAction` | D | 传感器、翻转或输入事件触发 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 媒体键 | `MEDIA_BUTTON_START` | `MediaButtonStartAction` | D | 传感器、翻转或输入事件触发 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 手柄输入 | `GAMEPAD_START` | `GamepadStartAction` | D | 传感器、翻转或输入事件触发 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 应用安装卸载 | `APPLICATION_INSTALLED_START` | `ApplicationInstalledStartAction` | D | 系统状态或应用安装事件触发 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| Logcat 日志 | `LOGCAT_START` | `LogcatStartAction` | D | 轮询系统日志并按内容触发 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| cron 定时 | `CRON_TRIGGER` | `CronTriggerAction` | D | 定时入口，检查注册和后续调度 | 注册表 | 依赖入口事件、重入策略和任务生命周期 |
| 自定义开始 | `CUSTOM_START` | `CustomStartAction` | B | 子任务或分支帧通过预检 | Frames | 嵌套、传参、返回出口和作用域 |
| 自定义结束 | `CUSTOM_END` | `CustomEndAction` | B | 子任务或分支帧通过预检 | Frames | 嵌套、传参、返回出口和作用域 |
| 执行任务 | `EXECUTE_TASK` | `ExecuteTaskAction` | B | 子任务或分支帧通过预检 | Frames | 嵌套、传参、返回出口和作用域 |
| 停止任务 | `STOP_TASK` | `StopTaskAction` | D | 停止本任务、指定任务或全部任务 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 开关任务 | `SWITCH_TASK` | `SwitchTaskAction` | B | 仅执行连线，固定针脚 | Adapter / Business | 目标任务不存在，无存档改动 |
| 任务是否运行中 | `IS_TASK_RUNNING` | `IsTaskRunningAction` | D | 读取运行任务状态 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 获取所有运行中的任务 | `GET_ALL_RUNNING_TASK` | `GetAllRunningTaskAction` | D | 读取运行任务状态 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 获取%s | `GET_VARIABLE` | `GetVariableAction` | A/B | 局部数值闭环或帧内 Java 变量 | Compute / Scope / LocalVariable | 局部同型读写、作用域、通知顺序与持久化回退 |
| 设置%s | `SET_VARIABLE` | `SetVariableAction` | A/B | 局部数值闭环或帧内 Java 变量 | Compute / Scope / LocalVariable | 局部同型读写、作用域、通知顺序与持久化回退 |
| %s变量-%s | `GET_OR_SET_VARIABLE` | `GetOrSetVariableAction` | D | 写入运行值和发送通知，可选保存变量 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 如果…就… | `IF_LOGIC` | `IfConditionAction` | B | 控制帧，Java 按需取值 | Frames | 顺序与分支、嵌套与短路 |
| 等待条件成立 | `WAIT_IF_LOGIC` | `WaitConditionAction` | B | 混合帧中沿用 Java 轮询 | WaitCondition | 成功、超时、停止和间隔 |
| 等待控件 | `WAIT_NODE` | `WaitNodeAction` | D | 注册事件并等待无障碍树匹配 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 脚本 | `SCRIPT` | `ScriptAction` | D | 运行脚本，按内容调用宿主 API | ScriptAction | 保留 Rhino 上下文、宿主接口与停止检查 |
| 选择执行 | `SWITCH_LOGIC` | `SwitchAction` | D | 条件或循环选择执行出口 | 注册表 | 控制出口或循环语义未编码到帧表 |
| 手动选择执行 | `CHOICE_LOGIC` | `ChoiceExecuteAction` | D | 显示选择或输入窗口，等待交互结果 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 手动选择元素 | `LIST_CHOICE` | `ListChoiceAction` | D | 显示选择或输入窗口，等待交互结果 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 循环执行…次 | `FOR_LOGIC` | `ForLoopAction` | A/B | 闭合数值循环或帧内 Java 求值 | Compute / Frames | 正倒序、零步长、算术结果 |
| 条件循环执行 | `WHILE_LOGIC` | `WhileLoopAction` | D | 条件或循环选择执行出口 | 注册表 | 控制出口或循环语义未编码到帧表 |
| 顺序执行 | `SEQUENCE_LOGIC` | `SequenceExecuteAction` | B | 控制帧，Java 按需取值 | Frames | 顺序与分支、嵌套与短路 |
| 随机执行 | `RANDOM_LOGIC` | `RandomExecuteAction` | D | 抽取出口，允许按配置重复 | 注册表 | 控制出口或循环语义未编码到帧表 |
| 并行执行 | `PARALLEL_LOGIC` | `ParallelExecuteAction` | B | 子任务或分支帧通过预检 | Frames | 完成数、超时、拒绝、早停、父级停止、异常收尾 |
| 延时 | `DELAY` | `DelayAction` | B | 固定范围或帧内 Java 延时 | Sequence | 等待、暂停、超限、错误 |
| 等待屏幕变化 | `WAIT_SCREEN_CHANGE` | `WaitScreenChangeAction` | D | 采样和比较连续帧并释放订阅 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 输出日志 | `LOG` | `LoggerAction` | B | 仅执行连线，固定针脚 | Adapter / Business | 关闭悬浮提示，逐次核对记录 |
| 贴图到屏幕上 | `STICK` | `StickScreenAction` | D | 显示、标记或关闭悬浮内容 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 关闭贴图 | `CLOSE_STICK` | `StickCloseAction` | D | 显示、标记或关闭悬浮内容 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 阻塞式选择 | `SELECTION_DIALOG` | `SelectionDialogAction` | D | 显示选择或输入窗口，等待交互结果 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 加锁 | `MUTEX_LOCK` | `MutexLockAction` | D | 操作进程内命名互斥锁 | 注册表 | 等待、取消或跨线程交接未由单请求覆盖 |
| 解锁 | `MUTEX_UNLOCK` | `MutexUnlockAction` | D | 操作进程内命名互斥锁 | 注册表 | 等待、取消或跨线程交接未由单请求覆盖 |
| 原子累加 | `ATOMIC_ADD` | `AtomicAddAction` | D | 更新进程内命名原子计数器 | 注册表 | 等待、取消或跨线程交接未由单请求覆盖 |
| 异步执行 | `ASYNC` | `AsyncAction` | D | 执行分支或操作并发句柄 | 注册表 | 等待、取消或跨线程交接未由单请求覆盖 |
| 等待完成 | `AWAIT_ASYNC` | `AwaitAsyncAction` | D | 执行分支或操作并发句柄 | 注册表 | 等待、取消或跨线程交接未由单请求覆盖 |
| 取消子任务 | `CANCEL_ASYNC` | `CancelAsyncAction` | D | 执行分支或操作并发句柄 | 注册表 | 等待、取消或跨线程交接未由单请求覆盖 |
| 配置面板 | `INPUT_CONFIG` | `InputConfigAction` | D | 等待输入结果，可选回写任务配置 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 区域备注 | `SHOW_TEXT` | `ShowTextAction` | D | 仅画布备注，无业务入口 | 注册表 | 仅用于展示，没有业务执行入口 |
| 打开应用 | `OPEN_APP` | `OpenAppAction` | D | 启动应用或跳转到目标页面 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 打开链接 | `OPEN_URI_SCHEME` | `OpenUriSchemeAction` | D | 启动应用或跳转到目标页面 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 打开快捷方式 | `OPEN_SHORTCUT` | `OpenShortcutAction` | D | 启动应用或跳转到目标页面 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 获取当前应用 | `GET_CURRENT_APPLICATION` | `GetCurrentAppAction` | D | 读取当前应用或等待窗口匹配 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 是否在应用内 | `CHECK_IN_APPLICATION` | `CheckInAppAction` | D | 应用对象转换或匹配 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 文本转应用或界面 | `STRING_TO_APP` | `StringToAppAction` | D | 应用对象转换或匹配 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 等待在应用内 | `WAIT_IN_APPLICATION` | `WaitInAppAction` | D | 读取当前应用或等待窗口匹配 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 等待应用进入小窗 | `WAIT_FREEFORM` | `WaitFreeformAction` | D | 读取当前应用或等待窗口匹配 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 移动应用到屏幕 | `MOVE_APP_DISPLAY` | `MoveAppDisplayAction` | B | 仅执行连线，固定针脚 | Adapter | 主出口、失败出口、异常替身 |
| 回桌面时托管应用 | `HOME_TAKEOVER` | `HomeTakeoverAction` | D | 移动、启动或接管屏幕任务 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 应用流转（投到虚拟屏并保持） | `CAST_APP` | `CastAppAction` | D | 移动、启动或接管屏幕任务 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 执行Shell命令 | `SHELL` | `ExecuteShellAction` | D | 执行命令，流式分支可发事件 | 注册表 | 等待、取消或跨线程交接未由单请求覆盖 |
| 分享到 | `SHARE_TO` | `ShareToAction` | D | 构造分享意图，可写缓存文件 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 模拟按键 | `SYSTEM_KEY` | `SystemKeyAction` | D | 全局按键或指定屏幕按键注入 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 发送手柄输入 | `SEND_GAMEPAD_INPUT` | `SendGamepadAction` | D | 向指定目标提交手柄输入 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 播放铃声 | `PLAY_RINGTONE` | `PlayRingtoneAction` | D | 播放、停止声音或请求朗读 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 停止铃声 | `STOP_RINGTONE` | `StopRingtoneAction` | D | 播放、停止声音或请求朗读 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 文本转语音 | `TEXT_TO_SPEECH` | `TextToSpeechAction` | D | 播放、停止声音或请求朗读 | 注册表 | 等待、取消或跨线程交接未由单请求覆盖 |
| 震动 | `VIBRATE` | `VibrateAction` | D | 触发振动 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 发送通知 | `SEND_NOTIFICATION` | `SendNotificationAction` | D | 创建通知渠道和发送通知 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 发送广播 | `SEND_BROADCAST` | `SendBroadcastAction` | B | 仅执行连线，固定针脚 | Adapter / Business | 包内广播与停止，保留动态接收入口 |
| 弹出提示 | `SEND_TOAST` | `SendToastAction` | B | 仅执行连线，固定针脚 | Adapter | 请求与出口协议 |
| 复制到剪贴板 | `WRITE_TO_CLIPBOARD` | `WriteToClipboardAction` | D | 写剪贴板，图像路径可写本地文件 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 从剪贴板读取 | `READ_FROM_CLIPBOARD` | `ReadFromClipboardAction` | D | 创建焦点窗口并读取剪贴板 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 开关屏幕 | `SWITCH_SCREEN` | `SwitchScreenAction` | D | 唤醒或请求锁屏 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 熄屏 | `SCREEN_OFF` | `ScreenOffAction` | D | 命令或无障碍分支请求息屏 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 倒立状态 | `INVERT_STATE` | `InvertStateAction` | D | 读取系统状态、事件缓存或音量 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 获取屏幕状态 | `GET_SCREEN_STATUS` | `GetScreenStatusAction` | D | 读取系统状态、事件缓存或音量 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 屏幕录制开关 | `SWITCH_CAPTURE` | `SwitchCaptureAction` | D | 启动或停止录屏服务 | 注册表 | 等待、取消或跨线程交接未由单请求覆盖 |
| 屏幕录制状态 | `CHECK_CAPTURE_READY` | `CheckCaptureReadyAction` | D | 读取录屏服务状态 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 获取电池状态 | `GET_BATTERY_STATUS` | `GetBatteryStatusAction` | D | 读取系统状态、事件缓存或音量 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 获取网络状态 | `GET_NETWORK_STATUS` | `GetNetworkStatusAction` | D | 读取缓存的网络或蓝牙状态 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 获取WiFi信息 | `GET_WIFI_INFO` | `GetWifiInfoAction` | D | 读取缓存的网络或蓝牙状态 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 获取蓝牙设备 | `GET_BLUETOOTH_DEVICES` | `GetBluetoothDevicesAction` | D | 读取缓存的网络或蓝牙状态 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 连接 WiFi | `CONNECT_WIFI` | `ConnectWifiAction` | D | 请求特权服务切换连接 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 连接蓝牙设备 | `CONNECT_BLUETOOTH` | `ConnectBluetoothAction` | D | 请求特权服务切换连接 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 获取日期 | `GET_CURRENT_DATE` | `GetDateAction` | D | 按配置读取时钟或转换时间戳 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 获取时间 | `GET_CURRENT_TIME` | `GetTimeAction` | B | 控制帧内 Java 按需求值 | Leaves | 按需读取时间戳，短路时不读取 |
| 获取音量 | `GET_VOLUME` | `GetVolumeAction` | D | 读取系统状态、事件缓存或音量 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 设置音量 | `SET_VOLUME` | `SetVolumeAction` | D | 修改音量 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 等待传感器 | `SENSOR_WATCH` | `SensorWatchAction` | D | 注册传感器并等待采样，注销监听 | 注册表 | 等待、取消或跨线程交接未由单请求覆盖 |
| HTTP 请求 | `HTTP_REQUEST` | `HttpRequestAction` | B | 仅执行连线，固定针脚 | Adapter / Business | 本地请求、等待、停止与回执 |
| UDP 发送 | `UDP_SEND` | `UdpSendAction` | D | 发送 UDP 数据报 | 注册表 | 等待、取消或跨线程交接未由单请求覆盖 |
| 服务器响应 | `HTTP_SERVER_RESPONSE` | `HttpServerResponseAction` | B | 仅执行连线，固定针脚 | Adapter / Business | 单出口请求与响应，数据连线回退 |
| 系统设置 | `SYSTEM_SETTING` | `SystemSettingAction` | D | 系统 API 或命令写设置 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 通知回复 | `NOTIFICATION_REPLY` | `NotificationReplyAction` | D | 操作外部通知的回复、按钮或移除 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 通知按钮 | `NOTIFICATION_BUTTON` | `NotificationButtonAction` | D | 操作外部通知的回复、按钮或移除 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 清除通知 | `NOTIFICATION_CLEAR` | `NotificationClearAction` | D | 操作外部通知的回复、按钮或移除 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 云端 LLM | `LLM_QUERY` | `LlmQueryAction` | D | 读取选定配置并提交模型请求 | 注册表 | 等待、取消或跨线程交接未由单请求覆盖 |
| WebSocket 连接 | `WS_CONNECT` | `WebSocketConnectAction` | D | 建立、发送、接收或关闭 WebSocket | WebSocketAdapter | 连接状态与双出口由 Java 保持，整图回退 |
| WebSocket 发送 | `WS_SEND` | `WebSocketSendAction` | D | 建立、发送、接收或关闭 WebSocket | WebSocketAdapter | 连接状态与双出口由 Java 保持，整图回退 |
| WebSocket 接收 | `WS_RECEIVE` | `WebSocketReceiveAction` | D | 建立、发送、接收或关闭 WebSocket | WebSocketAdapter | 连接状态与双出口由 Java 保持，整图回退 |
| WebSocket 关闭 | `WS_CLOSE` | `WebSocketCloseAction` | B | 仅执行连线，固定针脚 | Adapter / Business | 关闭不存在的连接，无网络流量 |
| 数值相加 | `NUMBER_ADD` | `NumberAddAction` | A/B | 闭合数值循环或帧内 Java 求值 | Compute / Frames | 正倒序、零步长、算术结果 |
| 数值相减 | `NUMBER_SUB` | `NumberSubAction` | A/B | 闭合数值循环或帧内 Java 求值 | Compute / Frames | 正倒序、零步长、算术结果 |
| 数值相乘 | `NUMBER_MUL` | `NumberMulAction` | A/B | 闭合数值循环或帧内 Java 求值 | Compute / Frames | 正倒序、零步长、算术结果 |
| 数值相除 | `NUMBER_DIV` | `NumberDivAction` | A/B | 闭合数值循环或帧内 Java 求值 | Compute / Frames | 正倒序、零步长、算术结果 |
| 取余数 | `NUMBER_MOD` | `NumberModAction` | A/B | 闭合数值循环或帧内 Java 求值 | Compute / Frames | 正倒序、零步长、算术结果 |
| 取绝对值 | `NUMBER_ABS` | `NumberAbsAction` | A/B | 闭合数值循环或帧内 Java 求值 | Pilot | 一元绝对值及负零 |
| 数值比较 | `NUMBER_GREATER` | `NumberGreaterAction` | B | 控制帧内 Java 按需求值 | Leaves | 六种比较与双精度带符号零 |
| 随机数 | `NUMBER_RANDOM` | `NumberRandomAction` | B | 控制帧内 Java 按需求值 | Leaves | 按需求值次数、取值范围和顺序 |
| 取整 | `NUMBER_TO_INT` | `NumberToIntegerAction` | A/B | 数值闭环固定选择写整数，或帧内 Java 求值 | R17 | 取整模式、越界、缓存失效与动态回退 |
| 数值范围判断 | `CHECK_NUMBER_IN_VALUE_AREA` | `CheckNumberInValueArea` | B | 控制帧内 Java 按需求值 | Conditions / ConditionWrite | 闭区间、边界与反向端点 |
| 组合为数值范围 | `NUMBER_TO_VALUE_AREA` | `NumberToValueArea` | B | 控制帧内 Java 按需求值 | Conditions / ConditionWrite | 端点整数转换与逆序范围 |
| 数学公式 | `MATH_EXPRESSION` | `MathExpressionAction` | B | 控制帧内 Java 按需求值 | ExpressionMode | Java exp4j 按需读取动态变量，固定公式仅复用未绑定模板 |
| 转换为文本 | `STRING_FROM_OBJECT` | `StringFromObjectAction` | B | 控制帧内 Java 文本求值 | TextValues | 保留 Java UTF-16、正则、数字和 Gson 类型规则 |
| 文本转数值 | `STRING_TO_NUMBER` | `StringToNumberAction` | B | 控制帧内 Java 文本求值 | TextValues | 保留 Java UTF-16、正则、数字和 Gson 类型规则 |
| 文本拼接 | `STRING_APPEND` | `StringAppendAction` | B | 控制帧内 Java 文本求值 | TextValues | 保留 Java UTF-16、正则、数字和 Gson 类型规则 |
| 文本截取 | `STRING_SUBSTRING` | `StringSubStringAction` | B | 控制帧内 Java 文本求值 | TextValues | 保留 Java UTF-16、正则、数字和 Gson 类型规则 |
| 文本正则匹配 | `STRING_REGEX` | `StringMatchAction` | D | 文本、编码、正则或 JSON 转换 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 文本分割 | `STRING_SPLIT` | `StringSplitAction` | B | 控制帧内 Java 文本求值 | TextValues | 保留 Java UTF-16、正则、数字和 Gson 类型规则 |
| 文本比较 | `STRING_EQUAL` | `StringEqualAction` | B | 控制帧内 Java 文本求值 | TextValues | 保留 Java UTF-16、正则、数字和 Gson 类型规则 |
| 文本替换 | `STRING_REPLACE` | `StringReplaceAction` | B | 控制帧内 Java 文本求值 | TextValues | 保留 Java UTF-16、正则、数字和 Gson 类型规则 |
| 文本编码 | `STRING_ENCODE` | `StringEncodeAction` | D | 文本、编码、正则或 JSON 转换 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 文本解码 | `STRING_DECODE` | `StringDecodeAction` | D | 文本、编码、正则或 JSON 转换 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 文本加密 | `STRING_ENCRYPT` | `StringEncryptAction` | D | 文本、编码、正则或 JSON 转换 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 通用加解密 | `CRYPTO` | `CryptoAction` | D | 文本、编码、正则或 JSON 转换 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| OCR识别文本 | `GET_OCR_TEXT` | `GetOcrTextAction` | D | 读取输入图片及选定模型，返回识别结果 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| OCR文本是否存在 | `IS_OCR_TEXT_EXIST` | `IsOcrTextExistAction` | D | 读取输入图片及选定模型，返回识别结果 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| OCR查找文本 | `FIND_OCR_TEXT` | `FindOcrTextAction` | D | 读取输入图片及选定模型，返回识别结果 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| JSON解析 | `PARSE_JSON` | `ParseJsonAction` | B | 控制帧内 Java 文本求值 | JsonReuse | 保留 Java UTF-16、正则、数字和 Gson 类型规则 |
| 新建单选 | `STRING_TO_SINGLE_SELECT` | `StringToSingleSelectAction` | D | 文本、编码、正则或 JSON 转换 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 读取屏幕文本 | `READ_SCREEN_TEXT` | `ReadScreenTextAction` | C | 仅执行连线，固定针脚 | Adapter / Business | 服务未连接时返回空文本 |
| 语音识别 | `SPEECH_RECOGNIZE` | `SpeechRecognizeAction` | D | 录音权限检查和语音识别回调 | 注册表 | 等待、取消或跨线程交接未由单请求覆盖 |
| 条件组合 | `BOOLEAN_AND` | `BooleanAndAction` | B | 控制帧内 Java 按需求值 | Leaves | 与、或、短路开启及关闭 |
| 反转条件 | `BOOLEAN_NOT` | `BooleanNotAction` | B | 控制帧内 Java 按需求值 | Leaves | 否定结果及真假分支选择 |
| 查找控件 | `FIND_NODE` | `FindNodeAction` | D | 查找窗口或读取窗口树 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 控件是否存在 | `IS_NODE_EXIST` | `IsNodeExistAction` | D | 查找窗口或读取窗口树 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 获取控件信息 | `GET_NODE_INFO` | `GetNodeInfoAction` | D | 读取传入的无障碍节点、父子关系或有效性 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 获取子控件 | `GET_NODE_CHILDREN` | `GetNodeChildrenAction` | D | 读取传入的无障碍节点、父子关系或有效性 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 获取父控件 | `GET_NODE_PARENT` | `GetNodeParentAction` | D | 读取传入的无障碍节点、父子关系或有效性 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 获取所有窗口 | `GET_WINDOWS` | `GetWindowsAction` | D | 查找窗口或读取窗口树 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 是有效控件? | `CHECK_NODE_VALID` | `CheckNodeValidAction` | D | 读取传入的无障碍节点、父子关系或有效性 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 点击控件 | `NODE_TOUCH` | `NodeTouchAction` | D | 节点操作或坐标触摸 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 输入框输入文本 | `EDITTEXT_INPUT` | `EditTextInputAction` | D | 编辑或粘贴文本，按分支访问剪贴板 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 输入框粘贴 | `EDITTEXT_PASTE` | `EditTextPasteAction` | D | 编辑或粘贴文本，按分支访问剪贴板 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 手动选择控件 | `PICK_NODE` | `PickNodeAction` | D | 显示选择或输入窗口，等待交互结果 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 滚动容器 | `SCROLL_CONTAINER` | `ScrollContainerAction` | D | 滚动容器并读取窗口指纹 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 查找并点击 | `TOUCH_NODE_FIND` | `TouchNodeFindAction` | D | 节点操作或坐标触摸 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 按 ViewId 取文本 | `GET_VIEW_TEXT` | `GetViewTextAction` | D | 查找窗口或读取窗口树 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 导出 UI 树 | `EXPORT_UI_TREE` | `ExportUiTreeAction` | D | 查找窗口或读取窗口树 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 获取屏幕界面 | `GET_IMAGE` | `GetImageAction` | D | 采集并裁剪截图 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 加载图片 | `LOAD_IMAGE` | `LoadImageAction` | D | 图像、二维码或颜色局部转换 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 裁剪图片 | `CROP_IMAGE` | `CropImageAction` | C | 仅执行连线，固定针脚 | Adapter / Business | 合成图片裁剪、颜色、偏移 |
| 缩放图片 | `RESIZE_IMAGE` | `ResizeImageAction` | D | 图像、二维码或颜色局部转换 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 保存图片 | `SAVE_IMAGE` | `SaveImageAction` | D | 保存相册图片，可设置定时删除 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 识别图片 | `FIND_IMAGE` | `FindImageAction` | D | 图像匹配，按来源选择传入图片或屏幕帧 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 识别所有匹配图片 | `FIND_IMAGES` | `FindImagesAction` | D | 图像匹配，按来源选择传入图片或屏幕帧 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 批量识别图片 | `FIND_IMAGE_BATCH` | `FindImageBatchAction` | D | 图像匹配，按来源选择传入图片或屏幕帧 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 图片是否存在 | `IS_IMAGE_EXIST` | `IsImageExistAction` | D | 图像匹配，按来源选择传入图片或屏幕帧 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 点击图片 | `TOUCH_IMAGE` | `TouchImageAction` | D | 识别后按分支注入触摸 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 生成二维码 | `CREATE_QRCODE` | `CreateQRCodeAction` | D | 图像、二维码或颜色局部转换 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 解析二维码 | `PARSE_QRCODE` | `ParseQRCodeAction` | D | 图像、二维码或颜色局部转换 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 条码识别 | `PARSE_BARCODE` | `ParseBarcodeAction` | D | 在图片或屏幕帧上识别目标、条码或颜色 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 目标识别 | `YOLO_DETECT` | `YoloDetectAction` | D | 在图片或屏幕帧上识别目标、条码或颜色 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 获取颜色 | `GET_COLOR` | `GetColorAction` | D | 在图片或屏幕帧上识别目标、条码或颜色 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 识别颜色 | `FIND_COLORS` | `FindColorsAction` | D | 在图片或屏幕帧上识别目标、条码或颜色 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 多点找色 | `FIND_MULTI_COLORS` | `FindMultiColorsAction` | D | 在图片或屏幕帧上识别目标、条码或颜色 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 颜色是否存在 | `IS_COLOR_EXIST` | `IsColorExistAction` | D | 在图片或屏幕帧上识别目标、条码或颜色 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 颜色比较 | `COLOR_EQUAL` | `ColorEqualAction` | B | 控制帧内 Java 几何和颜色求值 | GeometryConditions | 坐标变换、边界和颜色对照 |
| 点击颜色 | `TOUCH_COLOR` | `TouchColorAction` | D | 识别后按分支注入触摸 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 区域转数值 | `AREA_TO_INT` | `AreaToIntegerAction` | B | 控制帧内 Java 几何和颜色求值 | GeometryConditions | 坐标变换、边界和颜色对照 |
| 数值转区域 | `AREA_FROM_INT` | `AreaFromIntegerAction` | B | 控制帧内 Java 几何和颜色求值 | GeometryConditions | 坐标变换、边界和颜色对照 |
| 区域偏移 | `AREA_OFFSET` | `AreaOffsetAction` | B | 控制帧内 Java 几何和颜色求值 | GeometryConditions | 坐标变换、边界和颜色对照 |
| 位置是否在区域里 | `CHECK_AREA_CONTAIN_POS` | `CheckAreaContainPosAction` | B | 控制帧内 Java 几何和颜色求值 | GeometryConditions | 坐标变换、边界和颜色对照 |
| 区域关系 | `CHECK_AREA_RELATION` | `CheckAreaRelationAction` | B | 控制帧内 Java 几何和颜色求值 | GeometryConditions | 坐标变换、边界和颜色对照 |
| 取区域交集 | `GET_AREA_INTERSECTION` | `GetAreaIntersectionAction` | B | 控制帧内 Java 几何和颜色求值 | GeometryConditions | 坐标变换、边界和颜色对照 |
| 取区域中心 | `GET_AREA_CENTER` | `GetAreaCenterAction` | B | 控制帧内 Java 几何和颜色求值 | GeometryConditions | 坐标变换、边界和颜色对照 |
| 取区域随机位置 | `GET_AREA_RANDOM` | `GetAreaRandomAction` | D | 读取随机源并生成数值或坐标 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 手动选择区域 | `PICK_AREA` | `PickAreaAction` | D | 显示选择或输入窗口，等待交互结果 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 标记区域 | `MARK_AREA` | `MarkAreaAction` | D | 显示、标记或关闭悬浮内容 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 位置转数值 | `POINT_TO_INT` | `PointToIntegerAction` | B | 控制帧内 Java 几何和颜色求值 | GeometryConditions | 坐标变换、边界和颜色对照 |
| 数值转位置 | `POINT_FROM_INT` | `PointFromIntegerAction` | B | 控制帧内 Java 几何和颜色求值 | GeometryConditions | 坐标变换、边界和颜色对照 |
| 位置偏移 | `POINT_OFFSET` | `PointOffsetAction` | B | 控制帧内 Java 几何和颜色求值 | GeometryConditions | 坐标变换、边界和颜色对照 |
| 位置转为手势 | `POINT_TO_TOUCH` | `PointToTouchAction` | D | 位置、区域或手势数据转换 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 位置列表转为手势 | `POINTS_TO_TOUCH` | `PointsToTouchAction` | D | 位置、区域或手势数据转换 | 注册表 | 未验证该值类型的转换、错误和输出所有权 |
| 执行手势 | `TOUCH` | `TouchAction` | B | 仅执行连线，固定针脚 | Adapter / Business | 屏幕不可用替身，未注入手势 |
| 点击位置 | `TOUCH_POINT` | `TouchPointAction` | D | 提交实际手势或触摸 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 手势滑动 | `GESTURE` | `GestureAction` | D | 提交实际手势或触摸 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 双指手势 | `MULTI_TOUCH_GESTURE` | `MultiTouchGestureAction` | D | 提交实际手势或触摸 | 注册表 | 需保持显示目标、Android 对象和回调生命周期 |
| 新建列表 | `LIST_MAKE` | `MakeListAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 列表长度 | `LIST_SIZE` | `ListSizeAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 列表是否为空 | `LIST_IS_EMPTY` | `ListIsEmptyAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 是否包含元素 | `LIST_CONTAIN` | `ListContainAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 添加元素 | `LIST_ADD` | `ListAddAction` | B | 混合帧内 Java 单出口修改 | CollectionWrite | 共享、顺序、停止与修改传播 |
| 移除索引元素 | `LIST_REMOVE` | `ListRemoveAction` | B | 混合帧内 Java 单出口修改 | CollectionWrite | 共享、顺序、停止与修改传播 |
| 移除元素对象 | `LIST_REMOVE_OBJECT` | `ListRemoveObjectAction` | B | 混合帧内 Java 单出口修改 | CollectionWrite | 共享、顺序、停止与修改传播 |
| 列表拼接 | `LIST_APPEND` | `ListAppendAction` | B | 混合帧内 Java 单出口修改 | CollectionWrite | 共享、顺序、停止与修改传播 |
| 清空列表 | `LIST_CLEAR` | `ListClearAction` | B | 混合帧内 Java 单出口修改 | CollectionWrite | 共享、顺序、停止与修改传播 |
| 获取元素 | `LIST_GET` | `ListGetAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 设置元素 | `LIST_SET` | `ListSetAction` | B | 混合帧内 Java 单出口修改 | CollectionWrite | 共享、顺序、停止与修改传播 |
| 元素索引 | `LIST_INDEX_OF` | `ListIndexOfAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 获取子列表 | `LIST_SUBLIST` | `ListSubListAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 遍历列表 | `LIST_FOREACH` | `ListForeachAction` | D | 遍历集合并多次派发循环体 | Collection | 遍历顺序、回调和可变引用跨越多次求值 |
| 列表排序 | `LIST_SORT` | `ListSortAction` | D | 原位修改传入的集合，其他引用可见 | Collection | 遍历顺序、回调和可变引用跨越多次求值 |
| 列表翻转 | `LIST_REVERSE` | `ListReverseAction` | B | 混合帧内 Java 单出口修改 | CollectionWrite | 共享、顺序、停止与修改传播 |
| 新建字典 | `MAP_MAKE` | `MakeMapAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 字典长度 | `MAP_SIZE` | `MapSizeAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 字典是否为空 | `MAP_IS_EMPTY` | `MapIsEmptyAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 字典是否包含键 | `MAP_CONTAIN_KEY` | `MapContainKeyAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 字典是否包含值 | `MAP_CONTAIN_VALUE` | `MapContainValueAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 添加或替换值 | `MAP_SET` | `MapSetAction` | B | 混合帧内 Java 单出口修改 | CollectionWrite | 共享、顺序、停止与修改传播 |
| 移除键值对 | `MAP_REMOVE` | `MapRemoveAction` | B | 混合帧内 Java 单出口修改 | CollectionWrite | 共享、顺序、停止与修改传播 |
| 字典拼接 | `MAP_APPEND` | `MapAppendAction` | B | 混合帧内 Java 单出口修改 | CollectionWrite | 共享、顺序、停止与修改传播 |
| 清空字典 | `MAP_CLEAR` | `MapClearAction` | B | 混合帧内 Java 单出口修改 | CollectionWrite | 共享、顺序、停止与修改传播 |
| 获取值 | `MAP_GET` | `MapGetAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 获取所有键 | `MAP_KEYS` | `MapGetKeysAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 获取所有值 | `MAP_VALUES` | `MapGetValuesAction` | B | 混合帧内 Java 按需读取 | CollectionRead | Java 保持集合引用、索引与空值语义 |
| 遍历字典 | `MAP_FOREACH` | `MapForeachAction` | D | 遍历集合并多次派发循环体 | Collection | 遍历顺序、回调和可变引用跨越多次求值 |
| 编辑行 | `WRITE_FILE_LINE` | `WriteFileLineAction` | D | 写入、删除、复制、创建或解压文件 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 读取一行 | `READ_FILE_LINE` | `ReadFileLineAction` | D | 读取文件、行或目录信息 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 读取所有行 | `READ_ALL_FILE_LINES` | `ReadAllFileLinesAction` | D | 读取文件、行或目录信息 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 创建 | `CREATE_FILE` | `CreateFileAction` | D | 写入、删除、复制、创建或解压文件 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 读取文件 | `READ_FILE` | `ReadFileAction` | D | 读取文件、行或目录信息 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 写入文件 | `WRITE_FILE` | `WriteFileAction` | B | 仅执行连线，固定针脚 | Pilot | 私有目录覆盖、追加、停止与失败出口 |
| 文件是否存在 | `FILE_EXISTS` | `FileExistsAction` | D | 读取文件、行或目录信息 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 删除文件 | `DELETE_FILE` | `DeleteFileAction` | D | 写入、删除、复制、创建或解压文件 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 列出目录 | `LIST_DIR` | `ListDirAction` | D | 读取文件、行或目录信息 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
| 复制文件 | `COPY_FILE` | `CopyFileAction` | B | 仅执行连线，固定针脚 | Adapter / Business | 私有目录复制和源文件缺失 |
| 压缩/解压 | `ZIP_ARCHIVE` | `ZipArchiveAction` | D | 写入、删除、复制、创建或解压文件 | 注册表 | 外部状态或副作用尚无独立提交与收尾协议 |
