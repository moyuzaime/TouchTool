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
5. [未完成条目与排期](#5-未完成条目与排期)
6. [决策记录](#6-决策记录)
7. [风险、验收与待验证清单](#7-风险验收与待验证清单)
8. [附录](#8-附录)

---

## 1. 摘要与现状

### 1.1 结论

可移植性分析给出的 40 项里，**排期内（P0–P2 / Phase 1–4）的 31 项全部落地**，另加 P3 中成本最低的 C8 与从未排期的 A8，合计 **33 项已落地**；剩余 **5 项 P3 待立项**、**2 项明确不做**。已落地的 33 项中，**13 项是「主体可用、有明确缺口」的形态**（缺口 G1–G15，其中 10 项待补、3 项判定不补），缺口集中在「完整对齐原方案」而非「功能缺失」，统一列入 §5.1。

### 1.2 关键指标

| 指标 | 值 |
|---|---|
| 条目总数 | 40（A 类 12 / B 类 15 / C 类 13；B1 在表中拆为 B1a、B1b 两行，故表格 41 行） |
| 已落地 | 33（其中 13 项为「部分」形态，见 §4） |
| 待立项 | 5（C2、C5、C6、C7、C11） |
| 不做 | 2（C12、C13） |
| JVM 单测 | 52 项 / 8 个测试类 |
| 新增依赖 | `net.lingala.zip4j:2.11.5`、`com.google.mlkit:barcode-scanning:17.3.0`、`junit:4.13.2`(test) |
| APK（debug，arm64-v8a） | ≈34.6 MB（初版口径 ≈25 MB） |
| 工作量口径 | 已落地部分按原估算累计 ≈66–73 人日（P0–P2 约 63–70，另加 A8、C8） |
| 提交 | Phase 1、Phase 2、Phase 3+4、A8 补做、方案整理（均未推送） |

### 1.3 本版相对初版的整理

| 整理动作 | 说明 |
|---|---|
| 合并四处重复表格 | 初版的「优先级总表 / A·B·C 类定义 / 分期计划 / 实施进度」互相复述，现合并为 §3 总表 + §4 偏差清单 + §5 未完成项 |
| 状态单一化 | 每条目一个状态（已落地 / 部分 / 待立项 / 不做），不再按 Phase 各挂一张状态表 |
| 冲突修正 | A5 针脚语义、A8 默认值、A10 依赖、B4/B5/B10/B13 形态、B15 布局文件名、C1 工作量口径——见 §4 与 §6 |
| 合并遗留文档 | 《遗留条目与完善方案》全文并入 §5（实现方式 / 验收 / 排期），原文件删除 |
| 合并实施备注 | 初版「实施备注」并入 §6「决策记录」，按主题而非按 Phase 组织 |
| 合并风险与验证 | 初版「风险清单」+ 各 Phase「待验证项」合并为 §7 |
| 已实现条目不复述步骤 | 33 项的落地细节以代码与 `CHANGES.zh.md` 为准；本文只保留「与方案的偏差」（§4），避免文档与代码双写 |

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
| A1 | HTTP 文件上传/下载 | P0 | 已落地（部分） | `utils/HttpUtil`、`network/HttpRequestAction`；缺口 G1：>1MB 自动落盘 | 待真机 |
| A2 | zip 压缩/解压 | P0 | 已落地 | `utils/ZipUtil`、`file/ZipArchiveAction`（zip4j） | 待真机 |
| A3 | 通用加解密 | P1 | 已落地 | `utils/CryptoUtil`、`string/CryptoAction`（新建卡） | 待真机 |
| A4 | 找图健壮性补丁 | P0 | 已落地 | `cpp/native-lib.cpp`（平坦退化/NaN 清洗/alpha mask/通道对齐）、`utils/ImageMatchUtil` | 待真机 |
| A5 | 多尺度模板搜索 | P0 | 已落地（部分） | `DisplayUtil` 多尺度、找图卡「多尺度搜索」；缺口 G2：未改 `缩放加速` 语义（§6-4） | 待真机 |
| A6 | 截图限频重试 | P0 | 已落地 | `MainAccessibilityService.tryGetScreenShot`（50ms / 3s 预算） | 待真机 |
| A7 | viewId 查找快路径 | P1 | 已落地（部分） | `NodeSearchUtil.searchByViewId`；缺口 G3：无 fastPathLedger | 待真机 |
| A8 | 颜色距离算法集 | 未排期 | 已落地 | `utils/ColorDistanceUtil`（7 算法）、`ColorEqualAction` 距离针脚 | JVM 9 项 |
| A9 | MLKit 条码识别 | P1 | 已落地 | `utils/BarcodeUtil`、`image/ParseBarcodeAction` | 待真机 |
| A10 | greenrobot EventBus | P1 | 已落地（部分） | `utils/event/*`；缺口 G4：未引依赖、任务生命周期事件未发射 | JVM 12 项 |
| A11 | 文档生成校验流水线 | P2 | 已落地（部分） | `tools/docs/docgen.py`、Gradle `checkDocs`/`recordDocs`；缺口 G5：无模板生成 | 已验 |
| A12 | vendored jar 裁剪 | P2 | 已落地 | `app/build.gradle.kts` `registerSlimJar`（暂无使用者） | 已验 |

### 3.2 B 类：适配后移植（15 项）

| # | 条目 | 原优先级 | 状态 | 落点 / 缺口 | 验证 |
|---|---|---|---|---|---|
| B1a | shell 超时 + 杀树 | P0 | 已落地 | `CommandShellSession`、`utils/ProcessTreeUtil`、`ExecuteShellAction` 超时针脚 | 待真机 |
| B1b | shell 流式输出 | P1 | 已落地 | `shell/{ShellStream,ProcessShellStream}`、`IStreamCallback.aidl`、Shizuku 三方法 | 待真机 |
| B2 | WebSocket 四张卡 | P1 | 已落地 | `utils/WebSocketUtil`、`network/WebSocket{Connect,Send,Receive,Close}Action` | 待真机 |
| B3 | 传感器等待卡 | P1 | 已落地（部分） | `utils/sensor/SensorWaitManager`、`system/SensorWatchAction`；缺口 G6：未走总线 | 待真机 |
| B4 | 组合条件选择器 | P1 | 已落地（部分） | `utils/tree/{NodeFilter,NodeFilters,NodeSearchUtil}`、`FindNodeAction` `TYPE_COMBO`；缺口 G7：无条件列表针脚 | 待真机 |
| B5 | 阻塞式节点等待 | P1 | 已落地（部分） | `logic/WaitNodeAction`（出现/消失/稳定）；缺口 G8：无 EventWaiter | 待真机 |
| B6 | 通用事件总线 | P1 | 已落地 | `utils/event/{EventEmitter,EventBus}` | JVM 12 项 |
| B7 | 容器滚动/滚动搜索 | P1 | 已落地 | `utils/tree/ScrollerUtil`、`node/ScrollContainerAction`、`FindNodeAction`「先滚动查找」 | 待真机 |
| B8 | 命中校验与刷新 | P1 | 已落地 | `NodeInfo.isStale/materializedChildren`、`NodeSearchUtil.findFirstVerified` | 待真机 |
| B9 | 服务自愈控制器 | P1 | 已落地 | `service/A11yServiceController`、`onUnbind` 自愈、`AppUtil.restartAccessibilityService` | 真机已验（绑定/列表干净） |
| B10 | 金字塔模板匹配 | P1 | 已落地（部分） | `cpp` `pyramidMatch`、`DisplayUtil.match*Pyramid`；缺口 G9：无层数档位 | 待真机 |
| B11 | 多点找色 | P1 | 已落地 | `cpp` `nativeFindMultiColors`、`image/FindMultiColorsAction`、`ColorPatternUtil` | JVM 6 项 / 待真机 |
| B12 | Tasker/Locale 插件 | P2 | 已落地（部分） | `service/TaskerPluginReceiver`、`ui/shortcut/TaskerPluginEditActivity`；缺口 G10：无 SDK、无条件能力 | 待真机 |
| B13 | MCP 端点 | P2 | 已落地（部分） | `service/McpEndpoint`、`utils/mcp/McpToolRegistry`、`HttpServerService` `/mcp`；缺口 G11：无结果回传 | JVM 6 项 / 待真机 |
| B14 | 动态快捷方式 | P2 | 已落地 | `utils/ShortcutUtil`、`ui/shortcut/*`、任务页菜单 | 待真机 |
| B15 | 设置键注册表 | P2 | 已落地（部分） | `SettingKeys`（61 键）、`SettingSaver` 全常量、`SettingGuardTest`；缺口 G12：无类型元数据 | JVM 3 项 |

### 3.3 C 类：借鉴思路（13 项）

| # | 条目 | 原优先级 | 状态 | 落点 / 缺口 | 验证 |
|---|---|---|---|---|---|
| C1 | 契约一致性测试 | P2 | 已落地（部分） | `ActionContractTest`（构造器/类型注册/分组唯一）；缺口 G13：未做真机实例化 | JVM 4 项 |
| C2 | Rhino 脚本卡 | P3 | 待立项 | §5.2-C2 | — |
| C3 | 宿主能力限额 | P2 | 已落地 | `McpEndpoint`（并发 4 / 120 次每分 / 1MB / 错误码） | JVM 6 项 |
| C4 | OCR 参数面 | P2 | 已落地 | `OcrModelConfig`（det/boxScore/unclip）、`OcrParamsDialog`；独立配置页决定不做（§6-12） | 待真机 |
| C5 | STT 语音识别 | P3 | 待立项 | §5.2-C5 | — |
| C6 | 执行注册表 + 观察者 | P3 | 待立项 | §5.2-C6 | — |
| C7 | 定时调度 + cron | P3 | 待立项 | §5.2-C7 | — |
| C8 | 加密任务包 | P3 | 已落地 | `utils/TaskPackageCipher`、导出开关、导入口令；等级=混淆级（§6-13） | JVM 6 项 / 待真机 |
| C9 | 事件去重/冷却 | P2 | 已落地 | `TaskInfoSummary`（电量/网络/通知 300ms 合并） | 待真机 |
| C10 | 输入结果校验 | P2 | 已落地 | `EditTextInputAction`「校验输入结果」针脚 | 待真机 |
| C11 | 智能主题决策机 | P3 | 待立项 | §5.2-C11 | — |
| C12 | 图像相似度/特征匹配 | 不做 | 不做 | §8.2 | — |
| C13 | RootAutomator sendevent | 不做 | 不做 | §8.2 | — |

---

## 4. 已落地条目的偏差清单

33 项已落地条目的实现细节、来源声明与逐条验收记录见 `CHANGES.zh.md`（条目 1–112）。这里只保留**与初版方案的差异**，以及差异带来的影响——这也是 §5.1 缺口编号的来源。

| # | 初版方案写的 | 实际落地 | 原因与影响 |
|---|---|---|---|
| G1 | 响应体 >1MB「走文件流」 | 由「保存到文件」针脚显式决定；无自动阈值 | 显式更可控，但忘了填路径时大响应仍整块进内存 → §5.1 |
| G2 | 升级 `scalePin` 语义为模板缩放比例 | `缩放加速` 保持原类型与顺序（0/1/2 = 整图降采样），另加「多尺度搜索」多选针脚 | 翻转针脚类型会让旧任务按序恢复失败 → §6-4 |
| G3 | `fastPathLedger` 记录「某包查找不可信」 | 只做精确 id 快路径，无不可信记录 | 快路径失败即退回全树，正确性不受影响，仅少数场景重复走慢路径 |
| G4 | 引入 `org.greenrobot:eventbus:3.3.1` | 自研 `EventEmitter`/`EventBus`；无障碍连接/断开、shell 输出已上总线；`EVENT_TASK_*` 只有常量 | 少一个依赖且可 JVM 单测；任务生命周期事件与订阅迁移未完成 → §5.1 |
| G5 | Jinja2 模板 + lang JSON + 生成 | 结构 lint + SHA-256 基线 + `--check` + Gradle 任务 | 仓库没有 `lang` JSON 可对齐翻译 → §5.1 补 `--generate` |
| G6 | 传感器事件经总线分发 | 等待者直接回调 | 功能等价；多订阅者/解耦能力缺失 → §5.1 |
| G7 | 条件列表针脚（`PinList<PinMap>`） | 10 个固定针脚 AND 组合 | 固定针脚更易编辑、无需新控件；表达式能力受限 → §5.1 |
| G8 | EventWaiter 有界信箱 + 谓词过滤 | 固定间隔轮询 + 内容指纹判稳定 | 实现简单、无事件洪泛风险；响应延迟受轮询间隔限制 → §5.1 |
| G9 | speed/精度档位映射金字塔层数 | 「金字塔加速」布尔开关，最多 4 层 | 布尔够用；无法在精度/耗时之间细调 → §5.1 |
| G10 | vendored Locale SDK | 按协议自写常量，只实现动作（不做条件） | 避免一份第三方 SDK；Tasker 条件类需求缺失 |
| G11 | `tools/call` 触发并取结果 | 只回「已启动」 | 结果需要任务运行期回传通道 → §5.1 |
| G12 | 类型化声明表（分类/类型/默认值） | 只收敛键名常量，类型/默认值仍在 `SettingSaver` | 键名单一事实源已达成，元数据未合并 → §5.1 |
| G13 | 遍历 `ActionInfo` 断言反射可解析 | 源码 + 反射契约（JVM 无 Resources 不能实例化） | 覆盖构造器/注册/分组；真机实例化 → §5.1 |
| G14 | C1 估算 4–6 人日 | 实际约 1 人日（源码级契约） | 原估算按全量反射测试模块，实际按可落地子集 |
| G15 | B15 校验 `view_setting_land.xml` | 实际文件为 `res/layout-land/view_setting.xml` | 初版文件名笔误，守卫测试按真实路径校验 |

其余已落地条目与方案一致，不再复述：A2/A3/A4/A6/A9/A12、B1a/B1b/B2/B6/B7/B8/B9/B11/B14、C3/C4/C8/C9/C10。

---

## 5. 未完成条目与排期

### 5.1 补强项（10 项，4–5 + 8–10 人日）

> 来源：§4 的缺口清单。其中 G2/G3/G10 已判定不补（见本节末「不补的缺口」），G14/G15 已闭环，其余 G1、G4–G9、G11–G13 按下面批次补齐。全部沿用原方案已定的实现方式，只补齐「初版要求、当前未做到」的部分。

#### 批次 A：收口与补强（4–5 人日）

**G4 — A10 任务生命周期事件与订阅迁移（1 人日）**
- 现状：`EventBus` 有 `EVENT_TASK_STARTED/FINISHED` 常量但无发射方；`WebSocketConnectAction` 仍用 `runnable.addListener(...)` 手工释放。
- 实现：`MainAccessibilityService.runTask(...)` 拿到 runnable 后发 `STARTED(taskId, runId)`；`TaskRunnable.finishOnce()` 末尾发 `FINISHED(taskId, runId, interrupted)`；`WebSocketConnectAction` 改成订阅 `FINISHED` 按 `runId` 释放（删掉手工 listener）；`MainActivity.onResume` 的自愈检查改订阅 `EVENT_ACCESSIBILITY_DISCONNECTED` 置待重绑标记。
- 验收：任务开始/结束各一次事件，`runId` 与日志运行编号一致、并发可区分；停止任务后 `WebSocketUtil` 连接数归零；JVM 单测覆盖事件参数与顺序。
- 真机：停任务后连接释放、无障碍断开重连。
- 风险：`finishOnce` 可能在任意线程，事件里不得携带 `TaskRunnable` 强引用。

**G6 — B3 传感器事件上总线（0.5 人日）**
- 实现：`SensorWaitManager` 在事件命中类型时追加 `EventBus.emit(EVENT_SENSOR_CHANGED, typeIndex, values, accuracy)`；等待者改为订阅 + 谓词过滤，保留直接置位作为无订阅者快路径。
- 验收：同一传感器多个等待者都收到；等待卡行为不变；空订阅时单次 emit <10µs（基准记录）。
- 真机：摇一摇/光照变化触发、任务停止后无监听残留。

**G9 — B10 金字塔层数档位（0.5 人日）**
- 实现：保留布尔针脚（旧任务兼容），其后追加「金字塔层数」整数针脚（0–4，默认 0）；层数 0 且布尔为真按 4 层，否则按层数，`DisplayUtil` 的 `maxLevel` 透传（native 不改）。
- 验收：层数 0 与当前完全一致；1–4 层坐标仍像素级、相似度阈值语义不变；同图耗时随层数单调下降。
- 真机：小模板（<40px）各层命中率与耗时。

**G1 — A1 大响应自动落盘（1 人日）**
- 实现：`HttpUtil` 增加「阈值 + 自动落盘」入口（先看 `Content-Length`，超过阈值流式写文件；未声明长度边读边计数、超阈值切换续写）。`HttpRequestAction` 未填保存路径且响应 >1MB 时自动落 `AppUtil` 缓存目录，「已保存文件」输出路径、`响应体` 写「已保存到 …（N 字节）」。
- 验收：10MB 响应不 OOM、文件大小与服务器一致；普通 JSON 仍走文本分支；超时/SSL 逻辑不变。
- 真机：大文件下载落盘完整。

**G13 — C1 真机实例化契约测试（1 人日）**
- 实现：新增 `app/src/androidTest/java/.../ActionInfoContractTest`，`ApplicationProvider.getApplicationContext()` 后遍历 `ActionType.values()`：断言 `ActionInfo.getActionInfo(type)` 非空、`getAction().getClass() == getClazz()`、卡片类非空；非卡片类型沿用 JVM 测试同一份豁免表。`app/build.gradle.kts` 增 `testInstrumentationRunner` 与 `androidx.test:runner`/`ext:junit`，执行 `:app:connectedDebugAndroidTest`。
- 验收：真机上每个可拖入动作都能经 `ActionInfo` 实例化；故意删一个 `ActionInfo` 字段时测试失败。
- 依赖：真机在线；新增 test 依赖无运行时影响。

**G5 — A11 模板生成（`--generate`）（1–2 人日）**
- 实现：新增 `tools/docs/doc_data.json`（版本条目：标题/要点/落点）与 `tools/docs/templates/changes.md.tpl`（Python `string.Template`，不新增 Jinja2 依赖）；`docgen.py` 增 `--generate`，`--check` 增「生成结果与工作区文件逐字节一致」；基线与结构 lint 保留。
- 验收：改模板/数据后 `--generate` 结果符合预期；不一致时 `--check` 报错；数据缺字段/重复版本时报错并指行号。
- 风险：首次迁移只把「本轮以后新增的条目」纳入数据文件，旧条目原样作为归档段输出。

#### 批次 B：表达力补完（8–10 人日）

**G7 — B4 组合条件的「条件列表」针脚（3 人日）**
- 实现：新增 `PinNodeFilterList extends PinList`（元素 `PinMap(PinString, PinString)`：类型 + 参数）与 `PinWidgetNodeFilterList` + `NodeFilterListDialog`（类型下拉 + 参数输入 + 增删行，风格复用 `MultiSelectDialog`）；`FindNodeAction` 追加「条件列表」针脚（放末尾），与固定针脚构造的过滤器 AND 合并；`NodeFilters` 增 `fromType(String, String)` 工厂；NodePicker 复用同一对话框预填当前条件。
- 验收：列表条件与等价固定针脚命中结果一致（同一界面各跑一次）；空列表不生效；老任务加载后新针脚为默认空；`NodeFilters.fromType` 的 JVM 单测覆盖非法类型/参数。
- 真机：正则文本 + 可点击 + 区域组合；NodePicker 与运行期一致。

**G8 — B5 事件驱动等待（EventWaiter/IdleWaiter）（3 人日）**
- 实现：`MainAccessibilityService.onAccessibilityEvent` 按类型节流（窗口内容变化 ≤10 次/秒）后 `EventBus.emit(EVENT_A11Y_EVENT, type, packageName, eventTime)`；新增 `utils/tree/EventWaiter`（有界信箱 256 + 谓词放到独立单线程执行，不在无障碍回调线程跑用户条件 + 超时/中断）；`WaitNodeAction` 默认事件驱动，事件静默超过间隔时按 `interval` 兜底轮询一次；「稳定」模式继续用指纹但由事件触发采样。
- 验收：弹窗出现后 <200ms 继续执行；无事件时仍兜底；停止任务立即中断并注销订阅；节流后 emit 次数记日志核对。
- 真机：连续弹窗/无事件页面/停止中断。
- 风险：事件洪泛不得拖慢无障碍回调，节流与丢弃策略必须有单测。

**G11 — B13 `tools/call` 结果回传（2 人日）**
- 实现：`arguments` 增加可选 `waitMs`（0–30000，默认 0）与 `resultVariable`（变量名或 id）；`waitMs > 0` 时在 HTTP 线程 `runnable.getDoneOrStopped().get(waitMs)`，结束后从 `VariableSaver` 读变量作为 `structuredContent`；超时返回 `isError:false` + 「仍在运行」；被停止返回 stopped。取 runnable 用 `runTask(..., ITaskListener)` 重载。
- 验收：调用方拿得到任务写入的变量；`waitMs` 超时不阻塞其它并发调用；停止后返回 stopped；结果 JSON 组装与参数校验有单测。
- 真机：Claude Desktop 等客户端调用带等待的工具。

**G12 — B15 设置声明表元数据（2 人日）**
- 实现：`SettingKeys` 增 `SettingDef<T>`（key、分类、默认值、`@StringRes` 标题、可选校验器），每键一个 def；`SettingSaver` 改为 `new SettingSave<>(def)`（`SettingSave` 增按 def 的构造器）；`SettingGuardTest` 增「字段与 def 一一对应、默认值一致、分类非空」。
- 验收：守卫测试通过；改默认值只改 def；MMKV 键名全部不变。
- 风险：覆盖 61 个字段的机械替换，靠守卫测试兜底。

**C4（不做）** 独立模型配置页：OCR 三参数已能在模型管理对话框编辑并落盘，独立页无新增价值（§6-12）。

#### 不补的缺口

| 缺口 | 判定 | 理由 |
|---|---|---|
| G2 A5 针脚语义 | 有意保留现状 | 见 §6-4：翻转针脚类型会让旧任务按类顺序恢复失败；「多尺度搜索」已覆盖需求 |
| G3 A7 快路径不可信记录 | 暂不补 | 快路径未命中即退回全树，正确性无影响；只有极少数包会反复走慢路径，收益低于维护成本 |
| G10 B12 条件能力 | 不补 | B12 定位为「动作插件」，`QUERY_CONDITION` 固定回「不满足」；条件型需求应由触发器任务承担 |

### 5.2 P3 立项项（5 项，20–28 人日）

> 初版即定为「价值大但成本/风险高，立项后单独排期」。以下为立项后的落地方式与验收；C8 已提前落地，不在本表。

#### C6 执行注册表 + 观察者（5–7 人日｜建议第一个立项，C2 前置）

- 现状：运行中任务在 `MainAccessibilityService` 的 `tasks` 列表（`getRunningTask()` 过滤已中断项）；停止入口分散在 `stopTask/stopAllTask`、音量键、悬浮窗、任务开关；手动执行悬浮窗刷新、`IS_TASK_RUNNING` 查询各自维护。
- 实现：新建 `service/TaskExecutionRegistry`（键 `runId`，登记 `TaskExecution`：runnable、taskId、来源、开始时间、`RUNNING/STOPPING/FINISHED`），`tasks` 迁入并按 `runId` 提供 `register/unregister/snapshot`；全部停止入口改走注册表；`finishOnce` 回调注册表出栈并发 `EVENT_TASK_FINISHED`（与 §5.1-A10 复用）；新增 `ITaskExeObserver`（onStart/onStop/onFinish），悬浮窗刷新与任务列表状态订阅它；可选「单任务最长运行」由注册表执行超时停止。
- 验收：任一入口停止后 200ms 内注册表与 `isTaskRunning` 一致；调试快照可见每个运行的来源/状态/耗时；音量键、悬浮窗、开关任务的既有行为不回归。
- 不做：不引入协程/线程池重构，只做登记表与观察者。

#### C2 Rhino 脚本卡（8–11 人日｜需先过安全评审）

- 依赖：C6；A12 的 `registerSlimJar` 已就绪。
- 实现：`org.mozilla:rhino:1.7.15` 走 `compileOnly` + slim jar `runtimeOnly`（剔源码/元数据/`module-info`）；`utils/script/ScriptEngineHost` 每次执行建独立 `Context`，`ContextFactory.observeInstructionCount` 做「指令计数 + 截止时间 + 停止标志」中断（阈值 1 万条），结束 `Context.exit()`；`ClassShutter` 仅放行 `top.bogey.touch_tool.script.api.*`、`java.lang` 包装类型、`com.google.gson.*`，并用 `initSafeStandardObjects` 去掉 `Packages`/`getClass`/反射/`java.io`/`java.net`；脚本 API：读写变量、执行任务、日志、HTTP（包装 `HttpUtil`）、只读节点查询（包装 `NodeSearchUtil`）、等待（受同一截止时间约束）；`ScriptAction` 卡（脚本文本、超时默认 3s、返回值、错误输出、else，归逻辑组）。
- 验收：死循环在超时后中止、任务线程恢复；`Runtime.getRuntime().exec`、`Class.forName`、`new java.io.File` 均被拒并给出明确错误；简单脚本可读变量/发 HTTP/写日志；APK 增量 ≤1.5MB；脚本不上主线程。
- 安全评审清单：白名单枚举、无反射/文件/进程/线程逃逸、指令与时间双上限、错误信息不回显宿主凭据。

#### C5 STT 语音识别（2–3 人日）

- 依赖：manifest 增 `RECORD_AUDIO`；运行时权限走 `BaseActivity.requestPermission`。
- 实现：`SpeechRecognizeAction`（ExecuteAction）：主线程 `SpeechRecognizer.createSpeechRecognizer` + `RecognitionListener`，任务线程 `await` 带超时；超时/停止 `cancel()/destroy()` 并注销；参数（语言、最长等待默认 10s、结果数）、输出（文本、是否最终、错误码）、失败走 else；不引 vosk。
- 验收：授权后识别短句输出文本；未授权/无网络/超时走失败分支并给可读错误；停止即取消、连续两次调用无崩溃或残留监听。
- 风险：部分机型需 Google 服务，无服务时明确提示。

#### C7 定时调度抽象 + cron（8–12 人日｜分两步交付）

- 现状：Alarm 入口集中在 `MainAccessibilityService`（`addAlarm` 三重载 + `cancelAlarm`），调用点 `InstantActivity`（时间/日出日落）、`SettingView`/`SystemEventReceiver`（自动备份）、`SaveImageAction`（延迟删除），精确闹钟权限检查散落。
- 第一步（3–4 人日）：`service/ScheduleManager` 收拢 `AlarmManager`（`setAlarmClock`/`setAndAllowWhileIdle`/精确权限回退/开机重建），对外 `schedule(spec, atMillis)`/`cancel(key)`/`snapshot()`，迁移上述调用点，统一 `PendingIntent` key 规则（保留现有 `getAlarmPendingIntent` 兼容）。
- 第二步（5–8 人日）：`TimedTask`（cron 文本、时区、错过策略、下次触发时间）+ cron 解析器（分 时 日 月 周，支持 `*`、列表、范围、步长、`?`）与 `nextAfter(now)` JVM 单测；`CronTriggerAction` 触发后重排下一次；Doze 下 `setAndAllowWhileIdle` 兜底；缺精确闹钟权限时提示并降级；错过多次只补一次。
- 验收：调度器抽象后现有时间/日出日落/自动备份/延迟删除不回归（真机逐项）；cron 解析与 `nextAfter` 边界单测（跨天/月/闰年/周序号）；重启后恢复、错过只补一次；`dumpsys alarm` 观察常驻耗电。
- 风险：Doze/厂商省电导致延迟属平台限制，验收口径为「允许延迟，不丢触发」。

#### C11 智能主题决策机（3–5 人日）

- 现状：`DynamicColor`、`NightMode`、`DynamicColorOption` 已存在，主题只跟固定设置走。
- 实现：`utils/theme/ThemeScheduler`，策略（关闭/壁纸取色/时段/设备状态，可组合）；壁纸取色用 `WallpaperManager.getWallpaperColors(FLAG_SYSTEM)`（API 27+）取主色写 `DynamicColorOption`；时段切换复用 C7 的调度器（未做 C7 时用 `UiModeManager` 自动夜间）；设置页只加一行「智能主题」+ 策略弹窗，**两套布局同步**（守卫测试会拦漏改）。
- 验收：换壁纸后主题色跟随（关闭后不跟随）；时段切换与手动夜间设置以「最近一次手动设置为准」；两套布局字段一致；取色在后台线程、主线程开销可忽略。
- 风险：部分 ROM 壁纸取色为空，需回退固定主色。

### 5.3 排期建议

| 批次 | 内容 | 工作量 | 建议周次 | 交付物 |
|---|---|---|---|---|
| A 收口 | G4、G6、G9、G1、G13、G5 | 4–5 人日 | 第 1 周 | 总线补完 + 大响应落盘 + 真机契约测试 + 文档生成 |
| B 表达力 | G7、G8、G11、G12 | 8–10 人日 | 第 2–3 周 | 条件列表编辑器 + 事件驱动等待 + MCP 结果回传 + 设置声明表 |
| C-1 | C6 | 5–7 人日 | 第 4–5 周 | 执行注册表与观察者 |
| C-2 | C2（含评审） | 8–11 人日 | 第 6–8 周 | 脚本卡 + 白名单沙箱 |
| C-3 | C5 | 2–3 人日 | 第 9 周 | 语音识别卡 |
| C-4 | C7 | 8–12 人日 | 第 10–11 周 | 调度器抽象 + cron 触发 |
| C-5 | C11 | 3–5 人日 | 第 12 周 | 智能主题 |

**通用验收口径**（每项交付必须满足）：①`:app:assembleDebug` 通过；②可 JVM 测的部分补单测并通过；③`CHANGES.zh.md` 记一条并列出「待真机验证」；④§3 总表状态与落点更新；⑤不新增未立项的引擎依赖。

---

## 6. 决策记录

> 初版「实施备注」与各期偏差按主题合并到此处；编号在正文被引用（§6-N）。

| # | 决策 | 依据 / 影响 |
|---|---|---|
| 1 | 不引入 greenrobot EventBus，A10 能力由自研 `EventEmitter` 覆盖 | 少一个依赖、可 JVM 单测；代价是任务生命周期事件尚未发射（G4） |
| 2 | 不引入 Locale 插件 SDK，按协议自写常量 | 避免 vendored 依赖与许可审阅；只做动作不做条件（G10） |
| 3 | 不引入 Jinja2，文档生成拟用 `string.Template` | 与现有「纯 Python 标准库」流水线一致（G5） |
| 4 | 针脚语义升级不翻转类型：A5 保留 `缩放加速`，另加「多尺度搜索」 | `reAddPins` 按类顺序恢复，改类型会让该针脚及后续同类针脚丢值（G2） |
| 5 | A3 走「新建 `CryptoAction`」而非增强「文本加密」 | 初版即允许二选一；不动既有卡避免旧任务行为变化 |
| 6 | B4 先用固定针脚（10 个）做 AND 组合，条件列表针脚后置 | 固定针脚无需新控件即可交付组合能力；列表针脚列入 §5.1-G7 |
| 7 | B5 先做轮询 + 内容指纹，事件驱动后置 | 无事件洪泛风险、实现简单；响应延迟受轮询间隔限制（G8） |
| 8 | B10 先用布尔开关（≤4 层），档位后置 | 布尔已覆盖「要精度/要速度」两档；细调列入 §5.1-G9 |
| 9 | B13 只实现 MCP 协议子集（initialize/notifications/ping/tools list+call），端点随 HTTP 服务器端口提供 | 无鉴权、内网自用；`GET /mcp` 需 SSE 双向流，暂不支持（G11） |
| 10 | B15 只收敛键名，不做类型化元数据 | 键名单一事实源已解决主要痛点；元数据列入 §5.1-G12 |
| 11 | C1 不上 Robolectric，改源码 + 反射契约 | JVM 无 `Resources` 无法实例化 `ActionInfo`；真机实例化列入 §5.1-G13 |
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

> 已闭环：应用启动、Phase 2/3/4 新卡渲染（等待控件/滚动容器/多点找色）、服务自愈后无障碍服务绑定且启用列表干净。以下按能力域列剩余项。

| 能力域 | 待验证内容 |
|---|---|
| 截图/找图 | A6 连续两张（间隔 <300ms）第二张为新画面；A4/A5 纯色/透明 PNG/灰度+彩色模板、模板与目标尺寸差 ±20% 的坐标换算；B10 小模板各层命中率与耗时 |
| 找色 | A8 七种距离算法取色对比；B11 点阵定位命中且无偏移误报、阈值边界 |
| OCR | C4 参数调整生效并落盘到模型 JSON |
| 节点 | B4 组合条件与 NodePicker 结果一致、快路径与全树一致；B8 查找后节点被移除走失败分支；B5 弹窗/超时/停止中断；B7 列表滚动查找、判底、不支持滚动时手势回退 |
| 服务 | B9 杀进程/系统回收后自动重连、关闭开关后不自动拉起 |
| shell | B1a 长命令停止后无残留进程；B1b 循环输出实时滚动、stderr 分离 |
| 连接/传感器 | B2 echo 收发、断网重连上限、任务停止后连接释放；B3 摇一摇/翻转/光照触发、停止后无监听 |
| 生态入口 | B14 桌面创建/点击运行/删除失效/改名同步；B12 Tasker 各版本插件列表与触发 |
| MCP | Claude Desktop 列出并调用工具、限流与并发表现 |
| 数据 | C8 `.ttp` 跨设备导入、错口令不崩溃；G1 补强后 10MB 响应落盘完整 |

### 7.4 安全注意事项

- **MCP 无鉴权**：`/mcp` 只要能访问到端口即可调用手动任务，只适用于本机/内网；不要暴露到公网。
- **Tasker 接收器导出**：任何应用都能发 `FIRE_SETTING` 触发用户配置过的手动任务；不接受来自不可信应用的任务配置。
- **加密任务包**：混淆级（PBKDF2 + AES-GCM），防随手改，不防有意破解。
- **脚本沙箱（C2）**：必须自建白名单，审计通过前不立项。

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
| C2 | Rhino 用法（`runtime/api/modules/script/`） | 未落地的立项草案（§5.2） |
| C4 | OCR 参数（`core/ocr/`） | `bean/save/model/OcrModelConfig`、`OcrParamsDialog` |
| C5 | `plugin-api/stt-api/`（仅参考接口形态） | 未落地的立项草案（§5.2） |
| C6 | `runtime/ScriptExecution.kt` 生命周期抽象 | 未落地的立项草案（§5.2） |
| C7 | `core/timing/`（TimedTask） | 未落地的立项草案（§5.2） |
| C8 | `.changelog` 文件头/加密思路 | `utils/TaskPackageCipher` |
| C9 | `core/accessibility/A11yEventBus.kt`（Options） | `service/TaskInfoSummary`（去抖） |
| C10 | `core/automator/action/SetTextAction.kt` | `EditTextInputAction`（校验针脚） |
| C11 | `core/theme/`（决策机思路） | 未落地的立项草案（§5.2） |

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

---

*本方案依据 AutoJs6 master(MPL-2.0) 源码分析与 TouchTool 当前源码盘点制定；来源路径均为相对 AutoJs6 根目录。*
