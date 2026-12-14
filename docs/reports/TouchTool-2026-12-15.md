# TouchTool 卡片与功能可用性检查

2026-12-15 · Android Debug · 基线 `b3c5d9c6` · 真机 23113RKC6C（Android 17）

**建议先修复 5 个会中断任务或导致循环无法正常结束的问题，再做全量验收。** 241 种卡片都能创建和复制。77 种至少有一个具体结果符合预期，另有 56 种仅做了结构检查。当前证据不足以判定全部功能可正常使用。本报告只记录检查结果和建议，未修改应用逻辑。

[优先问题](#issues) · [功能检查](#features) · [逐卡清单](#cards) · [界面入口](#ui) · [测试证据](#tests)

## 覆盖与判定

按 [卡片说明](../卡片使用说明.md)、[针脚说明](../针脚类型说明.md)、[交互规则](../UI组件说明.md)、[虚拟屏说明](../虚拟屏使用说明.md) 和仓库测试判断。对文档未定义的边界，要求能安全结束、给出明确的空结果或失败反馈。下表按每种卡片最重要的结论归类，各行互斥。单个样例仅代表对应输入，尚未穷尽所有选项、权限、厂商系统和执行组合。

| 结论 | 数量 | 证据和适用范围 |
|---|---:|---|
| 异常 | 5 | 合法连线或可输入的边界值复现，见下表。普通样例即使通过也归入本行。 |
| 条件风险 | 5 | 缺少运行前提时直接调用报错，恢复前提后能返回。尚未证明日常编辑路径必然触发。 |
| 示例通过 | 77 | 至少验证一个实际输出、分支、回调、时间范围或可观察的状态变化。 |
| 调用返回 | 70 | 指定或默认输入能结束。可能走空操作或内部捕获错误，尚未核对结果。 |
| 局部检查 | 28 | 26 个触发器检查启用、重入与就绪判断，2 个图像动作检查匹配参数或匹配器。 |
| 仅建卡 | 56 | 注册、复制、布局和默认针脚结构通过，未执行该卡的业务动作。 |

[枚举](../../app/src/main/java/top/bogey/touch_tool/bean/action/ActionType.java) 共 242 项，扣除并行分支内部入口 `INNER_START` 得到 241 个用户类型，与说明中的 241 个卡片锚点逐一相符。[分组表](../../app/src/main/java/top/bogey/touch_tool/bean/action/ActionMap.java) 中 28 组共 242 个入口，5 个点击动作跨组列出，去重后为 237 种。另有执行任务和 3 个变量入口。全表按类型去重，保留所有分组。

<a id="issues"></a>

## 优先问题与验收方案

**P1 表示应优先修复的任务执行问题。** 以下为实测。前三项通过下游针脚按需取值，取色使用上游图片。异常进入 [TaskRunnable 的异常处理](../../app/src/main/java/top/bogey/touch_tool/service/TaskRunnable.java#L216) 时会中止当次正常调用链。没有证据表明这些异常一定导致整个应用退出。

| 编号与位置 | 复现与实际结果 | 建议与回归标准 |
|---|---|---|
| P1-1 [文本截取](../../app/src/main/java/top/bogey/touch_tool/bean/action/string/StringSubStringAction.java#L41) | 文本留空，起止均为 1，输出接文本拼接。限制索引时抛出 `IllegalArgumentException: 1 > 0`。非空 `abcdef` 取 1 到 4 得 `abcd`。 | 在计算索引前处理空串并输出空串。覆盖空串、单字、负索引、反向和越界。保留现有含尾语义，同步修正文档“不含结束”的说法。 |
| P1-2 [获取子列表](../../app/src/main/java/top/bogey/touch_tool/bean/action/list/ListSubListAction.java#L48) | 空列表，起止均为 1，输出接列表长度。相同的范围异常。非空 [a,b,c] 取 -1 至 2 可得 [b,c]。 | 列表为空时直接返回同元素类型的空列表。依次输入非空和空，断言长度归零、元素类型保留、后续动作继续。 |
| P1-3 [获取父控件](../../app/src/main/java/top/bogey/touch_tool/bean/action/node/GetNodeParentAction.java#L32) | 输入默认无效控件，输出接“是有效控件?”。针脚对象存在，但内部节点为空，调用 `getParent()` 抛空指针。真机测试按钮可取到父节点。 | 同时判断针脚和节点。空节点、无父节点时返回无效控件并重置旧值，接有效性判断应得 false。再测控件消失和窗口切换。 |
| P1-4 [循环执行…次](../../app/src/main/java/top/bogey/touch_tool/bean/action/logic/ForLoopAction.java#L50) | 步长 1，2147483646 到 2147483647 应为 2 次，第 3 次却是 -2147483648。反向到 -2147483648 同样回绕。测试拦截循环体回调并在第 6 次截停，普通 1 到 5 正常。 | 用 long 保存迭代值和步幅，先转 long 再取绝对值，越过终点即退出。两组边界只执行 2 次，完成分支各走 1 次。另测零步长、最小负步长与取消。 |
| P1-5 [获取颜色](../../app/src/main/java/top/bogey/touch_tool/bean/action/image/GetColorAction.java#L54) | 加载 64×64 样图，读取 (5,5) 得红色。读取 (64,5) 时 `Bitmap.getPixel` 抛出 `x must be < bitmap.width()`。裁剪后沿用屏幕坐标也可能超界。 | 以实际位图宽高校验 x 和 y，越界返回明确失败提示，避免悄悄读取边缘色。覆盖负坐标、最后一列、宽高边界、裁剪偏移与空图。 |

### P2 条件风险与交互问题

| 范围 | 证据 | 建议与验收 |
|---|---|---|
| [获取网络状态](../../app/src/main/java/top/bogey/touch_tool/bean/action/system/GetNetworkStatusAction.java#L33) | 服务未就绪时，状态列表尚未初始化，接列表长度也抛空指针。服务就绪后正常。 | 明确区分“状态未知”和“无网络”。在首条回调前输出约定的空列表或查询当前状态。覆盖冷启动、断网和恢复。 |
| 获取屏幕状态、任务是否运行中、获取所有运行中的任务 | 在服务为空的测试进程中直接执行均抛空指针。原有服务恢复后可返回。 | 屏幕尺寸优先使用有效 Context，其余先判断服务连接。用服务断开、重绑和任务切换验证反馈，不把未知状态误报为没有任务。 |
| [新建单选](../../app/src/main/java/top/bogey/touch_tool/bean/action/string/StringToSingleSelectAction.java#L42) | 无下游时直接求值会读取空的 linkedPin。连到“取整”的模式针脚可以求值。 | 对空目标提前返回或使用本地选项，覆盖断线、撤销和旧任务缺失目标。孤立输出通常不会被任务主动读取。 |
| [蓝图页面生命周期](../../app/src/main/java/top/bogey/touch_tool/ui/MainActivity.java#L73) | 5 项连线测试同批在准备阶段失败，旧 NavHostFragment 已脱离，读取子管理器触发 IllegalStateException。5 项单独重跑通过。尚未证实正常操作必现。 | 销毁时按实例身份清理 Activity 引用，访问前检查宿主仍已挂载。按缩放、退出、重进、接线的顺序连续运行，不能只复跑失败类。 |
| 蓝图图标读屏 | 实际主题加载后，抽查的返回、保存、搜索、更多、添加、复制、删除、上一个、下一个按钮在布局阶段均无文字和 contentDescription。 | 补齐本地化描述和禁用态，状态变化时更新。再用读屏服务逐个聚焦确认，布局检查不能代替读屏体验。 |
| 说明一致性 | “获取变量”的说明写输出不可连线，真机将文本变量接入文本拼接能读回写入值。文本截取的结束位置也与说明不一致。 | 分清变量选择和变量值输出。为两处各附一个可执行示例，文档生成检查另加语义样例。 |

<a id="features"></a>

## 功能检查

| 功能 | 实际证据 | 仍需验证或优化 |
|---|---|---|
| 启动和导航 | 冷启动、任务 / 工具 / 设置切换、插件列表、模型管理、手动执行设置页均可见，能返回。 | 连续进出二级页、横屏和后台回收后检查旧页面引用。 |
| 任务页、标签与搜索 | 测试用 36 条临时任务验证分批加载和从列表进入蓝图。列表滚动和复挂测试通过。 | 搜索历史、标签编辑、批量移动、复制、导出和删除的结果需在隔离任务库验证。 |
| 创建、共享、导入、备份与加密 | 导入检查器、任务包加密单测通过。已核对清单入口和弹窗布局。 | 同 ID 覆盖、导入副本、密码错误、损坏包、外部分享、定期备份和恢复需要端到端验证。 |
| 蓝图编辑 | 真机覆盖整理与撤销、离屏卡片、运行和停止、缩放、主题、针脚热区、选择弹层、过滤条件和挪线。 | 连线测试存在顺序依赖。搜索定位、多选、保存组、重做、跨任务粘贴和锁定仍需组合测试。 |
| 大蓝图、内存与手势 | 真机验证最低编辑缩放与回收、小图保留离屏卡。单测覆盖视口、网格、拖动、边缘滚动和连线几何。 | 低内存设备持续平移、整图总览回切、千卡导出和旋转时的帧耗时待测。 |
| 任务代码、变量、子任务及脚本 | 任务代码往返后脚本成功和失败分支正确。变量读写和无参子任务返回通过。 | 复杂参数、持久化、全局变量冲突、非法代码回滚和撤销恢复需追加样例。 |
| 触发器与事件 | 26 个开始动作的开关和就绪方法可调用。定时表达式、传感器判断、事件分发和手柄映射有单测。 | 真实通知、插拔、外部调用、网络切换、蓝牙、摇动、音量键、手柄、跨日与开机事件未逐个实发。 |
| 无障碍与控件 | 用应用内临时弹窗验证等待、按文本查找、按 ID 读取、树导出、取父节点、两种点击和输入。无障碍控制器有单测。 | 补测跨应用、失效窗口、厂商后台断连、WebView、粘贴及手动选择。 |
| 文件与线程 | 缓存目录内验证创建、行操作、复制、压缩与读写删除。验证锁、计数器、异步等待和取消。 | 文件拒权、磁盘满、解压、并发竞争、超时回收及分支日志归属待测。 |
| 网络与 MCP | 本机回环核验 HTTP、UDP 和 WebSocket 收发关闭。MCP 端点单测通过。 | 服务端任务、真实多客户端、超时、限流、重连和文件传输需联调。未发送外部消息或调用收费模型。 |
| 虚拟屏与镜像 | 真机覆盖建屏、改尺寸、旋转、手势、找图点击、音频、录制、释放、自动接管。补跑计算器主副屏移动及独立测试页的预览和穿透。 | 预览补测使用 displayPreviewOnly，未执行独立交互窗中的计算器按键操作。逐应用兼容、长时保活和跨 ROM 需再测。 |
| 图像、条码与识别 | 七种匹配模式、样图裁剪、缩放、找色、二维码生成与两种解析、图片预览操作均有结果。 | OCR、YOLO、语音、相册保存和模型导入需指定测试素材及插件，未据匹配器结果推断通过。 |
| 悬浮窗、录制和工具 | 颜色编辑、图片预览和虚拟屏悬浮窗有实测。工具页 7 项已核对分发入口。 | 手动执行窗、节点选择、录制回放、运行日志、贴图与通知授权仍需按“允许、拒绝、撤销后重试”验证。 |
| 设置、权限与个性化 | 设置布局两方向构建通过，蓝图昼夜、自选色与弹层测试通过。权限策略、兼容性摘要、设置键有单测。 | 逐开关持久化、缓存清理、备份、厂商跳转及 LLM 档案迁移未执行。建议优先补拒权反馈和重进页面回显。 |
| 系统集成 | 清单核对快捷方式、Tasker、桌面小组件、快捷磁贴、通知监听、启动广播、保活与恢复、文件分享、Shizuku 和录屏服务。 | 只核对入口和部分底层逻辑。未替换系统设置、发送通知回复或操作用户任务以验证外部效果。 |

### 性能建议

真机图像基准每种输入连续测 9 次并比对结果签名。合成场景的边缘匹配中位数 174.5 ms，单次模板匹配 37.4 ms，金字塔匹配 22.2 ms。仓库截图样例中找图 43.7 ms、找色 10.1 ms。各模式使用的参数和算法不同，仅作单机基线。高频识别任务优先缩小搜索区域并复用同帧数据。优化前后用相同模板、区域、命中数和设备比较中位数、P95 与漏检率。

<a id="cards"></a>

## 逐卡清单

每行的数字为该实例的针脚总数，包括隐藏针脚和执行针脚。动态卡和变量实例取本次样本。点击卡名查看对应说明、输入输出和预期用途。每组下方列出应补充的验收场景，未执行的项目均保留在表内。

[开始](#qa-start) · [事件](#qa-event) · [逻辑](#qa-logic) · [通用](#qa-normal) · [任务](#qa-task) · [点击](#qa-click) · [手势](#qa-gesture) · [应用](#qa-app) · [系统](#qa-system) · [消息](#qa-message) · [媒体](#qa-media) · [网络](#qa-network) · [剪贴板](#qa-clipboard) · [数值](#qa-number) · [文本](#qa-string) · [识别](#qa-recognize) · [条件](#qa-boolean) · [查找控件](#qa-node) · [控件操作](#qa-node_operate) · [图片](#qa-image) · [二维码](#qa-qrcode) · [颜色](#qa-color) · [区域](#qa-area) · [位置](#qa-point) · [列表](#qa-list) · [字典](#qa-map) · [文件](#qa-file) · [线程](#qa-thread) · [任务与变量入口](#qa-special)

<a id="qa-start"></a>

### 开始

逐项模拟进入、退出、跨日和重复启动。自定义入口加测带参和异常返回。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [手动执行](../卡片使用说明.md#card-MANUAL_START) | `MANUAL_START` | 13 | 局部检查 | 触发配置和起点连线，未点真实手动悬浮窗 |
| [进应用或界面时执行](../卡片使用说明.md#card-APPLICATION_START) | `APPLICATION_START` | 8 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [退出应用时执行](../卡片使用说明.md#card-APPLICATION_QUIT_START) | `APPLICATION_QUIT_START` | 7 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [应用进入小窗时执行](../卡片使用说明.md#card-APPLICATION_FREEFORM_START) | `APPLICATION_FREEFORM_START` | 7 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [定时执行](../卡片使用说明.md#card-TIME_START) | `TIME_START` | 9 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [倒计时](../卡片使用说明.md#card-COUNTDOWN_START) | `COUNTDOWN_START` | 6 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [定时任务](../卡片使用说明.md#card-CRON_TRIGGER) | `CRON_TRIGGER` | 9 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [自定义开始](../卡片使用说明.md#card-CUSTOM_START) | `CUSTOM_START` | 1 | 示例通过 | 无参子任务执行后，父任务脚本返回 back |
| [自定义结束](../卡片使用说明.md#card-CUSTOM_END) | `CUSTOM_END` | 2 | 示例通过 | 无参子任务执行后，父任务脚本返回 back |

<a id="qa-event"></a>

### 事件

在测试设备投递一次、连续两次和不匹配事件，核对触发次数、事件数据和任务停止后注销。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [收到新通知时执行](../卡片使用说明.md#card-NOTIFICATION_START) | `NOTIFICATION_START` | 10 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [网络状态变更时执行](../卡片使用说明.md#card-NETWORK_START) | `NETWORK_START` | 7 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [电池状态变更时执行](../卡片使用说明.md#card-BATTERY_START) | `BATTERY_START` | 7 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [屏幕状态变更时执行](../卡片使用说明.md#card-SCREEN_START) | `SCREEN_START` | 6 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [倒立开始](../卡片使用说明.md#card-INVERT_START) | `INVERT_START` | 15 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [蓝牙连接变更时执行](../卡片使用说明.md#card-BLUETOOTH_START) | `BLUETOOTH_START` | 9 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [收到分享时执行](../卡片使用说明.md#card-RECEIVED_SHARE_START) | `RECEIVED_SHARE_START` | 5 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [收到广播时执行](../卡片使用说明.md#card-BROADCAST_START) | `BROADCAST_START` | 7 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [外部调用](../卡片使用说明.md#card-OUT_CALL_START) | `OUT_CALL_START` | 7 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [UDP 接收](../卡片使用说明.md#card-UDP_RECEIVE_START) | `UDP_RECEIVE_START` | 9 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [变量变化](../卡片使用说明.md#card-VARIABLE_CHANGE_START) | `VARIABLE_CHANGE_START` | 7 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [本地 HTTP 服务器](../卡片使用说明.md#card-HTTP_SERVER_START) | `HTTP_SERVER_START` | 12 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [日出日落](../卡片使用说明.md#card-SUNRISE_SUNSET_START) | `SUNRISE_SUNSET_START` | 7 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [传感器](../卡片使用说明.md#card-SENSOR_START) | `SENSOR_START` | 10 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [音量键](../卡片使用说明.md#card-VOLUME_KEY_START) | `VOLUME_KEY_START` | 6 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [媒体键](../卡片使用说明.md#card-MEDIA_BUTTON_START) | `MEDIA_BUTTON_START` | 6 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [手柄输入](../卡片使用说明.md#card-GAMEPAD_START) | `GAMEPAD_START` | 15 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [应用安装卸载](../卡片使用说明.md#card-APPLICATION_INSTALLED_START) | `APPLICATION_INSTALLED_START` | 7 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |
| [Logcat 日志](../卡片使用说明.md#card-LOGCAT_START) | `LOGCAT_START` | 7 | 局部检查 | 开关读写、重入方式、ready() 调用，未验证系统投递 |

<a id="qa-logic"></a>

### 逻辑

逐项断言命中与未命中、空分支、取消、超时和完成次数。阻塞选择要能随任务停止关闭。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [如果…就…](../卡片使用说明.md#card-IF_LOGIC) | `IF_LOGIC` | 4 | 示例通过 | 脚本成功和错误分支、条件分流 |
| [等待条件成立](../卡片使用说明.md#card-WAIT_IF_LOGIC) | `WAIT_IF_LOGIC` | 6 | 调用返回 | 条件置真后执行返回 |
| [循环执行…次](../卡片使用说明.md#card-FOR_LOGIC) | `FOR_LOGIC` | 8 | 异常 | 步长 1 在整数边界回绕。见 P1-4 |
| [条件循环执行](../卡片使用说明.md#card-WHILE_LOGIC) | `WHILE_LOGIC` | 5 | 调用返回 | 条件为假时返回 |
| [随机执行](../卡片使用说明.md#card-RANDOM_LOGIC) | `RANDOM_LOGIC` | 7 | 调用返回 | 无下游时返回 |
| [顺序执行](../卡片使用说明.md#card-SEQUENCE_LOGIC) | `SEQUENCE_LOGIC` | 4 | 调用返回 | 空分支执行返回 |
| [并行执行](../卡片使用说明.md#card-PARALLEL_LOGIC) | `PARALLEL_LOGIC` | 8 | 调用返回 | 无连线分支返回，未验证并发完成顺序 |
| [选择执行](../卡片使用说明.md#card-SWITCH_LOGIC) | `SWITCH_LOGIC` | 4 | 调用返回 | 空匹配表返回 |
| [手动选择执行](../卡片使用说明.md#card-CHOICE_LOGIC) | `CHOICE_LOGIC` | 10 | 仅建卡 | 待验选择或超时分支 |
| [等待控件](../卡片使用说明.md#card-WAIT_NODE) | `WAIT_NODE` | 14 | 示例通过 | 真实无障碍服务读取测试弹窗，命中目标按钮 |
| [阻塞式选择](../卡片使用说明.md#card-SELECTION_DIALOG) | `SELECTION_DIALOG` | 8 | 仅建卡 | 待验选择或超时分支 |
| [脚本](../卡片使用说明.md#card-SCRIPT) | `SCRIPT` | 7 | 示例通过 | 脚本成功和错误分支、条件分流 |

<a id="qa-normal"></a>

### 通用

验证编辑后回显、重复打开和取消。检查等待超时、日志落盘、悬浮窗释放。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [延时](../卡片使用说明.md#card-DELAY) | `DELAY` | 3 | 示例通过 | 默认延时达到测试下限 250 ms |
| [等待屏幕变化](../卡片使用说明.md#card-WAIT_SCREEN_CHANGE) | `WAIT_SCREEN_CHANGE` | 7 | 仅建卡 | 待验显示、取消或完成 |
| [输出日志](../卡片使用说明.md#card-LOG) | `LOG` | 7 | 调用返回 | 内存任务执行日志卡，未核对落盘 |
| [贴图到屏幕上](../卡片使用说明.md#card-STICK) | `STICK` | 7 | 仅建卡 | 待验显示、取消或完成 |
| [关闭贴图](../卡片使用说明.md#card-CLOSE_STICK) | `CLOSE_STICK` | 4 | 仅建卡 | 待验显示、取消或完成 |
| [配置面板](../卡片使用说明.md#card-INPUT_CONFIG) | `INPUT_CONFIG` | 9 | 仅建卡 | 待验显示、取消或完成 |
| [区域备注](../卡片使用说明.md#card-SHOW_TEXT) | `SHOW_TEXT` | 0 | 仅建卡 | 待验显示、取消或完成 |

<a id="qa-task"></a>

### 任务

只对测试任务核对运行列表、停止范围、开关持久化和悬浮窗同步。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [停止任务](../卡片使用说明.md#card-STOP_TASK) | `STOP_TASK` | 4 | 仅建卡 | 待验运行状态和任务存档 |
| [开关任务](../卡片使用说明.md#card-SWITCH_TASK) | `SWITCH_TASK` | 4 | 仅建卡 | 待验运行状态和任务存档 |
| [任务是否运行中](../卡片使用说明.md#card-IS_TASK_RUNNING) | `IS_TASK_RUNNING` | 2 | 条件风险 | 服务为空时异常，就绪后返回 |
| [获取所有运行中的任务](../卡片使用说明.md#card-GET_ALL_RUNNING_TASK) | `GET_ALL_RUNNING_TASK` | 4 | 条件风险 | 服务为空时异常，就绪后返回 |

<a id="qa-click"></a>

### 点击

在测试靶上比对坐标、命中数和未命中分支，覆盖裁剪偏移与横屏。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [执行手势](../卡片使用说明.md#card-TOUCH) | `TOUCH` | 5 | 示例通过 | 虚拟屏测试目标收到手势 |
| [点击位置](../卡片使用说明.md#card-TOUCH_POINT) | `TOUCH_POINT` | 7 | 示例通过 | 虚拟屏测试目标收到手势 |
| [点击控件](../卡片使用说明.md#card-NODE_TOUCH) | `NODE_TOUCH` | 7 | 示例通过 | 测试按钮收到点击回调 |
| [点击图片](../卡片使用说明.md#card-TOUCH_IMAGE) | `TOUCH_IMAGE` | 23 | 示例通过 | 虚拟屏双横向截图、右侧区域找图和点击反馈 |
| [点击颜色](../卡片使用说明.md#card-TOUCH_COLOR) | `TOUCH_COLOR` | 11 | 仅建卡 | 待验业务结果 |

<a id="qa-gesture"></a>

### 手势

记录各指针按下和抬起顺序，补测中断和旋转。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [手势滑动](../卡片使用说明.md#card-GESTURE) | `GESTURE` | 6 | 示例通过 | 虚拟屏测试目标收到手势 |
| [双指手势](../卡片使用说明.md#card-MULTI_TOUCH_GESTURE) | `MULTI_TOUCH_GESTURE` | 12 | 示例通过 | 虚拟屏测试目标收到手势 |

<a id="qa-app"></a>

### 应用

使用专用样例应用核对目标包、窗口与返回位置，补测未安装、小窗和主屏占用。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [打开应用](../卡片使用说明.md#card-OPEN_APP) | `OPEN_APP` | 9 | 仅建卡 | 待验应用与窗口切换 |
| [打开链接](../卡片使用说明.md#card-OPEN_URI_SCHEME) | `OPEN_URI_SCHEME` | 3 | 仅建卡 | 待验应用与窗口切换 |
| [打开快捷方式](../卡片使用说明.md#card-OPEN_SHORTCUT) | `OPEN_SHORTCUT` | 3 | 仅建卡 | 待验应用与窗口切换 |
| [获取当前应用](../卡片使用说明.md#card-GET_CURRENT_APPLICATION) | `GET_CURRENT_APPLICATION` | 2 | 调用返回 | 默认输入调用返回，未断言输出 |
| [是否在应用内](../卡片使用说明.md#card-CHECK_IN_APPLICATION) | `CHECK_IN_APPLICATION` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [文本转应用或界面](../卡片使用说明.md#card-STRING_TO_APP) | `STRING_TO_APP` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [等待在应用内](../卡片使用说明.md#card-WAIT_IN_APPLICATION) | `WAIT_IN_APPLICATION` | 6 | 仅建卡 | 待验应用与窗口切换 |
| [等待应用进入小窗](../卡片使用说明.md#card-WAIT_FREEFORM) | `WAIT_FREEFORM` | 6 | 仅建卡 | 待验应用与窗口切换 |
| [移动应用到屏幕](../卡片使用说明.md#card-MOVE_APP_DISPLAY) | `MOVE_APP_DISPLAY` | 6 | 仅建卡 | 待验应用与窗口切换 |
| [回桌面时托管应用](../卡片使用说明.md#card-HOME_TAKEOVER) | `HOME_TAKEOVER` | 7 | 仅建卡 | 待验应用与窗口切换 |
| [应用流转](../卡片使用说明.md#card-CAST_APP) | `CAST_APP` | 4 | 仅建卡 | 待验应用与窗口切换 |

<a id="qa-system"></a>

### 系统

隔离设备保存初值，分别验证拒绝权限、授权成功和恢复初值。外设和传感器要比对事件时间戳。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [执行Shell命令](../卡片使用说明.md#card-SHELL) | `SHELL` | 7 | 仅建卡 | 待验真实设备状态变化 |
| [分享到](../卡片使用说明.md#card-SHARE_TO) | `SHARE_TO` | 5 | 仅建卡 | 待验真实设备状态变化 |
| [模拟按键](../卡片使用说明.md#card-SYSTEM_KEY) | `SYSTEM_KEY` | 3 | 仅建卡 | 待验真实设备状态变化 |
| [发送手柄输入](../卡片使用说明.md#card-SEND_GAMEPAD_INPUT) | `SEND_GAMEPAD_INPUT` | 13 | 仅建卡 | 待验真实设备状态变化 |
| [系统设置](../卡片使用说明.md#card-SYSTEM_SETTING) | `SYSTEM_SETTING` | 5 | 仅建卡 | 待验真实设备状态变化 |
| [开关屏幕](../卡片使用说明.md#card-SWITCH_SCREEN) | `SWITCH_SCREEN` | 3 | 仅建卡 | 待验真实设备状态变化 |
| [熄屏](../卡片使用说明.md#card-SCREEN_OFF) | `SCREEN_OFF` | 4 | 仅建卡 | 待验真实设备状态变化 |
| [倒立状态](../卡片使用说明.md#card-INVERT_STATE) | `INVERT_STATE` | 6 | 调用返回 | 默认输入调用返回，未断言输出 |
| [获取屏幕状态](../卡片使用说明.md#card-GET_SCREEN_STATUS) | `GET_SCREEN_STATUS` | 3 | 条件风险 | 服务为空时异常，就绪后返回 |
| [屏幕录制开关](../卡片使用说明.md#card-SWITCH_CAPTURE) | `SWITCH_CAPTURE` | 4 | 仅建卡 | 待验真实设备状态变化 |
| [屏幕录制状态](../卡片使用说明.md#card-CHECK_CAPTURE_READY) | `CHECK_CAPTURE_READY` | 1 | 调用返回 | 默认输入调用返回，未断言输出 |
| [获取电池状态](../卡片使用说明.md#card-GET_BATTERY_STATUS) | `GET_BATTERY_STATUS` | 2 | 示例通过 | 年、时或电量位于预期范围 |
| [获取音量](../卡片使用说明.md#card-GET_VOLUME) | `GET_VOLUME` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [设置音量](../卡片使用说明.md#card-SET_VOLUME) | `SET_VOLUME` | 4 | 仅建卡 | 待验真实设备状态变化 |
| [获取日期](../卡片使用说明.md#card-GET_CURRENT_DATE) | `GET_CURRENT_DATE` | 5 | 示例通过 | 年、时或电量位于预期范围 |
| [获取时间](../卡片使用说明.md#card-GET_CURRENT_TIME) | `GET_CURRENT_TIME` | 6 | 示例通过 | 年、时或电量位于预期范围 |
| [等待传感器](../卡片使用说明.md#card-SENSOR_WATCH) | `SENSOR_WATCH` | 9 | 仅建卡 | 待验真实设备状态变化 |

<a id="qa-message"></a>

### 消息

使用测试通知渠道和接收器验证目标、内容、取消和权限拒绝，禁用真实回复。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [发送通知](../卡片使用说明.md#card-SEND_NOTIFICATION) | `SEND_NOTIFICATION` | 8 | 仅建卡 | 待验发送或取消结果 |
| [通知回复](../卡片使用说明.md#card-NOTIFICATION_REPLY) | `NOTIFICATION_REPLY` | 4 | 仅建卡 | 待验发送或取消结果 |
| [通知按钮](../卡片使用说明.md#card-NOTIFICATION_BUTTON) | `NOTIFICATION_BUTTON` | 4 | 仅建卡 | 待验发送或取消结果 |
| [清除通知](../卡片使用说明.md#card-NOTIFICATION_CLEAR) | `NOTIFICATION_CLEAR` | 3 | 仅建卡 | 待验发送或取消结果 |
| [弹出提示](../卡片使用说明.md#card-SEND_TOAST) | `SEND_TOAST` | 4 | 仅建卡 | 待验发送或取消结果 |
| [发送广播](../卡片使用说明.md#card-SEND_BROADCAST) | `SEND_BROADCAST` | 7 | 仅建卡 | 待验发送或取消结果 |

<a id="qa-media"></a>

### 媒体

在隔离音频环境验证播放、暂停、停止和中断释放，包括无语音引擎的失败反馈。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [播放铃声](../卡片使用说明.md#card-PLAY_RINGTONE) | `PLAY_RINGTONE` | 4 | 仅建卡 | 待验实际输出和停止 |
| [停止铃声](../卡片使用说明.md#card-STOP_RINGTONE) | `STOP_RINGTONE` | 3 | 仅建卡 | 待验实际输出和停止 |
| [文本转语音](../卡片使用说明.md#card-TEXT_TO_SPEECH) | `TEXT_TO_SPEECH` | 4 | 仅建卡 | 待验实际输出和停止 |
| [震动](../卡片使用说明.md#card-VIBRATE) | `VIBRATE` | 3 | 仅建卡 | 待验实际输出和停止 |

<a id="qa-network"></a>

### 网络

回环成功后补测断连、并发和超时。蓝牙与 WiFi 用测试外设，LLM 用无计费模拟端点。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [HTTP 请求](../卡片使用说明.md#card-HTTP_REQUEST) | `HTTP_REQUEST` | 15 | 示例通过 | 本机回环 HTTP 200，响应文本 ok |
| [UDP 发送](../卡片使用说明.md#card-UDP_SEND) | `UDP_SEND` | 5 | 示例通过 | 本机回环收到指定数据报 |
| [服务器响应](../卡片使用说明.md#card-HTTP_SERVER_RESPONSE) | `HTTP_SERVER_RESPONSE` | 5 | 仅建卡 | 待验连接和失败分支 |
| [云端 LLM](../卡片使用说明.md#card-LLM_QUERY) | `LLM_QUERY` | 5 | 仅建卡 | 待验连接和失败分支 |
| [连接 WebSocket](../卡片使用说明.md#card-WS_CONNECT) | `WS_CONNECT` | 9 | 示例通过 | 本机 WebSocket 回显文本，服务端收到关闭帧 |
| [发送 WebSocket](../卡片使用说明.md#card-WS_SEND) | `WS_SEND` | 6 | 示例通过 | 本机 WebSocket 回显文本，服务端收到关闭帧 |
| [接收 WebSocket](../卡片使用说明.md#card-WS_RECEIVE) | `WS_RECEIVE` | 7 | 示例通过 | 本机 WebSocket 回显文本，服务端收到关闭帧 |
| [关闭 WebSocket](../卡片使用说明.md#card-WS_CLOSE) | `WS_CLOSE` | 5 | 示例通过 | 本机 WebSocket 回显文本，服务端收到关闭帧 |
| [获取网络状态](../卡片使用说明.md#card-GET_NETWORK_STATUS) | `GET_NETWORK_STATUS` | 1 | 条件风险 | 状态未初始化时异常，服务就绪后正常返回 |
| [获取WiFi信息](../卡片使用说明.md#card-GET_WIFI_INFO) | `GET_WIFI_INFO` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [获取蓝牙设备](../卡片使用说明.md#card-GET_BLUETOOTH_DEVICES) | `GET_BLUETOOTH_DEVICES` | 1 | 调用返回 | 默认输入调用返回，未断言输出 |
| [连接 WiFi](../卡片使用说明.md#card-CONNECT_WIFI) | `CONNECT_WIFI` | 7 | 仅建卡 | 待验连接和失败分支 |
| [连接蓝牙设备](../卡片使用说明.md#card-CONNECT_BLUETOOTH) | `CONNECT_BLUETOOTH` | 5 | 仅建卡 | 待验连接和失败分支 |

<a id="qa-clipboard"></a>

### 剪贴板

用空白测试用户检验前台、后台、失焦和敏感内容限制。为保留现有内容，未操作用户剪贴板。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [复制到剪贴板](../卡片使用说明.md#card-WRITE_TO_CLIPBOARD) | `WRITE_TO_CLIPBOARD` | 3 | 仅建卡 | 待验前后台读写 |
| [从剪贴板读取](../卡片使用说明.md#card-READ_FROM_CLIPBOARD) | `READ_FROM_CLIPBOARD` | 4 | 仅建卡 | 待验前后台读写 |

<a id="qa-number"></a>

### 数值

追加零除数、负数、极值、小数精度、表达式错误和重复计算重置。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [数值相加](../卡片使用说明.md#card-NUMBER_ADD) | `NUMBER_ADD` | 4 | 示例通过 | 算术、比较或表达式示例值匹配 |
| [数值相减](../卡片使用说明.md#card-NUMBER_SUB) | `NUMBER_SUB` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [数值相乘](../卡片使用说明.md#card-NUMBER_MUL) | `NUMBER_MUL` | 4 | 示例通过 | 算术、比较或表达式示例值匹配 |
| [数值相除](../卡片使用说明.md#card-NUMBER_DIV) | `NUMBER_DIV` | 3 | 示例通过 | 算术、比较或表达式示例值匹配 |
| [取余数](../卡片使用说明.md#card-NUMBER_MOD) | `NUMBER_MOD` | 3 | 示例通过 | 算术、比较或表达式示例值匹配 |
| [数值比较](../卡片使用说明.md#card-NUMBER_GREATER) | `NUMBER_GREATER` | 4 | 示例通过 | 算术、比较或表达式示例值匹配 |
| [随机数](../卡片使用说明.md#card-NUMBER_RANDOM) | `NUMBER_RANDOM` | 4 | 调用返回 | 默认输入调用返回，未断言输出 |
| [取整](../卡片使用说明.md#card-NUMBER_TO_INT) | `NUMBER_TO_INT` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [取绝对值](../卡片使用说明.md#card-NUMBER_ABS) | `NUMBER_ABS` | 2 | 调用返回 | 默认输入调用返回，未断言输出 |
| [数值范围判断](../卡片使用说明.md#card-CHECK_NUMBER_IN_VALUE_AREA) | `CHECK_NUMBER_IN_VALUE_AREA` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [组合为数值范围](../卡片使用说明.md#card-NUMBER_TO_VALUE_AREA) | `NUMBER_TO_VALUE_AREA` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [数学公式](../卡片使用说明.md#card-MATH_EXPRESSION) | `MATH_EXPRESSION` | 2 | 示例通过 | 算术、比较或表达式示例值匹配 |

<a id="qa-string"></a>

### 文本

补测空串、中文、表情、非法正则、错误编码和多次计算不会残留旧值。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [文本转数值](../卡片使用说明.md#card-STRING_TO_NUMBER) | `STRING_TO_NUMBER` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [文本拼接](../卡片使用说明.md#card-STRING_APPEND) | `STRING_APPEND` | 4 | 示例通过 | 拼接、替换、分割或转换结果匹配 |
| [文本截取](../卡片使用说明.md#card-STRING_SUBSTRING) | `STRING_SUBSTRING` | 4 | 异常 | 空串抛异常，非空含尾。见 P1-1 |
| [文本正则匹配](../卡片使用说明.md#card-STRING_REGEX) | `STRING_REGEX` | 7 | 调用返回 | 默认输入调用返回，未断言输出 |
| [文本分割](../卡片使用说明.md#card-STRING_SPLIT) | `STRING_SPLIT` | 5 | 示例通过 | 拼接、替换、分割或转换结果匹配 |
| [文本比较](../卡片使用说明.md#card-STRING_EQUAL) | `STRING_EQUAL` | 6 | 调用返回 | 默认输入调用返回，未断言输出 |
| [文本替换](../卡片使用说明.md#card-STRING_REPLACE) | `STRING_REPLACE` | 5 | 示例通过 | 拼接、替换、分割或转换结果匹配 |
| [文本编码](../卡片使用说明.md#card-STRING_ENCODE) | `STRING_ENCODE` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [文本解码](../卡片使用说明.md#card-STRING_DECODE) | `STRING_DECODE` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [文本加密](../卡片使用说明.md#card-STRING_ENCRYPT) | `STRING_ENCRYPT` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [加解密](../卡片使用说明.md#card-CRYPTO) | `CRYPTO` | 9 | 调用返回 | 默认输入调用返回，未断言输出 |
| [JSON解析](../卡片使用说明.md#card-PARSE_JSON) | `PARSE_JSON` | 2 | 示例通过 | 真假值、键或构造结果符合断言 |
| [转换为文本](../卡片使用说明.md#card-STRING_FROM_OBJECT) | `STRING_FROM_OBJECT` | 2 | 示例通过 | 拼接、替换、分割或转换结果匹配 |
| [新建单选](../卡片使用说明.md#card-STRING_TO_SINGLE_SELECT) | `STRING_TO_SINGLE_SELECT` | 3 | 条件风险 | 连到取整模式可计算，孤立求值异常 |

<a id="qa-recognize"></a>

### 识别

使用带标注的图片、音频、条码和离线插件，分别统计成功、空结果与置信度。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [OCR识别文本](../卡片使用说明.md#card-GET_OCR_TEXT) | `GET_OCR_TEXT` | 10 | 仅建卡 | 待验识别内容和失败反馈 |
| [OCR查找文本](../卡片使用说明.md#card-FIND_OCR_TEXT) | `FIND_OCR_TEXT` | 12 | 仅建卡 | 待验识别内容和失败反馈 |
| [OCR文本是否存在](../卡片使用说明.md#card-IS_OCR_TEXT_EXIST) | `IS_OCR_TEXT_EXIST` | 5 | 仅建卡 | 待验识别内容和失败反馈 |
| [读取屏幕文本](../卡片使用说明.md#card-READ_SCREEN_TEXT) | `READ_SCREEN_TEXT` | 3 | 仅建卡 | 待验识别内容和失败反馈 |
| [解析条码](../卡片使用说明.md#card-PARSE_BARCODE) | `PARSE_BARCODE` | 7 | 示例通过 | 生成二维码，两条解析路径读回同一文本 |
| [语音识别](../卡片使用说明.md#card-SPEECH_RECOGNIZE) | `SPEECH_RECOGNIZE` | 9 | 仅建卡 | 待验识别内容和失败反馈 |

<a id="qa-boolean"></a>

### 条件

覆盖完整真值表，给右侧接带计数的动作验证是否短路。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [条件组合](../卡片使用说明.md#card-BOOLEAN_AND) | `BOOLEAN_AND` | 6 | 示例通过 | 真假值、键或构造结果符合断言 |
| [反转条件](../卡片使用说明.md#card-BOOLEAN_NOT) | `BOOLEAN_NOT` | 2 | 示例通过 | 真假值、键或构造结果符合断言 |

<a id="qa-node"></a>

### 查找控件

切换窗口后复测节点过期、无父节点、多匹配和区域过滤。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [查找控件](../卡片使用说明.md#card-FIND_NODE) | `FIND_NODE` | 31 | 示例通过 | 真实无障碍服务读取测试弹窗，命中目标按钮 |
| [控件是否存在](../卡片使用说明.md#card-IS_NODE_EXIST) | `IS_NODE_EXIST` | 13 | 示例通过 | 真实无障碍服务读取测试弹窗，命中目标按钮 |
| [获取控件信息](../卡片使用说明.md#card-GET_NODE_INFO) | `GET_NODE_INFO` | 26 | 调用返回 | 默认输入调用返回，未断言输出 |
| [获取子控件](../卡片使用说明.md#card-GET_NODE_CHILDREN) | `GET_NODE_CHILDREN` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [获取父控件](../卡片使用说明.md#card-GET_NODE_PARENT) | `GET_NODE_PARENT` | 2 | 异常 | 有效节点通过，无效节点抛异常。见 P1-3 |
| [获取所有窗口](../卡片使用说明.md#card-GET_WINDOWS) | `GET_WINDOWS` | 1 | 调用返回 | 默认输入调用返回，未断言输出 |
| [是有效控件?](../卡片使用说明.md#card-CHECK_NODE_VALID) | `CHECK_NODE_VALID` | 2 | 调用返回 | 默认输入调用返回，未断言输出 |
| [查找并点击](../卡片使用说明.md#card-TOUCH_NODE_FIND) | `TOUCH_NODE_FIND` | 8 | 示例通过 | 测试按钮收到点击回调 |

<a id="qa-node_operate"></a>

### 控件操作

在测试表单比较内容和点击计数，补测输入拒绝、长按、滚动到底及无焦点。

本组与点击组重复的动作列在[点击](#qa-click)中。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [输入框输入文本](../卡片使用说明.md#card-EDITTEXT_INPUT) | `EDITTEXT_INPUT` | 8 | 示例通过 | 测试输入框中读回替换文本 |
| [输入框粘贴](../卡片使用说明.md#card-EDITTEXT_PASTE) | `EDITTEXT_PASTE` | 5 | 仅建卡 | 待验业务结果 |
| [手动选择控件](../卡片使用说明.md#card-PICK_NODE) | `PICK_NODE` | 4 | 仅建卡 | 待验业务结果 |
| [滚动容器](../卡片使用说明.md#card-SCROLL_CONTAINER) | `SCROLL_CONTAINER` | 7 | 示例通过 | 虚拟屏测试目标收到手势 |
| [按 ViewId 取文本](../卡片使用说明.md#card-GET_VIEW_TEXT) | `GET_VIEW_TEXT` | 4 | 示例通过 | 真实无障碍服务读取测试弹窗，命中目标按钮 |
| [导出 UI 树](../卡片使用说明.md#card-EXPORT_UI_TREE) | `EXPORT_UI_TREE` | 3 | 示例通过 | 真实无障碍服务读取测试弹窗，命中目标按钮 |

<a id="qa-image"></a>

### 图片

补测无图、不同分辨率、旋转和缩放，保存使用独立相册并核验读取权限。

本组与点击组重复的动作列在[点击](#qa-click)中。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [获取屏幕界面](../卡片使用说明.md#card-GET_IMAGE) | `GET_IMAGE` | 7 | 示例通过 | 虚拟屏双横向截图、右侧区域找图和点击反馈 |
| [加载图片](../卡片使用说明.md#card-LOAD_IMAGE) | `LOAD_IMAGE` | 3 | 示例通过 | 64 像素样图加载、裁剪及缩放宽度断言 |
| [裁剪图片](../卡片使用说明.md#card-CROP_IMAGE) | `CROP_IMAGE` | 6 | 示例通过 | 64 像素样图加载、裁剪及缩放宽度断言 |
| [缩放图片](../卡片使用说明.md#card-RESIZE_IMAGE) | `RESIZE_IMAGE` | 5 | 示例通过 | 64 像素样图加载、裁剪及缩放宽度断言 |
| [保存图片](../卡片使用说明.md#card-SAVE_IMAGE) | `SAVE_IMAGE` | 5 | 仅建卡 | 待验业务结果 |
| [识别图片](../卡片使用说明.md#card-FIND_IMAGE) | `FIND_IMAGE` | 30 | 示例通过 | 虚拟屏双横向截图、右侧区域找图和点击反馈 |
| [识别所有匹配图片](../卡片使用说明.md#card-FIND_IMAGES) | `FIND_IMAGES` | 30 | 局部检查 | 七模式参数、底层匹配数量及上限 |
| [图片是否存在](../卡片使用说明.md#card-IS_IMAGE_EXIST) | `IS_IMAGE_EXIST` | 22 | 局部检查 | 七模式的匹配参数与预览一致 |
| [目标识别](../卡片使用说明.md#card-YOLO_DETECT) | `YOLO_DETECT` | 8 | 仅建卡 | 待验业务结果 |

<a id="qa-qrcode"></a>

### 二维码

补测中文、损坏码、旋转和空图，结果应清空且可重试。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [生成二维码](../卡片使用说明.md#card-CREATE_QRCODE) | `CREATE_QRCODE` | 5 | 示例通过 | 生成二维码，两条解析路径读回同一文本 |
| [解析二维码](../卡片使用说明.md#card-PARSE_QRCODE) | `PARSE_QRCODE` | 4 | 示例通过 | 生成二维码，两条解析路径读回同一文本 |

<a id="qa-color"></a>

### 颜色

比较阈值边界、图外坐标、密集同色和无匹配时的点击次数。

本组与点击组重复的动作列在[点击](#qa-click)中。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [获取颜色](../卡片使用说明.md#card-GET_COLOR) | `GET_COLOR` | 3 | 异常 | 图内取红色通过，越界时抛异常。见 P1-5 |
| [识别颜色](../卡片使用说明.md#card-FIND_COLORS) | `FIND_COLORS` | 10 | 示例通过 | 合成图红色色块命中，红绿点阵唯一匹配 |
| [多点找色](../卡片使用说明.md#card-FIND_MULTI_COLORS) | `FIND_MULTI_COLORS` | 10 | 示例通过 | 合成图红色色块命中，红绿点阵唯一匹配 |
| [颜色是否存在](../卡片使用说明.md#card-IS_COLOR_EXIST) | `IS_COLOR_EXIST` | 4 | 示例通过 | 合成图红色色块命中，红绿点阵唯一匹配 |
| [颜色比较](../卡片使用说明.md#card-COLOR_EQUAL) | `COLOR_EQUAL` | 5 | 调用返回 | 默认输入调用返回，未断言输出 |

<a id="qa-area"></a>

### 区域

核对零面积、相交边界、坐标反向、跨屏转换和手动取消。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [区域转数值](../卡片使用说明.md#card-AREA_TO_INT) | `AREA_TO_INT` | 5 | 调用返回 | 默认输入调用返回，未断言输出 |
| [数值转区域](../卡片使用说明.md#card-AREA_FROM_INT) | `AREA_FROM_INT` | 5 | 调用返回 | 默认输入调用返回，未断言输出 |
| [区域偏移](../卡片使用说明.md#card-AREA_OFFSET) | `AREA_OFFSET` | 3 | 示例通过 | 位置或矩形偏移值匹配 |
| [位置是否在区域里](../卡片使用说明.md#card-CHECK_AREA_CONTAIN_POS) | `CHECK_AREA_CONTAIN_POS` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [区域关系](../卡片使用说明.md#card-CHECK_AREA_RELATION) | `CHECK_AREA_RELATION` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [取区域交集](../卡片使用说明.md#card-GET_AREA_INTERSECTION) | `GET_AREA_INTERSECTION` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [取区域中心](../卡片使用说明.md#card-GET_AREA_CENTER) | `GET_AREA_CENTER` | 2 | 调用返回 | 默认输入调用返回，未断言输出 |
| [取区域随机位置](../卡片使用说明.md#card-GET_AREA_RANDOM) | `GET_AREA_RANDOM` | 2 | 调用返回 | 默认输入调用返回，未断言输出 |
| [手动选择区域](../卡片使用说明.md#card-PICK_AREA) | `PICK_AREA` | 4 | 仅建卡 | 待验业务结果 |
| [标记区域](../卡片使用说明.md#card-MARK_AREA) | `MARK_AREA` | 3 | 仅建卡 | 待验业务结果 |

<a id="qa-point"></a>

### 位置

核对负坐标、单点、多点、缩放以及手势总时长。

本组与点击组重复的动作列在[点击](#qa-click)中。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [数值转位置](../卡片使用说明.md#card-POINT_FROM_INT) | `POINT_FROM_INT` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [位置转数值](../卡片使用说明.md#card-POINT_TO_INT) | `POINT_TO_INT` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [位置偏移](../卡片使用说明.md#card-POINT_OFFSET) | `POINT_OFFSET` | 3 | 示例通过 | 位置或矩形偏移值匹配 |
| [位置转为手势](../卡片使用说明.md#card-POINT_TO_TOUCH) | `POINT_TO_TOUCH` | 4 | 调用返回 | 默认输入调用返回，未断言输出 |
| [位置列表转为手势](../卡片使用说明.md#card-POINTS_TO_TOUCH) | `POINTS_TO_TOUCH` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |

<a id="qa-list"></a>

### 列表

加测空列表、负索引、异构元素、逆序范围、遍历中删除和引用是否共享。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [新建列表](../卡片使用说明.md#card-LIST_MAKE) | `LIST_MAKE` | 3 | 示例通过 | 真假值、键或构造结果符合断言 |
| [遍历列表](../卡片使用说明.md#card-LIST_FOREACH) | `LIST_FOREACH` | 7 | 调用返回 | 默认输入调用返回，未断言输出 |
| [添加元素](../卡片使用说明.md#card-LIST_ADD) | `LIST_ADD` | 6 | 调用返回 | 默认输入调用返回，未断言输出 |
| [获取元素](../卡片使用说明.md#card-LIST_GET) | `LIST_GET` | 4 | 调用返回 | 默认输入调用返回，未断言输出 |
| [手动选择元素](../卡片使用说明.md#card-LIST_CHOICE) | `LIST_CHOICE` | 10 | 仅建卡 | 待验业务结果 |
| [设置元素](../卡片使用说明.md#card-LIST_SET) | `LIST_SET` | 6 | 调用返回 | 默认输入调用返回，未断言输出 |
| [列表长度](../卡片使用说明.md#card-LIST_SIZE) | `LIST_SIZE` | 2 | 调用返回 | 默认输入调用返回，未断言输出 |
| [列表是否为空](../卡片使用说明.md#card-LIST_IS_EMPTY) | `LIST_IS_EMPTY` | 2 | 调用返回 | 默认输入调用返回，未断言输出 |
| [是否包含元素](../卡片使用说明.md#card-LIST_CONTAIN) | `LIST_CONTAIN` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [移除索引元素](../卡片使用说明.md#card-LIST_REMOVE) | `LIST_REMOVE` | 6 | 调用返回 | 默认输入调用返回，未断言输出 |
| [移除元素对象](../卡片使用说明.md#card-LIST_REMOVE_OBJECT) | `LIST_REMOVE_OBJECT` | 5 | 调用返回 | 默认输入调用返回，未断言输出 |
| [列表拼接](../卡片使用说明.md#card-LIST_APPEND) | `LIST_APPEND` | 6 | 调用返回 | 默认输入调用返回，未断言输出 |
| [清空列表](../卡片使用说明.md#card-LIST_CLEAR) | `LIST_CLEAR` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [元素索引](../卡片使用说明.md#card-LIST_INDEX_OF) | `LIST_INDEX_OF` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [获取子列表](../卡片使用说明.md#card-LIST_SUBLIST) | `LIST_SUBLIST` | 4 | 异常 | 空列表抛异常，非空倒序范围通过。见 P1-2 |
| [列表排序](../卡片使用说明.md#card-LIST_SORT) | `LIST_SORT` | 7 | 调用返回 | 默认输入调用返回，未断言输出 |
| [列表翻转](../卡片使用说明.md#card-LIST_REVERSE) | `LIST_REVERSE` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |

<a id="qa-map"></a>

### 字典

加测重复键、缺失键、混合类型、遍历中修改和返回集合的独立性。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [新建字典](../卡片使用说明.md#card-MAP_MAKE) | `MAP_MAKE` | 4 | 示例通过 | 真假值、键或构造结果符合断言 |
| [遍历字典](../卡片使用说明.md#card-MAP_FOREACH) | `MAP_FOREACH` | 7 | 调用返回 | 默认输入调用返回，未断言输出 |
| [获取值](../卡片使用说明.md#card-MAP_GET) | `MAP_GET` | 4 | 调用返回 | 默认输入调用返回，未断言输出 |
| [字典长度](../卡片使用说明.md#card-MAP_SIZE) | `MAP_SIZE` | 2 | 调用返回 | 默认输入调用返回，未断言输出 |
| [字典是否为空](../卡片使用说明.md#card-MAP_IS_EMPTY) | `MAP_IS_EMPTY` | 2 | 调用返回 | 默认输入调用返回，未断言输出 |
| [字典是否包含键](../卡片使用说明.md#card-MAP_CONTAIN_KEY) | `MAP_CONTAIN_KEY` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [字典是否包含值](../卡片使用说明.md#card-MAP_CONTAIN_VALUE) | `MAP_CONTAIN_VALUE` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [添加或替换值](../卡片使用说明.md#card-MAP_SET) | `MAP_SET` | 6 | 调用返回 | 默认输入调用返回，未断言输出 |
| [移除键值对](../卡片使用说明.md#card-MAP_REMOVE) | `MAP_REMOVE` | 5 | 调用返回 | 默认输入调用返回，未断言输出 |
| [字典拼接](../卡片使用说明.md#card-MAP_APPEND) | `MAP_APPEND` | 6 | 调用返回 | 默认输入调用返回，未断言输出 |
| [清空字典](../卡片使用说明.md#card-MAP_CLEAR) | `MAP_CLEAR` | 3 | 调用返回 | 默认输入调用返回，未断言输出 |
| [获取所有键](../卡片使用说明.md#card-MAP_KEYS) | `MAP_KEYS` | 2 | 调用返回 | 默认输入调用返回，未断言输出 |
| [获取所有值](../卡片使用说明.md#card-MAP_VALUES) | `MAP_VALUES` | 2 | 调用返回 | 默认输入调用返回，未断言输出 |

<a id="qa-file"></a>

### 文件

覆盖路径无权访问、同名冲突、空文件、行号越界、解压与写入失败反馈。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [读取文件](../卡片使用说明.md#card-READ_FILE) | `READ_FILE` | 2 | 示例通过 | 缓存文件写入、存在、回读、删除 |
| [写入文件](../卡片使用说明.md#card-WRITE_FILE) | `WRITE_FILE` | 5 | 示例通过 | 缓存文件写入、存在、回读、删除 |
| [文件是否存在](../卡片使用说明.md#card-FILE_EXISTS) | `FILE_EXISTS` | 2 | 示例通过 | 缓存文件写入、存在、回读、删除 |
| [删除文件](../卡片使用说明.md#card-DELETE_FILE) | `DELETE_FILE` | 3 | 示例通过 | 缓存文件写入、存在、回读、删除 |
| [列出目录](../卡片使用说明.md#card-LIST_DIR) | `LIST_DIR` | 2 | 示例通过 | 独立缓存目录核验行内容、文件计数、复制及压缩包内容 |
| [复制文件](../卡片使用说明.md#card-COPY_FILE) | `COPY_FILE` | 4 | 示例通过 | 独立缓存目录核验行内容、文件计数、复制及压缩包内容 |
| [读取一行](../卡片使用说明.md#card-READ_FILE_LINE) | `READ_FILE_LINE` | 3 | 示例通过 | 独立缓存目录核验行内容、文件计数、复制及压缩包内容 |
| [读取所有行](../卡片使用说明.md#card-READ_ALL_FILE_LINES) | `READ_ALL_FILE_LINES` | 2 | 示例通过 | 独立缓存目录核验行内容、文件计数、复制及压缩包内容 |
| [编辑行](../卡片使用说明.md#card-WRITE_FILE_LINE) | `WRITE_FILE_LINE` | 6 | 示例通过 | 独立缓存目录核验行内容、文件计数、复制及压缩包内容 |
| [创建](../卡片使用说明.md#card-CREATE_FILE) | `CREATE_FILE` | 4 | 示例通过 | 独立缓存目录核验行内容、文件计数、复制及压缩包内容 |
| [压缩包](../卡片使用说明.md#card-ZIP_ARCHIVE) | `ZIP_ARCHIVE` | 8 | 示例通过 | 独立缓存目录核验行内容、文件计数、复制及压缩包内容 |

<a id="qa-thread"></a>

### 线程

补测并发竞争、取消时清理句柄、等待超时、重入锁和分支上限。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [加锁](../卡片使用说明.md#card-MUTEX_LOCK) | `MUTEX_LOCK` | 6 | 示例通过 | 持锁和解锁状态、同名计数器两次累加到 2 |
| [解锁](../卡片使用说明.md#card-MUTEX_UNLOCK) | `MUTEX_UNLOCK` | 3 | 示例通过 | 持锁和解锁状态、同名计数器两次累加到 2 |
| [原子累加](../卡片使用说明.md#card-ATOMIC_ADD) | `ATOMIC_ADD` | 5 | 示例通过 | 持锁和解锁状态、同名计数器两次累加到 2 |
| [异步执行](../卡片使用说明.md#card-ASYNC) | `ASYNC` | 4 | 示例通过 | 延时子分支返回句柄，等待未超时，另一次取消返回成功 |
| [等待完成](../卡片使用说明.md#card-AWAIT_ASYNC) | `AWAIT_ASYNC` | 5 | 示例通过 | 延时子分支返回句柄，等待未超时，另一次取消返回成功 |
| [取消子任务](../卡片使用说明.md#card-CANCEL_ASYNC) | `CANCEL_ASYNC` | 4 | 示例通过 | 延时子分支返回句柄，等待未超时，另一次取消返回成功 |

<a id="qa-special"></a>

### 任务与变量入口

核对变量类型切换、全局和局部同名、持久化，以及子任务参数变更后的针脚同步。

| 卡片 | 类型 | 针脚 | 结论 | 实测范围或待验项 |
|---|---|---:|---|---|
| [执行任务](../卡片使用说明.md#card-EXECUTE_TASK) | `EXECUTE_TASK` | 1 | 示例通过 | 无参子任务执行后，父任务脚本返回 back |
| [获取变量](../卡片使用说明.md#card-GET_VARIABLE) | `GET_VARIABLE` | 1 | 示例通过 | 内存文本变量写入、双模式覆盖、连线读回 |
| [设置变量](../卡片使用说明.md#card-SET_VARIABLE) | `SET_VARIABLE` | 4 | 示例通过 | 内存文本变量写入、双模式覆盖、连线读回 |
| [获取或设置变量](../卡片使用说明.md#card-GET_OR_SET_VARIABLE) | `GET_OR_SET_VARIABLE` | 6 | 示例通过 | 内存文本变量写入、双模式覆盖、连线读回 |

<a id="ui"></a>

## 界面入口与设置清单

按清单、导航图、菜单、设置布局和工具列表交叉核对。主界面通过启动创建，其余 155 个布局分别以竖屏、横屏资源配置和应用实际主题加载，共 310 次成功，含 12 份横屏专用布局。仅验证构造，不涵盖实际旋转、布局遮挡、每个按钮的回调或选项持久化。

| 入口 | 标题或操作 | 检查范围 |
|---|---|---|
| [设置主页](../../app/src/main/res/layout/view_setting.xml) | 设置、功能启用、前台服务、忽略电量限制、启动与恢复、自动重启无障碍、开机自启、自动备份、清理缓存、卡片展开状态、卡片间距、小窗优化、深色模式、动态颜色、隐藏后台、显示点按操作反馈、指针位置 | 真机切入，未逐项改值 |
| [权限](../../app/src/main/res/layout/view_setting_permission_block.xml) | 超级用户、通知来源、隐私通知、应用列表权限、文件访问权限、精确定时、蓝牙监听、精确定位 | 布局和策略单测，未逐项授权 |
| [运行设置](../../app/src/main/res/layout/view_setting_task_block.xml) | 手动执行、音量按键关闭任务、运行反馈、任务运行提示、手势轨迹、目标标记、手势节奏、并行分支上限、任务日志、任务详细日志、任务日志重置、虚拟屏、云端 LLM | 布局和部分任务测试 |
| [手动执行设置](../../app/src/main/res/layout/view_setting_play_view.xml) | 手动执行、暂停/停止、长按跳转到任务、重置位置、隐藏悬浮窗、截屏时隐藏悬浮窗、执行时隐藏、未使用时淡化、淡化透明度、悬浮窗贴边距离、悬浮窗展开宽度、集合按键高度、悬浮窗收起宽度、独立按键大小 | 真机打开，未逐项保存 |
| [虚拟屏设置](../../app/src/main/res/layout/activity_display_setting.xml) | 虚拟屏设置、默认运行屏幕、建屏参数、屏幕生命周期、保留分钟数、虚拟屏状态、离开应用后自动移回虚拟屏、移回前等待、目标应用进入小窗后自动移回、小窗移回前等待、主屏占用超时、Root/Shizuku 状态、虚拟屏能力、刷新状态、虚拟屏实时预览、预览点击穿透、录制虚拟屏（JPEG 序列）、虚拟屏悬浮窗（实验）、flags 兼容模式、恢复默认 flags、本次建屏 flags、释放所有虚拟屏、挂机保活、活性触摸间隔（分钟）、加入电池优化白名单、兼容性自检、导出诊断日志 | 实测建屏和接管等路径，未遍历全部组合 |
| [蓝图菜单](../../app/src/main/res/layout/popup_blueprint_menu.xml) | 适应整图、任务日志、任务截图、任务代码、卡片代码、运行屏幕、建屏参数、屏生命周期、记录日志细节、辅助工具 | 布局、整理和代码路径 |
| [任务菜单](../../app/src/main/res/layout/popup_task_menu.xml) | 导入任务、创建桌面快捷方式 | 仅布局 |
| [设置菜单](../../app/src/main/res/layout/popup_setting_menu.xml) | 卡片说明、视频教程、设置自动开启录屏、设置允许受限设置、日志 | 仅布局 |
| 工具 | 屏幕录制、模型管理、已安装插件、应用与界面、控件选择、颜色选择、运行日志 | 主页和两项管理页已打开。其余结合上方功能表判断。 |
| 任务列表 | 新建、搜索、清空、标签、全选、移动、删除、导出、复制、编辑、运行 | 测试分批加载、进入蓝图。未批量修改存量任务。 |
| 蓝图栏 | 返回、跳回、撤销、重做、搜索、运行、保存、辅助工具、更多、编辑、加卡、整理、粘贴、保存组、转换、锁定、复制、删除、缩放、方向盘、缓存针脚 | 部分手势、操作和布局。未逐个验证所有宽度档。 |
| 其他输入和弹窗 | 全屏编辑、数字输入、应用与界面、图标、权限与兼容性自检、手柄、云端模型、OCR 参数、条件列表、脚本、任务/卡片代码、导入导出、任务截图、日志 | 构造检查。选项、取消、权限回跳和输入法遮挡需逐项验证。 |
| 系统入口 | 磁贴（应用信息、日志、控件、任务）、组件、快捷方式、Tasker、文件打开与分享、启动广播 | 核对 AndroidManifest，未注册新外部集成。 |

<a id="tests"></a>

## 测试证据与复测约束

- Debug 应用、Android 测试包和文档校验通过。强制重跑 JVM 单测，61 个测试类共 396 项，失败、错误、跳过均为 0。
- 仓库设备用例共 80 项。排除会覆盖用户剪贴板的写入用例，首轮 79 项中 71 项报告成功、5 项失败、3 项条件跳过。首轮成功数含两个未开参数而提前返回的基准，之后已带参数实跑。
- 5 项连线用例隔离重跑成功。3 个跳过项分别在指定测试应用、启动预览参数及原有无障碍服务就绪后补跑成功。已运行的 79 项均有通过记录，尚无同一轮全部通过的记录。
- 额外检查使用临时 Android 插桩。逐卡复制、比较针脚数、方向、值类和子类型，检查已注册控件构造器，启用延迟控件并测量。覆盖 241 份实例共 1371 个针脚。3 个变量动作传入内存文本变量，未将无参构造豁免当作通过。
- 批量探测独立记录每张卡的异常并继续。104 种默认或指定参数调用包含 4 种直接报错，另做连线、有效值和边界复测。按逐项结果归类，未用插桩外层的退出码推断业务正确。
- 真实设备上的文件测试限于测试缓存，网络样例限于本机回环，输入与点击目标为专用测试界面。没有把测试中用到的系统能力自动计入同名卡片。临时插桩已移出源码，设备已换回常规测试包。报告只描述这一版本和这一台设备。

### 仓库真机用例分布

| 测试类 | 首轮成功 | 首轮失败 | 条件跳过 | 说明 |
|---|---:|---:|---:|---|
| [ActionInfoContractTest](../../app/src/androidTest/java/top/bogey/touch_tool/bean/action/ActionInfoContractTest.java) | 3 | 0 | 0 | 本轮通过 |
| [AllCardsMountDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/bean/action/AllCardsMountDeviceTest.java) | 1 | 0 | 0 | 无参卡 238 种，变量另测 |
| [BlueprintArrangeDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/ui/blueprint/BlueprintArrangeDeviceTest.java) | 2 | 0 | 0 | 本轮通过 |
| [BlueprintRunButtonDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/ui/blueprint/BlueprintRunButtonDeviceTest.java) | 1 | 0 | 0 | 本轮通过 |
| [BlueprintThemeDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/ui/blueprint/BlueprintThemeDeviceTest.java) | 3 | 0 | 0 | 本轮通过 |
| [BlueprintZoomDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/ui/blueprint/BlueprintZoomDeviceTest.java) | 4 | 0 | 0 | 本轮通过 |
| [CardSmokeDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/bean/action/CardSmokeDeviceTest.java) | 6 | 0 | 0 | 本轮通过 |
| [CardSmokeIoDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/bean/action/CardSmokeIoDeviceTest.java) | 3 | 0 | 0 | 另 1 项写剪贴板未运行 |
| [ColorPickerPreviewDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/ui/blueprint/picker/ColorPickerPreviewDeviceTest.java) | 1 | 0 | 0 | 本轮通过 |
| [DisplayContractTest](../../app/src/androidTest/java/top/bogey/touch_tool/service/display/DisplayContractTest.java) | 16 | 0 | 2 | 补测应用移动、预览穿透 |
| [IconButtonCenterDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/ui/blueprint/IconButtonCenterDeviceTest.java) | 1 | 0 | 0 | 本轮通过 |
| [ImageMatchModesDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/bean/action/image/ImageMatchModesDeviceTest.java) | 6 | 0 | 0 | 本轮通过 |
| [ImagePickerPreviewDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/ui/blueprint/picker/ImagePickerPreviewDeviceTest.java) | 4 | 0 | 1 | 补测测试层点击 |
| [NodeFilterPinDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/ui/blueprint/NodeFilterPinDeviceTest.java) | 2 | 0 | 0 | 本轮通过 |
| [PinGalleryDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/ui/blueprint/PinGalleryDeviceTest.java) | 1 | 0 | 0 | 本轮通过 |
| [PinLinkGestureDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/ui/blueprint/PinLinkGestureDeviceTest.java) | 0 | 5 | 0 | 独立复跑 5 项通过 |
| [PinSelectPopupDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/ui/blueprint/PinSelectPopupDeviceTest.java) | 1 | 0 | 0 | 本轮通过 |
| [SafeStaggeredGridLayoutManagerDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/utils/ui/SafeStaggeredGridLayoutManagerDeviceTest.java) | 3 | 0 | 0 | 本轮通过 |
| [ScriptActionDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/bean/action/logic/ScriptActionDeviceTest.java) | 3 | 0 | 0 | 本轮通过 |
| [ScriptLinkDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/bean/action/logic/ScriptLinkDeviceTest.java) | 2 | 0 | 0 | 本轮通过 |
| [TaskListLoadingDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/ui/task/TaskListLoadingDeviceTest.java) | 1 | 0 | 0 | 本轮通过 |
| [VisionMatchDeviceTest](../../app/src/androidTest/java/top/bogey/touch_tool/utils/VisionMatchDeviceTest.java) | 7 | 0 | 0 | 两项基准补跑 9 轮计时 |

### 建议验收顺序

1. 把上面 5 组边界各写成独立失败断言，核对异常消失、后续分支能继续和输出不残留。循环用计数器保护，避免测试本身挂死。
2. 在隔离的系统用户或专用测试机上复跑整套测试，加入服务冷启动、反复退出重进、旋转和权限回收。分别统计失败、跳过及未配置的基准。
3. 优先给 56 种仅建卡的动作补真实业务用例，再为 70 种只检查调用返回的动作加输出断言。外部服务、通知回复、用户数据和设备设置使用测试账号、测试素材和可恢复的设备状态。
