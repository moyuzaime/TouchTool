# AutoJs6 → TouchTool 移植方案

> **版本 v2（2026-12-01 整理）**，取代初版《AutoJs6 移植落地方案》与《AutoJs6 移植遗留条目与完善方案》：三者已合并为本文——
> 条目定义、实施现状、遗留项与排期各只有一处事实来源。
> **依据**：AutoJs6 master(MPL-2.0) 源码逐块分析 + 本仓库源码盘点。来源路径均为相对 AutoJs6 根目录。
> **维护规则**：见 §8.3；条目状态变更只改 §3 表与 §5，实施细节写 `CHANGES.zh.md`。

## 目录

1. [摘要与现状](#1-摘要与现状)
2. [总体原则与约束](#2-总体原则与约束)
3. [条目总表（单一事实源）](#3-条目总表单一事实源)
4. [已落地条目的偏差清单](#4-已落地条目的偏差清单)
5. [补强与 P3 落地](#5-补强与-p3-落地)
6. [决策记录](#6-决策记录)
7. [风险、验收与待验证清单](#7-风险验收与待验证清单)
8. [附录](#8-附录)

---

## 1. 摘要与现状

### 1.1 结论

可移植性分析给出的 40 项里，**38 项全部落地**（P0–P2 的 31 项 + P3 的 5 项 + 未排期的 A8/C8），**2 项明确不做**（C12、C13）。§5.1 的 10 项补强（G1、G4–G9、G11–G13）已全部补齐，3 项判定不补（G2/G3/G10）；**方案已无未完成条目**，剩余工作仅真机验证（§7.3）与文档基线的日常维护。

### 1.2 关键指标

| 指标 | 值 |
|---|---|
| 条目总数 | 40（A 类 12 / B 类 15 / C 类 13；B1 在表中拆为 B1a、B1b 两行，故表格 41 行） |
| 已落地 | 38（全部满足统一验收口径，实现见 `CHANGES.zh.md` 1–127） |
| 待立项 | 0 |
| 不做 | 2（C12、C13） |
| JVM 单测 | 113 项 / 16 个测试类（另有 1 个无 @Test 的辅助类） |
| 新增依赖 | `net.lingala.zip4j:2.11.5`、`com.google.mlkit:barcode-scanning:17.3.0`、`junit:4.13.2`(test)、`androidx.test:runner/ext:junit`(androidTest)、rhino-1.7.15.jar（vendored，`implementation(files(...))` 全量进 dex） |
| APK（debug，arm64-v8a） | ≈33.8 MB（初版口径 ≈25 MB；Rhino 全量 jar 约 1.4MB 直接进 dex，增量已确定 ≤1.5MB） |
| 工作量口径 | 已落地部分按原估算累计 ≈100–130 人日（含 §5.1 补强与 §5.2 五个 P3 立项） |
| 提交 | Phase 1、Phase 2、Phase 3+4、A8 补做、方案整理、补强+P3 落地、卡片说明更新（已推送 fork/test） |

### 1.3 本版相对初版的整理

| 整理动作 | 说明 |
|---|---|
| 合并四处重复表格 | 初版的「优先级总表 / A·B·C 类定义 / 分期计划 / 实施进度」互相复述，现合并为 §3 总表 + §4 偏差清单 + §5 未完成项 |
| 状态单一化 | 每条目一个状态（已落地 / 部分 / 待立项 / 不做），不再按 Phase 各挂一张状态表 |
| 冲突修正 | A5 针脚语义、A8 默认值、A10 依赖、B4/B5/B10/B13 形态、B15 布局文件名、C1 工作量口径——见 §4 与 §6 |
| 合并遗留文档 | 《遗留条目与完善方案》全文并入 §5（实现方式 / 验收 / 排期），原文件删除 |
| 合并实施备注 | 初版「实施备注」并入 §6「决策记录」，按主题而非按 Phase 组织 |
| 合并风险与验证 | 初版「风险清单」+ 各 Phase「待验证项」合并为 §7 |
| 已实现条目不复述步骤 | 38 项的落地细节以代码与 `CHANGES.zh.md` 为准；本文只保留「与方案的偏差」（§4），避免文档与代码双写 |

---

## 2. 总体原则与约束

### 2.1 硬约束

| 约束 | 内容 |
|---|---|
| 语言 | 纯 Java 21。AutoJs6 新代码为 Kotlin，移植一律按项目既有写法**重译为 Java**，不引入 Kotlin Gradle 插件；少数 Java 遗留类（`Sensors.java`、`EventEmitter.java`）可近乎照抄 |
| 架构 | 动作卡 + 针脚蓝图式。新能力落为**独立动作卡 / 独立工具类**，不修改 `Action`/`TaskRunnable` 共享基类；工具类放 `utils/`，服务类放 `service/` |
| native | 保持现有 JNI OpenCV 路线（`app/src/main/cpp/native-lib.cpp`），**不引入 org.opencv Java 绑定 AAR**；算法改动落在 C++ 侧 |
| SDK | minSdk 24 不变；新平台 API 按 `Build.VERSION` 分级（如无障碍截图限频重试仅 API 30+） |
| 分组 | 新卡优先归入现有 `ActionGroupType`；必须新增时，枚举声明顺序与 `R.array.action_group` 逐位同步 |
| 许可 | AutoJs6 为 MPL-2.0，与 GPL-3.0 兼容。搬入代码保留 MPL 文件头声明（注明来源与修改），`CHANGES.zh.md` 记来源 |
| 兼容 | 针脚语义升级一律「**新默认 = 旧行为**」，旧任务 JSON 加载不破坏（§6-4） |
| 验证 | 手势/截图/无障碍/布局观感无法靠构建验证，每项列真机验证点（汇总见 §7.3） |

### 2.2 关键落点锚点

| 能力域 | 主要落点 |
|---|---|
| 网络 | `utils/HttpUtil`、`bean/action/network/HttpRequestAction`、`service/HttpServerService`、`service/McpEndpoint` |
| 截图/手势 | `service/MainAccessibilityService`（`tryGetScreenShot`/`runGesture`）、`service/capture/CaptureService` |
| shell | `service/super_user/shell/CommandShellSession`、`shell/{ShellStream,ProcessShellStream}`、`service/super_user/{SuperUser,ISuperUser}` |
| 找图/找色 | `cpp/native-lib.cpp`、`utils/DisplayUtil`、`utils/ImageMatchUtil`、`utils/ColorDistanceUtil`、`utils/image/ColorPatternUtil`、`bean/action/image/*` |
| OCR/模型 | `bean/save/model/{OcrModel,OcrModelConfig,ModelSaver}`、`ui/.../OcrParamsDialog` |
| 节点 | `bean/other/NodeInfo`、`utils/tree/{NodeFilter,NodeFilters,NodeSearchUtil,ScrollerUtil}`、`bean/action/node/*`、`service/MainAccessibilityService` |
| 事件/连接 | `utils/event/{EventEmitter,EventBus}`、`utils/WebSocketUtil`、`utils/sensor/SensorWaitManager` |
| 服务自愈 | `service/A11yServiceController`、`MainAccessibilityService.onUnbind` |
| 设置 | `bean/save/setting/{SettingKeys,SettingSaver}`、MMKV、`res/layout{,-land}/view_setting.xml` |
| 动作注册 | `bean/action/{ActionType,ActionInfo,ActionMap}`、`res/values/{string_array,task_strings}.xml` |
| 生态入口 | `utils/ShortcutUtil`、`ui/shortcut/*`、`service/TaskerPluginReceiver`、`ui/touch.../task_manager/*` |
| 任务运行 | `service/TaskRunnable`、`service/MainAccessibilityService.runTask`、`service/TaskInfoSummary` |

---

## 3. 条目总表（单一事实源）

**状态定义**：`已落地` = 按方案实现并通过构建/JVM 单测（真机项见 §7.3）；`部分` = 主体可用但有明确缺口（缺口见 §5.1）；`待立项` = 未动工；`不做` = 明确不做。

路径前缀统一省略 `app/src/main/java/top/bogey/touch_tool/`；native 为 `app/src/main/cpp/`。
编号沿用初版；其中 B1（shell 能力）在初版就分 a/b 两半，表中按两行列出，统计条目时按一项算。

### 3.1 A 类：可直接移植（12 项）

| # | 条目 | 原优先级 | 状态 | 落点 / 缺口 | 验证 |
|---|---|---|---|---|---|
| A1 | HTTP 文件上传/下载 | P0 | 已落地 | `utils/HttpUtil`（>1MB 自动落盘）、`network/HttpRequestAction` | 待真机 |
| A2 | zip 压缩/解压 | P0 | 已落地 | `utils/ZipUtil`、`file/ZipArchiveAction`（zip4j） | 待真机 |
| A3 | 通用加解密 | P1 | 已落地 | `utils/CryptoUtil`、`string/CryptoAction`（新建卡） | 待真机 |
| A4 | 找图健壮性补丁 | P0 | 已落地 | `cpp/native-lib.cpp`（平坦退化/NaN 清洗/alpha mask/通道对齐）、`utils/ImageMatchUtil` | 待真机 |
| A5 | 多尺度模板搜索 | P0 | 已落地（部分） | `DisplayUtil` 多尺度、找图卡「多尺度搜索」；缺口 G2：未改 `缩放加速` 语义（§6-4） | 待真机 |
| A6 | 截图限频重试 | P0 | 已落地 | `MainAccessibilityService.tryGetScreenShot`（50ms / 3s 预算） | 待真机 |
| A7 | viewId 查找快路径 | P1 | 已落地（部分） | `NodeSearchUtil.searchByViewId`；缺口 G3：无 fastPathLedger | 待真机 |
| A8 | 颜色距离算法集 | 未排期 | 已落地 | `utils/ColorDistanceUtil`（7 算法）、`ColorEqualAction` 距离针脚 | JVM 9 项 |
| A9 | MLKit 条码识别 | P1 | 已落地 | `utils/BarcodeUtil`、`image/ParseBarcodeAction` | 待真机 |
| A10 | greenrobot EventBus | P1 | 已落地 | `utils/event/*`、`EVENT_TASK_STARTED/FINISHED` 发射、WebSocket/自愈订阅迁移（G4） | JVM 17 项 |
| A11 | 文档生成校验流水线 | P2 | 已落地 | `tools/docs/docgen.py`（`--generate` + 生成一致性）、`doc_data.json`、模板 | 已验 |
| A12 | vendored jar 裁剪 | P2 | 已落地 | `app/build.gradle.kts` `registerSlimJar`（`slimRhino` 任务保留为基础设施，当前 Rhino 走全量 `implementation`） | 已验 |

### 3.2 B 类：适配后移植（15 项）

| # | 条目 | 原优先级 | 状态 | 落点 / 缺口 | 验证 |
|---|---|---|---|---|---|
| B1a | shell 超时 + 杀树 | P0 | 已落地 | `CommandShellSession`、`utils/ProcessTreeUtil`、`ExecuteShellAction` 超时针脚 | 待真机 |
| B1b | shell 流式输出 | P1 | 已落地 | `shell/{ShellStream,ProcessShellStream}`、`IStreamCallback.aidl`、Shizuku 三方法 | 待真机 |
| B2 | WebSocket 四张卡 | P1 | 已落地 | `utils/WebSocketUtil`、`network/WebSocket{Connect,Send,Receive,Close}Action` | 待真机 |
| B3 | 传感器等待卡 | P1 | 已落地 | `utils/sensor/SensorWaitManager`（事件上总线）、`system/SensorWatchAction` | 待真机 |
| B4 | 组合条件选择器 | P1 | 已落地 | `utils/tree/{NodeFilter,NodeFilters,NodeSearchUtil}`、`FindNodeAction` `TYPE_COMBO` + 条件列表针脚（G7） | 待真机 |
| B5 | 阻塞式节点等待 | P1 | 已落地 | `logic/WaitNodeAction`（出现/消失/稳定）+ 事件驱动 EventWaiter（G8） | 待真机 |
| B6 | 通用事件总线 | P1 | 已落地 | `utils/event/{EventEmitter,EventBus}` | JVM 17 项 |
| B7 | 容器滚动/滚动搜索 | P1 | 已落地 | `utils/tree/ScrollerUtil`、`node/ScrollContainerAction`、`FindNodeAction`「先滚动查找」 | 待真机 |
| B8 | 命中校验与刷新 | P1 | 已落地 | `NodeInfo.isStale/materializedChildren`、`NodeSearchUtil.findFirstVerified` | 待真机 |
| B9 | 服务自愈控制器 | P1 | 已落地 | `service/A11yServiceController`、`onUnbind` 自愈、`AppUtil.restartAccessibilityService` | 真机已验（绑定/列表干净） |
| B10 | 金字塔模板匹配 | P1 | 已落地 | `cpp` `pyramidMatch`、`DisplayUtil.match*Pyramid`、金字塔层数档位（G9） | 待真机 |
| B11 | 多点找色 | P1 | 已落地 | `cpp` `nativeFindMultiColors`、`image/FindMultiColorsAction`、`ColorPatternUtil` | JVM 6 项 / 待真机 |
| B12 | Tasker/Locale 插件 | P2 | 已落地（部分） | `service/TaskerPluginReceiver`、`ui/shortcut/TaskerPluginEditActivity`；缺口 G10：无 SDK、无条件能力 | 待真机 |
| B13 | MCP 端点 | P2 | 已落地 | `service/McpEndpoint`（waitMs/resultVariable 结果回传，G11）、`utils/mcp/McpToolRegistry` | JVM 9 项 / 待真机 |
| B14 | 动态快捷方式 | P2 | 已落地 | `utils/ShortcutUtil`、`ui/shortcut/*`、任务页菜单 | 待真机 |
| B15 | 设置键注册表 | P2 | 已落地 | `SettingKeys`（64 键 SettingDef）、`SettingSaver` 全 def 构造、`SettingGuardTest`（G12） | JVM 5 项 |

### 3.3 C 类：借鉴思路（13 项）

| # | 条目 | 原优先级 | 状态 | 落点 / 缺口 | 验证 |
|---|---|---|---|---|---|
| C1 | 契约一致性测试 | P2 | 已落地 | `ActionContractTest`（构造器/类型注册/分组唯一）+ 真机 `ActionInfoContractTest`（G13） | JVM 4 项 / 真机 2 项已验 |
| C2 | Rhino 脚本卡 | P3 | 已落地 | `utils/script/ScriptEngineHost`（解释模式 + ES6 + 指令/时间/停止三上限 + 白名单）、`script/api/ScriptApi`、`logic/ScriptAction`、`ui/blueprint/selecter/select_script/ScriptEditDialog`（全屏编辑器 + 只读试运行）；对照分析见 `docs/AutoJs6脚本执行能力移植与JS卡片设计.md` | JVM 12 项 / 真机 16 项（执行契约 + 整链路注入 + 逻辑/IO 冒烟 + 232 卡建卡）通过 |
| C3 | 宿主能力限额 | P2 | 已落地 | `McpEndpoint`（并发 4 / 120 次每分 / 1MB / 错误码） | JVM 9 项 |
| C4 | OCR 参数面 | P2 | 已落地 | `OcrModelConfig`（det/boxScore/unclip）、`OcrParamsDialog`；独立配置页决定不做（§6-12） | 待真机 |
| C5 | STT 语音识别 | P3 | 已落地 | `system/SpeechRecognizeAction`（平台 SpeechRecognizer + RECORD_AUDIO 运行时权限） | 待真机 |
| C6 | 执行注册表 + 观察者 | P3 | 已落地 | `service/TaskExecutionRegistry`、`ITaskExeObserver`、停止入口迁移、悬浮窗刷新订阅 | JVM 7 项 / 待真机 |
| C7 | 定时调度 + cron | P3 | 已落地 | `service/ScheduleManager`、`utils/timing/{CronExpression,TimedTask}`、`start/CronTriggerAction` | JVM 13 项 / 待真机 |
| C8 | 加密任务包 | P3 | 已落地 | `utils/TaskPackageCipher`、导出开关、导入口令；等级=混淆级（§6-13） | JVM 6 项 / 待真机 |
| C9 | 事件去重/冷却 | P2 | 已落地 | `TaskInfoSummary`（电量/网络/通知 300ms 合并） | 待真机 |
| C10 | 输入结果校验 | P2 | 已落地 | `EditTextInputAction`「校验输入结果」针脚 | 待真机 |
| C11 | 智能主题决策机 | P3 | 已落地 | `utils/theme/ThemeScheduler`、`ui/setting/theme/ThemeSchedulerDialog`、两套布局同步 | 待真机 |
| C12 | 图像相似度/特征匹配 | 不做 | 不做 | §8.2 | — |
| C13 | RootAutomator sendevent | 不做 | 不做 | §8.2 | — |

---

## 4. 已落地条目的偏差清单

全部条目的实现细节、来源声明与逐条验收记录见 `CHANGES.zh.md`（条目 1–127）。这里只保留**与初版方案的差异**，以及差异带来的影响——§5.1 的缺口编号来源。

| # | 初版方案写的 | 实际落地 | 原因与影响 |
|---|---|---|---|
| G1 | 响应体 >1MB「走文件流」 | 已补齐：`HttpUtil.requestWithAutoSave` 先看 `Content-Length` 流式落盘、未声明边读边计数超阈值续写；未填保存路径自动落缓存目录（CHANGES 116） | 补强前由「保存到文件」针脚显式决定，忘填路径时大响应整块进内存 |
| G2 | 升级 `scalePin` 语义为模板缩放比例 | 有意保留：`缩放加速` 保持原类型与顺序，另加「多尺度搜索」多选针脚 | 翻转针脚类型会让旧任务按序恢复失败 → §6-4 |
| G3 | `fastPathLedger` 记录「某包查找不可信」 | 有意不补：只做精确 id 快路径，无不可信记录 | 快路径失败即退回全树，正确性不受影响 |
| G4 | 引入 `org.greenrobot:eventbus:3.3.1` | 已补齐：自研 `EventEmitter`/`EventBus` 发射 `EVENT_TASK_STARTED/FINISHED`，WebSocket 按 runId 订阅释放、MainActivity 订阅断开事件（CHANGES 113） | 少一个依赖且可 JVM 单测 |
| G5 | Jinja2 模板 + lang JSON + 生成 | 已补齐：`doc_data.json` + `string.Template` 模板 + `--generate`，`--check` 校验生成一致性（CHANGES 118） | 仓库没有 `lang` JSON 可对齐翻译，不引 Jinja2 |
| G6 | 传感器事件经总线分发 | 已补齐：`SensorWaitManager` 命中时发 `EVENT_SENSOR_CHANGED`，等待者保留直接置位快路径（CHANGES 114） | 功能等价；总线供多订阅者复用 |
| G7 | 条件列表针脚（`PinList<PinMap>`） | 已补齐：`PinNodeFilterList` + `PinWidgetNodeFilterList` + `NodeFilterListDialog` + `NodeFilters.fromType/fromList`（CHANGES 119）；NodePicker 与组合针脚无既有预填链路，未强行接入 | 固定针脚先行交付，列表针脚后补；`GsonUtil` 需为子类补 serializer 注册（子类不继承父类 serializer） |
| G8 | EventWaiter 有界信箱 + 谓词过滤 | 已补齐：`EventThrottle` 按类型节流 + `EventWaiter` 信箱/独立线程谓词/兜底采样，`WaitNodeAction` 全模式事件驱动（CHANGES 120） | 原轮询版响应延迟受间隔限制 |
| G9 | speed/精度档位映射金字塔层数 | 已补齐：保留布尔针脚，追加「金字塔层数」整数针脚（0–4），`resolvePyramidLevel` 解析（CHANGES 115） | 布尔先行，层数档位后补 |
| G10 | vendored Locale SDK | 有意不补：按协议自写常量，只实现动作（不做条件） | 避免一份第三方 SDK；条件类需求由触发器任务承担 |
| G11 | `tools/call` 触发并取结果 | 已补齐：`waitMs`/`resultVariable` + `structuredContent`，超时「仍在运行」、被停止「已停止」（CHANGES 121） | 结果经任务运行期回传通道 |
| G12 | 类型化声明表（分类/类型/默认值） | 已补齐：`SettingDef<T>` 为默认值单一事实源，64 键全部转 def，守卫测试反射 + 源码双校验（CHANGES 122） | 键名单一事实源先行，元数据后补；单测为此开启 `isReturnDefaultValues`（Point 默认值） |
| G13 | 遍历 `ActionInfo` 断言反射可解析 | 已补齐：`androidTest` 的 `ActionInfoContractTest` 真机实例化 + JSON 往返（CHANGES 117） | JVM 无 Resources 不能实例化，真机补测 |
| G14 | C1 估算 4–6 人日 | 实际约 1 人日（源码级契约） | 原估算按全量反射测试模块，实际按可落地子集 |
| G15 | B15 校验 `view_setting_land.xml` | 实际文件为 `res/layout-land/view_setting.xml` | 初版文件名笔误，守卫测试按真实路径校验 |

其余已落地条目与方案一致，不再复述：A2/A3/A4/A6/A9/A12、B1a/B1b/B2/B6/B7/B8/B9/B11/B14、C3/C4/C8/C9/C10。

---

## 5. 补强与 P3 落地

### 5.1 补强项（已全部完成）

> §4 的缺口清单中 G2/G3/G10 判定不补、G14/G15 已闭环，其余 G1、G4–G9、G11–G13 已按批次补齐，实现与验收细节见 CHANGES 条目 113–122；原批次排期不再生效。**已无剩余补强项。**

| 缺口 | 状态 | 落点（CHANGES 条目） |
|---|---|---|
| G1 A1 大响应自动落盘 | 已补 | 116 |
| G4 A10 任务生命周期事件与订阅迁移 | 已补 | 113 |
| G5 A11 模板生成（`--generate`） | 已补 | 118 |
| G6 B3 传感器事件上总线 | 已补 | 114 |
| G7 B4 条件列表针脚 | 已补 | 119 |
| G8 B5 事件驱动等待 | 已补 | 120 |
| G9 B10 金字塔层数档位 | 已补 | 115 |
| G11 B13 `tools/call` 结果回传 | 已补 | 121 |
| G12 B15 设置声明表元数据 | 已补 | 122 |
| G13 C1 真机实例化契约测试 | 已补 | 117 |

#### 不补的缺口

| 缺口 | 判定 | 理由 |
|---|---|---|
| G2 A5 针脚语义 | 有意保留现状 | 见 §6-4：翻转针脚类型会让旧任务按类顺序恢复失败；「多尺度搜索」已覆盖需求 |
| G3 A7 快路径不可信记录 | 暂不补 | 快路径未命中即退回全树，正确性无影响；只有极少数包会反复走慢路径，收益低于维护成本 |
| G10 B12 条件能力 | 不补 | B12 定位为「动作插件」，`QUERY_CONDITION` 固定回「不满足」；条件型需求应由触发器任务承担 |

### 5.2 P3 立项项（已全部落地）

> 初版即定为「价值大但成本/风险高，立项后单独排期」。本轮已全部落地，实现与验收细节见 CHANGES 条目 123–127；原排期不再生效。

| 项 | 状态 | 落点（CHANGES 条目） | 与方案的偏差 |
|---|---|---|---|
| C6 执行注册表 + 观察者 | 已落地 | 123 | 「单任务最长运行」按方案标注不做；不引入协程/线程池重构 |
| C2 Rhino 脚本卡 | 已落地 | 124 | rhino-1.7.15.jar vendored 到 `app/libs`（全量 `implementation` 进 dex，约 1.4MB；`slimRhino` 任务仅留为基础设施）；安全评审清单（白名单/无逃逸/双上限/不回显凭据）按方案实现并由 JVM 单测覆盖 |
| C5 STT 语音识别 | 已落地 | 125 | 运行时权限走 `BaseActivity.launcherRecordAudio`（新增，与既有 launcherBluetooth 同款）；不引 vosk |
| C7 定时调度抽象 + cron | 已落地 | 126 | cron 为五段式（无秒）；错过补一次以「上次触发早于 1 分钟前」为判定窗口，避免补执行后的重排连续补 |
| C11 智能主题决策机 | 已落地 | 127 | 设备状态策略取「省电模式 → 夜间」（监听 `ACTION_POWER_SAVE_MODE_CHANGED`）；时段切换复用 `ScheduleManager` |

**通用验收口径**（每项交付必须满足）：①`:app:assembleDebug` 通过；②可 JVM 测的部分补单测并通过；③`CHANGES.zh.md` 记一条并列出「待真机验证」；④§3 总表状态与落点更新；⑤不新增未立项的引擎依赖。

---

## 6. 决策记录

> 初版「实施备注」与各期偏差按主题合并到此处；编号在正文被引用（§6-N）。

| # | 决策 | 依据 / 影响 |
|---|---|---|
| 1 | 不引入 greenrobot EventBus，A10 能力由自研 `EventEmitter` 覆盖 | 少一个依赖、可 JVM 单测；任务生命周期事件与订阅迁移已补齐（G4，CHANGES 113） |
| 2 | 不引入 Locale 插件 SDK，按协议自写常量 | 避免 vendored 依赖与许可审阅；只做动作不做条件（G10） |
| 3 | 不引入 Jinja2，文档生成拟用 `string.Template` | 与现有「纯 Python 标准库」流水线一致（G5，CHANGES 118） |
| 4 | 针脚语义升级不翻转类型：A5 保留 `缩放加速`，另加「多尺度搜索」 | `reAddPins` 按类顺序恢复，改类型会让该针脚及后续同类针脚丢值（G2） |
| 5 | A3 走「新建 `CryptoAction`」而非增强「文本加密」 | 初版即允许二选一；不动既有卡避免旧任务行为变化 |
| 6 | B4 先用固定针脚（10 个）做 AND 组合，条件列表针脚后置 | 固定针脚无需新控件即可交付组合能力；列表针脚列入 §5.1-G7 |
| 7 | B5 先做轮询 + 内容指纹，事件驱动后置 | 无事件洪泛风险、实现简单；响应延迟受轮询间隔限制（G8） |
| 8 | B10 先用布尔开关（≤4 层），档位后置 | 布尔已覆盖「要精度/要速度」两档；细调列入 §5.1-G9 |
| 9 | B13 只实现 MCP 协议子集（initialize/notifications/ping/tools list+call），端点随 HTTP 服务器端口提供 | 无鉴权、内网自用；`waitMs`/`resultVariable` 结果回传已补齐（G11，CHANGES 121），`GET /mcp` 的 SSE 双向流仍不支持 |
| 10 | B15 只收敛键名，不做类型化元数据 | 键名单一事实源先行；`SettingDef<T>` 元数据已补齐（G12，CHANGES 122） |
| 11 | C1 不上 Robolectric，改源码 + 反射契约 | JVM 无 `Resources` 无法实例化 `ActionInfo`；真机实例化已补齐（G13，CHANGES 117） |
| 12 | C4 不做独立模型配置页 | 三参数已能在模型管理对话框编辑并落盘，独立页无增量价值 |
| 13 | C8 加密等级如实标注为「混淆级」 | AES-GCM + PBKDF2 只防随手改任务代码，不防有意破解 |
| 14 | 无障碍服务组件名固定为 `com.google.android.accessibility.selecttospeak.SelectToSpeakService` | 清单只声明该服务，`MainAccessibilityService` 是它的基类；写未声明组件不会生效（`A11yServiceController` 优先取启用列表里属于本应用的项） |
| 15 | C9 只对电量/网络/通知三类触发器去抖（300ms） | 这三类会成串上报；其余触发器每次事件都有意义，不去抖 |
| 16 | Tasker 接收器 `exported="true"` | Locale 协议要求任意宿主广播；风险是任何应用都能触发「用户显式配置过的手动任务」，如实记录（§7.4） |
| 17 | 不引 OpenCV Java 绑定、ONNX、Paddle Lite、YOLO NCNN | 与 JNI 路线冲突或引擎不在仓库（§8.2） |
| 18 | B1a 命令改 `sh -c '<cmd>' </dev/null &` 子 shell 执行 | 为拿到子进程 pid 以便超时杀树；命令里的 `export`/`cd` 不回写持久会话 |
| 19 | B1b 流式进程由应用/服务进程直接持有管道 | Android `Process` 无 `pid()`，root 通道靠子 shell 写 `$$` 到临时文件取 pid |

---

## 7. 风险、验收与待验证清单

### 7.1 仍然有效的风险

| 风险 | 应对 |
|---|---|
| MPL-2.0 合规 | 搬入文件保留 MPL 头声明 + 修改说明；`CHANGES.zh.md` 记来源；第三方库逐一确认许可 |
| Kotlin→Java 重译失真 | 只重译算法核心；Android-free 层优先做 JVM 单测再接入 |
| native 改动回归成本 | 两轮 native 已合入；后续 native 改动必须带完整真机回归清单（`-O3 -ffast-math` 下 NaN 行为与 JVM 有差异，以真机为准） |
| 监听型卡与任务生命周期 | 约定：任务停止/暂停时注销所有监听与连接（与 `AsyncAction` 取消语义一致）；传感器/WebSocket 已按此实现 |
| 新卡分组与枚举错位 | 优先归现有组；动 `ActionGroupType` 必须同步 `R.array.action_group`（`SettingGuardTest` 兜底） |
| 反射注册漏同步 | 新针脚类型必须 `PinInfo`/`PinWidget` 成对注册；动作四件套（枚举/`ActionInfo`/`ActionMap`/资源）由 `ActionContractTest` 兜底 |
| 真机不可构建验证 | 每项交付带「待真机验证」清单（§7.3 汇总） |
| 范围蔓延 | P0–P2 已收口；P3 一律先立项再动工（§5.2） |

### 7.2 统一验收口径

①`:app:assembleDebug` 通过；②可 JVM 测的部分补单测并通过；③`CHANGES.zh.md` 记一条并列出待真机项；④§3 总表状态更新；⑤不新增未立项引擎依赖。真机项以真机跑通才闭环。

### 7.3 待真机验证汇总

> 已闭环：应用启动、Phase 2/3/4 新卡渲染（等待控件/滚动容器/多点找色）、服务自愈后无障碍服务绑定且启用列表干净、C1 真机实例化契约（Redmi K70，2 项通过，首次运行即抓到三个变量动作豁免缺失）。以下按能力域列剩余项。

| 能力域 | 待验证内容 |
|---|---|
| 截图/找图 | A6 连续两张（间隔 <300ms）第二张为新画面；A4/A5 纯色/透明 PNG/灰度+彩色模板、模板与目标尺寸差 ±20% 的坐标换算；B10/G9 小模板各层命中率与耗时 |
| 找色 | A8 七种距离算法取色对比；B11 点阵定位命中且无偏移误报、阈值边界 |
| OCR | C4 参数调整生效并落盘到模型 JSON |
| 节点 | B4/G7 组合条件与列表条件命中一致、快路径与全树一致；B8 查找后节点被移除走失败分支；B5/G8 弹窗 <200ms 继续、无事件页面兜底、停止中断；B7 列表滚动查找、判底、不支持滚动时手势回退 |
| 服务 | B9 杀进程/系统回收后自动重连、关闭开关后不自动拉起；C6 任一入口停止后注册表与 isTaskRunning 一致、音量键/悬浮窗/开关任务不回归 |
| shell | B1a 长命令停止后无残留进程；B1b 循环输出实时滚动、stderr 分离 |
| 连接/传感器 | B2 echo 收发、断网重连上限、任务停止后连接释放（G4 后 WebSocketUtil 归零）；B3/G6 摇一摇/翻转/光照触发、停止后无监听 |
| 生态入口 | B14 桌面创建/点击运行/删除失效/改名同步；B12 Tasker 各版本插件列表与触发 |
| MCP | Claude Desktop 列出并调用工具、限流与并发表现；G11 带 waitMs/resultVariable 的调用拿到变量 |
| 数据 | C8 `.ttp` 跨设备导入、错口令不崩溃；G1 补强后 10MB 响应落盘完整 |
| 脚本 | C2 简单脚本读变量/发 HTTP/写日志；死循环超时中止且任务线程恢复；编辑器插入示例后试运行返回 1/日志正确；任务停止时不写结果；APK 增量 ≤1.5MB |
| 语音 | C5 授权后识别短句、未授权/无网络/超时走失败分支、连续两次调用无残留监听 |
| 调度 | C7 现有时间/日出日落/自动备份/延迟删除不回归；cron 到点执行并重排；重启后恢复、错过只补一次；dumpsys alarm 耗电 |
| 主题 | C11 换壁纸后主题色跟随、关闭后不跟随；时段切换与手动夜间设置不打架；取色主线程开销 |

### 7.4 安全注意事项

- **MCP 无鉴权**：`/mcp` 只要能访问到端口即可调用手动任务，只适用于本机/内网；不要暴露到公网。
- **Tasker 接收器导出**：任何应用都能发 `FIRE_SETTING` 触发用户配置过的手动任务；不接受来自不可信应用的任务配置。
- **加密任务包**：混淆级（PBKDF2 + AES-GCM），防随手改，不防有意破解。
- **脚本沙箱（C2）**：白名单沙箱固定解释模式（ART 不能加载 Rhino 生成的 JVM 字节码）+ ES6，指令/时间/停止三上限 + `ClassShutter` 白名单 + 安全标准对象，JVM 12 项覆盖程序/函数体两种模式的逃逸；试运行用只读 API（拒绝写变量/执行任务/POST），`api.sleep` 避开 `Object.wait` 解析；后续动白名单/API 需重新评审，错误信息不回显宿主凭据。

---

## 8. 附录

### 8.1 来源映射（MPL 溯源）

| 条目 | AutoJs6 来源 | TouchTool 落点 |
|---|---|---|
| A1 | `runtime/api/modules/http/{RequestBuilderHelper,ResponseWrapper}.kt` | `utils/HttpUtil`、`HttpRequestAction` |
| A2 | `runtime/api/modules/zip/{Zip,ZipNativeObject}.kt` | `utils/ZipUtil`、`file/ZipArchiveAction` |
| A3 | `core/crypto/Crypto.kt` | `utils/CryptoUtil`、`string/CryptoAction` |
| A4/A5 | `core/image/TemplateMatching.java` | `cpp/native-lib.cpp`、`utils/{ImageMatchUtil,DisplayUtil}` |
| A6 | `core/accessibility/A11yScreenshotter.kt` | `MainAccessibilityService.tryGetScreenShot` |
| A7 | `core/automator/search/FastPath.kt`、`core/accessibility/UiObjectLookup.kt` | `utils/tree/NodeSearchUtil.searchByViewId` |
| A8 | `core/image/ColorDetector.kt`、`theme/color/OkColor.kt` | `utils/ColorDistanceUtil`、`ColorEqualAction` |
| A9 | `plugin-api/mlkit-barcode-api/`、`runtime/api/modules/barcode/` | `utils/BarcodeUtil`、`image/ParseBarcodeAction` |
| A10 | `libs/eventbus`、`core/accessibility/AccessibilityService.kt` | `utils/event/*` |
| A11 | `.python/{generate_markdown,check_translations}.py`、`.changelog/translation_baseline.json` | `tools/docs/docgen.py`、根 `build.gradle.kts` |
| A12 | AutoJs6 `app/build.gradle.kts` slimJar 段 | `app/build.gradle.kts` `registerSlimJar` |
| B1a | `runtime/api/shell/{ProcessTree,ShellLauncher,RootShellProcess}.kt` | `utils/ProcessTreeUtil`、`CommandShellSession` |
| B1b | `runtime/api/modules/shell/ShellProcess.kt`、`runtime/api/shell/ShellPipes.kt` | `shell/{ShellStream,ProcessShellStream}` |
| B2 | `core/web/WebSocket.kt` | `utils/WebSocketUtil`、`network/WebSocket*Action` |
| B3 | `runtime/api/{Sensors,SensorEventEmitter}.java` | `utils/sensor/SensorWaitManager`、`system/SensorWatchAction` |
| B4/A7/B8 | `core/automator/filter/*.kt`、`search/{DFS,BFS}.kt`、`query/HitVerifier.kt`、`UiNode.kt` | `utils/tree/{NodeFilter,NodeFilters,NodeSearchUtil}`、`FindNodeAction` |
| B5 | `core/automator/event/{EventWaiter,IdleWaiter}.kt` | `logic/WaitNodeAction` |
| B6 | `core/eventloop/EventEmitter.java` | `utils/event/EventEmitter` |
| B7 | `core/automator/toolkit/{Scroller,ScrollSearch}.kt` | `utils/tree/ScrollerUtil`、`node/ScrollContainerAction` |
| B9 | `core/accessibility/control/{A11yServiceController,EnabledServicesStores,ServiceStartStrategy}.kt` | `service/A11yServiceController` |
| B10 | `core/image/TemplateMatching.java`（金字塔段） | `cpp` `pyramidMatch`、`DisplayUtil.match*Pyramid` |
| B11 | `core/image/ColorFinder.java` | `cpp` `nativeFindMultiColors`、`utils/image/ColorPatternUtil` |
| B12 | `external/tasker/{FireSettingReceiver,TaskerScriptEditActivity}.java` | `service/TaskerPluginReceiver`、`ui/shortcut/TaskerPluginEditActivity` |
| B13/C3 | `plugin-api/mcp-server-api/McpServerContract.kt`、`host-capability-api/HostCapabilityContract.kt` | `service/McpEndpoint`、`utils/mcp/McpToolRegistry` |
| B14 | `external/shortcut/{ShortcutManager,ShortcutActivity}.java` | `utils/ShortcutUtil`、`ui/shortcut/*` |
| B15 | `core/pref/keys/*`、`core/pref/{SettingsRegistry,SettingsJson}.kt` | `bean/save/setting/{SettingKeys,SettingSaver}` |
| C1 | 自查（无直接来源） | `app/src/test/.../ActionContractTest` |
| C2 | `rhino/AndroidContextFactory.kt`、`engine/RhinoJavaScriptEngine.kt`（解释模式/指令观察/ES6） | `utils/script/ScriptEngineHost`、`script/api/ScriptApi`、`logic/ScriptAction`、`select_script/ScriptEditDialog` |
| C4 | OCR 参数（`core/ocr/`） | `bean/save/model/OcrModelConfig`、`OcrParamsDialog` |
| C5 | `plugin-api/stt-api/`（仅参考接口形态） | `system/SpeechRecognizeAction`（平台 SpeechRecognizer） |
| C6 | `runtime/ScriptExecution.kt` 生命周期抽象 | `service/TaskExecutionRegistry`、`ITaskExeObserver` |
| C7 | `core/timing/`（TimedTask） | `service/ScheduleManager`、`utils/timing/{CronExpression,TimedTask}`、`start/CronTriggerAction` |
| C8 | `.changelog` 文件头/加密思路 | `utils/TaskPackageCipher` |
| C9 | `core/accessibility/A11yEventBus.kt`（Options） | `service/TaskInfoSummary`（去抖） |
| C10 | `core/automator/action/SetTextAction.kt` | `EditTextInputAction`（校验针脚） |
| C11 | `core/theme/`（决策机思路） | `utils/theme/ThemeScheduler`、`ui/setting/theme/ThemeSchedulerDialog` |

### 8.2 明确不做的条目

| 项目 | 理由 | 重新评估条件 |
|---|---|---|
| C12 图像相似度/特征匹配（PSNR/SSIM、SIFT/ORB+RANSAC） | 需 OpenCV Java 绑定，与 JNI 路线冲突 | 确需抗旋转/抗缩放找图时 |
| C13 RootAutomator sendevent | 设备兼容矩阵大，`GestureDescription` 已够用 | 出现 `runGesture` 无法覆盖的注入场景 |
| OpenCV Java 插件化 | 与现有 JNI 重复，APK 体积翻倍 | 不再考虑 |
| Paddle Lite / YOLO NCNN | 引擎不在仓库，模型链路维护成本高 | 有明确检测类需求时立项 |
| AutoJs6 STT 插件架构（数千行 AIDL） | 只借鉴接口形态，C5 直接接平台 `SpeechRecognizer` | 不再考虑 |

### 8.3 文档维护规则

1. **单一事实源**：条目状态只改 §3 表；缺口描述只写 §5.1；偏差只写 §4；决策只写 §6。其余段落不重复状态。
2. **落地即更新**：每轮交付同时更新 §3 状态、§5 对应项（完成后移入 §4 或删除）、`CHANGES.zh.md`，并在 §7.3 勾掉已验证项。
3. **新增条目**：先补 §3 行与 §5 详述，再动工；不新增未立项的引擎依赖。
4. **编号稳定**：条目编号沿用初版（A1–A12、B1a/B1b/B2–B15、C1–C13），缺口编号 G1–G15 只增不改，避免引用失效。
5. **初版留档**：本文 v2 取代 v1 与《遗留条目与完善方案》，历史版本见 git。
6. **章节切分产物**：`docs/plan/` 由本文自动切分生成（`python tools/docs/split_doc.py docs/AutoJs6移植落地方案.md --out docs/plan`），只改本文后重新生成，不要手改产物；`--check` 可校验是否漂移。

---

*本方案依据 AutoJs6 master(MPL-2.0) 源码分析与 TouchTool 当前源码盘点制定；来源路径均为相对 AutoJs6 根目录。*
