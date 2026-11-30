# AutoJs6 移植：遗留条目与完善方案

> 依据：[AutoJs6移植落地方案.md](AutoJs6移植落地方案.md)（下称「原方案」）与本仓库当前代码。
> 判定标准：**按原方案排期（P0–P2 / Phase 1–4）的条目已全部实现**。本文只列「尚未实现」的两类：
> ① P3 五项未立项条目；② 已实现但从原方案要求收窄、仍需补强的九处。
> 原方案「不做」清单（C12、C13、OpenCV 插件化、Paddle Lite、YOLO NCNN、STT 插件架构）不列为待办，文末只列理由。
> 沿用原方案的原则：纯 Java、动作卡 + 针脚、不改 `Action`/`TaskRunnable` 共享基类去实现单项能力、native 走现有 JNI、针脚语义升级一律「新默认 = 旧行为」、真机行为必须列验证点。

## 一、总览

| 批次 | 条目 | 类型 | 建议优先级 | 工作量 | 依赖 |
|---|---|---|---|---|---|
| A 收口与补强 | A10 任务生命周期事件与订阅迁移 | 待补强 | P1 | 1 人日 | B6（已有） |
| A | B3 传感器事件经总线分发 | 待补强 | P2 | 0.5 人日 | B6、B3（已有） |
| A | B10 金字塔层数档位 | 待补强 | P2 | 0.5 人日 | B10（已有） |
| A | A1 大响应自动落盘 | 待补强 | P1 | 1 人日 | A1（已有） |
| A | C1 真机实例化契约测试 | 待补强 | P2 | 1 人日 | androidTest 基建 |
| A | A11 模板生成（`--generate`） | 待补强 | P3 | 1–2 人日 | A11（已有） |
| B 表达力补完 | B4 组合条件的「条件列表」针脚 | 待补强 | P2 | 3 人日 | B4（已有） |
| B | B5 事件驱动等待（EventWaiter/IdleWaiter） | 待补强 | P2 | 3 人日 | B6、B5（已有） |
| B | B13 `tools/call` 结果回传 | 待补强 | P2 | 2 人日 | B13（已有） |
| B | B15 设置声明表元数据 | 待补强 | P3 | 2 人日 | B15（已有） |
| B | C4 独立模型配置页 | 可选 | — | 0.5 人日 | 建议不做 |
| C P3 立项 | C6 执行注册表 + 观察者 | 未动工 | P3 | 5–7 人日 | — |
| C | C2 Rhino 脚本卡 | 未动工 | P3 | 8–11 人日 | C6 + A12 + 安全评审 |
| C | C5 STT 语音识别 | 未动工 | P3 | 2–3 人日 | RECORD_AUDIO 权限 |
| C | C7 定时调度抽象 + cron | 未动工 | P3 | 8–12 人日 | C6（观察者）可选 |
| C | C11 智能主题 | 未动工 | P3 | 3–5 人日 | C7 第一步（调度器）可选 |

**建议排期**：A 批 4–5 人日（1 周，可与真机回归合并）；B 批 8–10 人日（2 周）；C 批按 C6 → C2 → C5 → C7 → C11 顺序，共 20–28 人日，每项独立交付、独立过安全/真机验收。

---

## 二、批次 A：收口与补强（4–5 人日）

### A10 任务生命周期事件与订阅迁移（1 人日）

- **现状**：`utils/event/{EventEmitter,EventBus}` 已落地；`EVENT_ACCESSIBILITY_CONNECTED/DISCONNECTED`、`EVENT_SHELL_OUTPUT/EXIT` 已有发射方；`EVENT_TASK_STARTED/FINISHED`、`EVENT_SENSOR_CHANGED` 只有常量没有发射方；`WebSocketConnectAction` 仍用 `runnable.addListener(...)` 手工挂 `onFinish` 释放，未走总线。
- **实现方式**：
  1. `MainAccessibilityService.runTask(...)` 真正返回 runnable 后发射 `EVENT_TASK_STARTED`，参数 `(taskId, runId)`；`TaskRunnable.finishOnce()` 末尾发射 `EVENT_TASK_FINISHED`，参数 `(taskId, runId, interrupted)`（注意 `finishOnce` 可能在任意线程触发）。
  2. `WebSocketConnectAction` 改为在 `WebSocketUtil` 初始化时一次性订阅 `EVENT_TASK_FINISHED`，按 `runId → 连接前缀` 释放；删除动作里的 `addListener` 手工清理，用这条链路验证总线可替代散点回调。
  3. `MainActivity.onResume` 的「回前台重绑」改为订阅 `EVENT_ACCESSIBILITY_DISCONNECTED` 设置待重绑标记，行为保持「回前台时检查一次」。
  4. 不引入 greenrobot（原方案 A10 的依赖改为自研总线，已在原方案进度表里注明）。
- **验收标准**：
  - 任务开始/结束各收到一次事件，`runId` 在整次运行内唯一且与日志里的运行编号一致；并发跑同一任务时按 `runId` 能区分。
  - WebSocket 场景：任务停止后 `WebSocketUtil.connectionCount()` 归零（原 B2 真机验证项不回归）。
  - JVM 单测：事件参数与顺序（直接对 `EventBus` 发射/订阅断言）。
- **风险**：`finishOnce` 从任务线程/取消线程两处调用，订阅方若切 UI 需自行 post 主线程；事件里不要带 `TaskRunnable` 强引用，避免泄漏运行对象。

### B3 传感器事件经总线分发（0.5 人日）

- **现状**：`SensorWaitManager` 在 `SensorEventListener` 里直接置位等待者，未走总线。
- **实现方式**：`SensorWaitManager` 在事件满足类型时追加 `EventBus.emit(EVENT_SENSOR_CHANGED, typeIndex, values, accuracy)`；`Waiter` 改为订阅总线做谓词过滤，保留直接置位作为无订阅者的快路径。高频档（GAME 约 50Hz）下空发射成本可忽略（`EventEmitter.emit` 无监听器时只查一次 Map）。
- **验收标准**：同一传感器多个等待者都收到；等待卡行为与现在一致（出现/超时/中断）；总线空订阅时单次 emit 耗时 < 10µs（基准测试记录在案）。
- **风险**：事件回调线程是主线程，订阅方不得在其中做阻塞节点查询。

### B10 金字塔层数档位（0.5 人日）

- **现状**：`FindImageAction`/`FindImagesAction` 的「金字塔加速」是布尔开关，固定最多 4 层（对应原方案 B10「speed/精度档位映射到金字塔层数」只实现了一半）。
- **实现方式**：保留现有布尔针脚（旧任务兼容），在其后追加「金字塔层数」整数针脚（0–4，默认 0）：层数为 0 且布尔为真时按 4 层，否则按层数取 `min(层数, 原生自动选层上限)`；`DisplayUtil` 的 `maxLevel` 参数透传即可，无需改 native。
- **验收标准**：层数 0 的行为与当前完全一致；层数 1–4 时坐标仍是原图像素级、相似度阈值语义不变；同一张测试图耗时随层数单调下降（记录在 CHANGES）。
- **真机验证**：小模板（<40px）在 1–4 层下的命中率与坐标偏差。

### A1 大响应自动落盘（1 人日）

- **现状**：`HttpUtil.request` 用 `ResponseBody.string()` 整块读入内存；只有手动填「保存响应到文件」才走流式落盘。
- **实现方式**：`HttpUtil` 增加「阈值 + 自动落盘」入口（如 `request(..., File autoSaveFile, long maxMemoryBytes)`）：先看 `Content-Length`，超过阈值直接流式写文件；未声明长度时边读边计数，超过阈值切换到文件续写。`HttpRequestAction` 在未填保存路径且响应超过 1MB 时自动落到 `AppUtil` 缓存目录，「已保存文件」输出真实路径，`响应体` 写「已保存到 …（N 字节）」。
- **验收标准**：10MB 响应不 OOM、落盘文件大小与服务器一致（首尾哈希抽查）；普通 JSON 响应仍走文本分支、行为不变；超时与 SSL 逻辑沿用现有实现。
- **风险**：切换写文件时已读入的部分要续写而不是重下。

### C1 真机实例化契约测试（1 人日）

- **现状**：JVM 契约测试覆盖「构造器存在 / 类型已注册 / 分组成员唯一」，但按原方案 C1 要求「遍历 `ActionInfo` 全部动作断言反射构造器可解析」需要 Android `Resources`，JVM 无法实例化。
- **实现方式**：新增 `app/src/androidTest/java/.../ActionInfoContractTest`，`ApplicationProvider.getApplicationContext()` 之后遍历 `ActionType.values()`：断言 `ActionInfo.getActionInfo(type)` 非空、`getAction().getClass() == getClazz()`、卡片类非空；非卡片类型（`INNER_START` 等）沿用 JVM 测试同一份豁免表。`app/build.gradle.kts` 增加 `testInstrumentationRunner` 与 `androidx.test:runner`/`ext:junit` 依赖，执行 `:app:connectedDebugAndroidTest`。
- **验收标准**：真机上每个可拖入动作都能通过 `ActionInfo` 拿到实例；新增动作漏注册或构造器写错时测试失败（可用「故意删一个 ActionInfo 字段」自检一次）。
- **排期**：与 A 批其余项一起做，需真机在线跑一次。

### A11 模板生成（`--generate`）（1–2 人日）

- **现状**：`tools/docs/docgen.py` 只有结构 lint + SHA-256 基线 + `--check`；原方案 A11 的「模板 + 数据 + 生成」缺口，原因是仓库没有 `lang` JSON，未移植 Jinja2。
- **实现方式**：新增 `tools/docs/doc_data.json`（版本条目：标题/要点/落点）与 `tools/docs/templates/changes.md.tpl`（Python `string.Template` 占位，避免新增 Jinja2 依赖）；`docgen.py` 增加 `--generate` 输出 `CHANGES.zh.md`，`--check` 增加「生成结果与工作区文件逐字节一致」；基线与结构 lint 保留（生成物仍需人审后 `--record-sync`）。
- **验收标准**：改模板或数据后 `--generate` 得到预期文本；文件与生成结果不一致时 `--check` 报错；故意写坏数据（缺字段/重复版本）时报错并指出行号。
- **风险**：首次迁移需把现有 110 条 CHANGES 手工结构化一次，建议只把「本轮以后新增的条目」纳入数据文件，旧条目原样保留在生成物尾部（模板里加 `{{ARCHIVE}}` 段）。

---

## 三、批次 B：表达力补完（8–10 人日）

### B4 组合条件的「条件列表」针脚（3 人日）

- **现状**：组合条件用 10 个固定针脚（文本/描述/ID/类名/区域/状态/深度/子控件数/顺序/上限）AND 组合，未按原方案 B4 的「条件列表针脚（`PinList<PinMap>`，每组 = 类型 + 参数 + 值）」做。
- **实现方式**：
  1. 新增 `PinNodeFilterList extends PinList`（元素 `PinMap(PinString, PinString)`，key=条件类型名、value=参数），注册 `PinInfo` 与 `PinWidgetNodeFilterList`。
  2. `PinWidgetNodeFilterList` 打开 `NodeFilterListDialog`：类型下拉（文本/描述/ID/类名/状态/深度/子控件数）+ 参数输入 + 增删行，界面风格复用 `MultiSelectDialog`/`SelectEditTextDialog`。
  3. `FindNodeAction` 追加「条件列表」针脚（放末尾，旧任务不受影响）；运行时先由列表构造过滤器，再与固定针脚构造的过滤器 AND 合并；`NodeFilters` 增加 `fromType(String type, String value)` 工厂。
  4. NodePicker 侧复用同一对话框预填当前条件（原方案 B4 第 4 步的一致性要求）。
- **验收标准**：列表条件与等价固定针脚得到相同命中结果（同一界面两组各跑一次）；空列表等于不生效；老任务加载后新针脚为默认空；`NodeFilters.fromType` 的 JVM 单测覆盖非法类型/非法参数。
- **真机验证**：正则文本 + 可点击 + 区域组合；NodePicker 与运行期结果一致。

### B5 事件驱动等待（EventWaiter/IdleWaiter）（3 人日）

- **现状**：`WaitNodeAction` 用固定间隔轮询无障碍树 + 内容指纹判「稳定」，原方案的 `EventWaiter`（有界信箱 + 谓词过滤、谓词不在事件线程跑）与事件驱动的 `IdleWaiter` 未实现。
- **实现方式**：
  1. `MainAccessibilityService.onAccessibilityEvent` 按类型节流（窗口内容变化类事件 ≤10 次/秒）后 `EventBus.emit(EVENT_A11Y_EVENT, type, packageName, eventTime)`。
  2. 新增 `utils/tree/EventWaiter`：有界信箱（256）+ 谓词过滤放到独立单线程执行器（不在无障碍回调线程跑用户条件）+ 超时/中断；`IdleWaiter` 用事件触发采样，连续两次指纹一致判稳定。
  3. `WaitNodeAction` 默认走事件驱动（先等一次相关事件，再检查节点条件），事件静默超过 `interval` 时兜底轮询一次；「稳定」模式继续用指纹但由事件触发采样。
- **验收标准**：弹窗出现后延迟 ≤1 个事件周期（真机 <200ms）继续执行；无事件时仍按间隔兜底；停止任务立即中断且注销订阅；无障碍事件频率不因总线上钩而上升（节流后 emit 次数记日志核对）。
- **风险**：事件洪泛时不能把 UI 线程拖慢，节流与丢弃策略必须单测。

### B13 `tools/call` 结果回传（2 人日）

- **现状**：`/mcp` 的 `tools/call` 只回「已启动」，未按原方案 B13「调用 = RunTask 入口 + 结果回传」。
- **实现方式**：`tools/call` 的 `arguments` 支持两项可选：`waitMs`（0–30000，默认 0）与 `resultVariable`（变量名或 id）。`waitMs > 0` 时在 HTTP 线程上 `runnable.getDoneOrStopped().get(waitMs, MILLIS)`，结束后从 `VariableSaver` 读变量值作为 `structuredContent`；超时返回 `isError:false` + 「仍在运行」；被停止返回 stopped 标识。`runTask(task, startAction)` 需改成带 listener 的重载以拿到 runnable 引用（`MainAccessibilityService.runTask(..., ITaskListener)` 已存在）。
- **验收标准**：调用方拿得到任务写入的变量值；`waitMs` 超时不阻塞其它并发调用（并发上限仍生效）；停止任务后 `waitMs` 分支返回 stopped；JVM 单测覆盖结果 JSON 组装与参数校验（变量读取部分走真机）。
- **风险**：任务长期运行会占住一个 HTTP 处理线程，`waitMs` 上限与并发上限共同兜底。

### B15 设置声明表元数据（2 人日）

- **现状**：`SettingKeys` 只有键名常量，类型/默认值仍写在 `SettingSaver` 的 `new SettingSave<>(key, default)` 里，原方案 B15 第 1 步「类型化键声明表（分类/类型/默认值）」只完成键名收敛。
- **实现方式**：`SettingKeys` 增加 `SettingDef<T>`（key、分类枚举、默认值、`@StringRes` 标题、可选校验器），每个键一个 `SettingDef`；`SettingSaver` 的字段改为 `new SettingSave<>(def)`（`SettingSave` 增加按 def 构造的构造器）；`SettingGuardTest` 增加「字段与 def 一一对应、默认值一致、分类非空」断言。
- **验收标准**：守卫测试通过；改默认值只需改 def；无行为变化（所有键的 MMKV 键名不变）。
- **风险**：改动面覆盖 `SettingSaver` 全部 61 个字段，属机械替换，靠守卫测试兜底。

### C4 独立模型配置页（可选，建议不做）

- **现状**：OCR 检测参数入口在「工具 → 模型管理 → 点 OCR 条目」的对话框里，已经能改三参数并落盘。
- **建议**：不单独做配置页（原方案 C4 的「UI 高级选项」实质已满足）。若后续要补，在该对话框加「恢复默认」与参数说明各一行即可（0.5 人日）。

---

## 四、批次 C：P3 立项条目（20–28 人日）

> 原方案把这几项列为「价值大但成本/风险高，立项后单独排期」。以下给出立项后的落地方式与验收，供逐项决策。

### C6 执行注册表 + 观察者（5–7 人日，**建议第一个立项**）

- **现状**：运行中任务在 `MainAccessibilityService` 的 `tasks` 列表里（`getRunningTask()` 过滤已中断项）；停止走 `stopTask/stopAllTask`、音量键、悬浮窗、任务开关多处；与「是否有运行实例」相关的散点还有手动执行悬浮窗刷新、`IS_TASK_RUNNING` 查询。
- **实现方式**：
  1. 新建 `service/TaskExecutionRegistry`：以 `runId` 为键登记 `TaskExecution`（runnable、taskId、来源、开始时间、状态 `RUNNING/STOPPING/FINISHED`）；`register/unregister/snapshot` 三个入口，`MainAccessibilityService.tasks` 迁入其中。
  2. 统一停止入口走注册表；`TaskRunnable.finishOnce` 回调注册表出栈并发 `EVENT_TASK_FINISHED`（与 A10 共用）。
  3. 观察者：`ITaskExeObserver`（onStart/onStop/onFinish）注册到注册表；悬浮窗刷新、任务列表状态、调试页都订阅观察者，不再各自轮询。
  4. 可选：单任务最长运行时长（设置项）由注册表执行超时停止。
- **验收标准**：任一停止入口停止后 200ms 内注册表与 `isTaskRunning` 一致；调试快照能看到每个运行的来源、状态、耗时；音量键/悬浮窗/开关任务的既有真机行为不回归；`MainAccessibilityService` 里删除散点停止逻辑后编译与行为一致。
- **不做的事**：不引入协程/线程池重构，只做登记表与观察者。

### C2 Rhino 脚本卡（8–11 人日，需先立项 + 安全评审）

- **依赖**：C6 完成；原方案 A12 的 `registerSlimJar` 已就绪。
- **实现方式**：
  1. 依赖：`org.mozilla:rhino:1.7.15` 走 `compileOnly(files(...))` + 用 `registerSlimJar` 派生 slim jar `runtimeOnly`，剔除 `META-INF/maven`、`module-info`、源码与 `.java`。
  2. `utils/script/ScriptEngineHost`：每次执行建独立 `Context`（设定语言版本）；`ContextFactory` 覆写 `observeInstructionCount` 做「指令计数 + 截止时间 + 停止标志」中断（阈值 1 万条），超时抛脚本异常；执行结束显式 `Context.exit()`。
  3. 沙箱：`ClassShutter` 只放行 `top.bogey.touch_tool.script.api.*`、`java.lang` 基本包装类型、`com.google.gson.*`；同时用 `initSafeStandardObjects` 去掉 `Packages`、`getClass`、`java.lang.reflect`、`java.io`、`java.net` 入口，HTTP/文件/节点能力只经白名单 API 暴露。
  4. API 面（脚本可用）：读写全局变量、执行任务、日志、HTTP（包装 `HttpUtil`）、当前界面节点查询（包装 `NodeSearchUtil`，只读）、等待（受同一截止时间约束）。
  5. `ScriptAction` 卡：脚本文本、超时（默认 3 秒）、返回值输出、错误输出、else 分支；归逻辑组。
- **验收标准**：死循环脚本在超时后中止且任务线程恢复；`java.lang.Runtime.getRuntime().exec(...)`、`java.lang.Class.forName`、`new java.io.File(...)` 均被拒绝并有明确错误；简单脚本可读变量、发 HTTP、写日志；APK 体积增量 ≤1.5MB；脚本执行全程不上主线程。
- **安全评审清单**（立项前置）：白名单枚举、无反射/无文件/无进程、无 `Thread`/`Timer` 逃逸、指令与时间双上限、错误信息不回显宿主凭据。

### C5 STT 语音识别（2–3 人日）

- **依赖**：manifest 增加 `RECORD_AUDIO`，运行时权限走 `BaseActivity.requestPermission`（已具备）。
- **实现方式**：新建 `SpeechRecognizeAction`（ExecuteAction）：主线程 `SpeechRecognizer.createSpeechRecognizer` + `RecognitionListener`，任务线程 `await` 带超时；超时/停止时 `cancel()/destroy()` 并注销；参数：语言（默认系统）、最长等待（默认 10 秒）、结果数量；输出：文本、是否最终结果、错误码，失败走 else 分支。不引 vosk（离线方案作为后续可选，不阻塞本期）。
- **验收标准**：授权后能识别短句并输出文本；未授权/无网络/超时走失败分支并给出可读错误；任务停止时识别取消、连续两次调用无崩溃或残留监听；`RECORD_AUDIO` 只在动作执行时请求一次。
- **风险**：部分机型 SpeechRecognizer 需要 Google 服务；无服务时明确提示而非静默失败。

### C7 定时调度抽象 + cron（8–12 人日，分两步交付）

- **现状**：Alarm 入口集中在 `MainAccessibilityService`（`addAlarm` 三个重载 + `cancelAlarm`），调用点是 `InstantActivity`（时间/日出日落开始动作）、`SettingView`/`SystemEventReceiver`（自动备份）、`SaveImageAction`（延迟删除），精确闹钟权限检查散在各处。
- **实现方式**：
  1. **第一步（3–4 人日）调度器抽象**：`service/ScheduleManager` 收拢 `AlarmManager`（`setAlarmClock` / `setAndAllowWhileIdle` / 精确权限回退 / 开机重建），对外 `schedule(spec, atMillis)`、`cancel(key)`、`snapshot()`；把上述四处调用迁到它；`PendingIntent` 的 key 规则统一（现有 `getAlarmPendingIntent` 系列保留兼容）。
  2. **第二步（5–8 人日）cron 触发卡**：`TimedTask`（cron 文本、时区、错过策略、下次触发时间）+ `cron` 解析器（分 时 日 月 周，支持 `*`、列表、范围、步长、`?`）用 JVM 单测覆盖；`CronTriggerAction`（开始卡）按 `nextAfter(now)` 交给 `ScheduleManager`，触发后重新排下一次；Doze 下用 `setAndAllowWhileIdle` 兜底，缺精确闹钟权限时提示并降级；错过多次只补一次。
- **验收标准**：调度器抽象后现有时间/日出日落/自动备份/延迟删除行为不回归（真机逐项）；cron 解析与 `nextAfter` 的 JVM 单测覆盖边界（跨天/跨月/闰年/周序号）；重启后任务恢复、错过只补一次；常驻耗电可接受（`dumpsys alarm` 观察）。
- **风险**：Doze/厂商省电策略导致延迟，属平台限制，验收按「允许延迟，不丢触发」口径。

### C11 智能主题（3–5 人日）

- **现状**：`DynamicColor`（Material You 动态色）、`NightMode`、`DynamicColorOption` 三个设置已存在，但主题只跟固定设置走。
- **实现方式**：`utils/theme/ThemeScheduler`：策略三选（关闭/壁纸取色/时段/设备状态，多选组合），壁纸取色用 `WallpaperManager.getWallpaperColors(FLAG_SYSTEM)`（API 27+）取主色写入 `DynamicColorOption`；时段切换用 C7 的调度器（若未做 C7 则用系统 `UiModeManager` 自动夜间）；设置页只加一行「智能主题」+ 策略选择弹窗，**两套布局同步**（`view_setting.xml` 与 `layout-land`，守卫测试会拦漏改）。
- **验收标准**：换壁纸后主题色跟随（关闭策略后不再跟随）；夜间时段自动切换且不与手动夜间设置互相覆盖（以「最近一次用户手动设置为准」）；两套布局字段一致；耗电与主线程开销可忽略（取色在后台线程）。
- **风险**：部分 ROM 的壁纸取色返回空，需要回退到固定主色。

---

## 五、原方案「不做」清单（保持不做）

| 项目 | 原方案理由 | 当前结论 |
|---|---|---|
| C12 图像相似度/特征匹配（PSNR/SSIM、SIFT/ORB+RANSAC） | 需 OpenCV Java 绑定，与 JNI 路线冲突 | 保持不做；确需抗旋转找图再评估 |
| C13 RootAutomator sendevent | 设备兼容矩阵大，`GestureDescription` 已够用 | 保持不做 |
| OpenCV 插件化、Paddle Lite、YOLO NCNN、STT 插件架构 | 引擎不在仓库、成本/风险不成比例 | 保持不做；C5 只接平台 `SpeechRecognizer` |

---

## 六、排期与交付节奏建议

| 批次 | 内容 | 工作量 | 交付物 | 验收方式 |
|---|---|---|---|---|
| A（第 1 周） | A10、B3、B10、A1、C1、A11 | 4–5 人日 | 总线路由补完 + 大响应落盘 + 真机契约测试 + 文档生成 | 构建 + JVM 单测 + 真机 1 次回归（WebSocket 释放、大文件、动作实例化） |
| B（第 2–3 周） | B4、B5、B13、B15（C4 可选） | 8–10 人日 | 条件列表编辑器 + 事件驱动等待 + MCP 结果回传 + 设置声明表 | 构建 + JVM 单测（过滤构造/cron 不涉及）+ 真机 NodePicker 一致性、MCP 客户端互操作 |
| C-1（第 4–5 周） | C6 | 5–7 人日 | 执行注册表与观察者 | 真机停止入口全覆盖、调试快照 |
| C-2（第 6–8 周） | C2（含安全评审） | 8–11 人日 | 脚本卡 + 白名单沙箱 | 逃逸用例全部拒绝、死循环可中断、体积增量达标 |
| C-3（第 9 周） | C5 | 2–3 人日 | 语音识别卡 | 真机授权/未授权/超时/停止 |
| C-4（第 10–11 周） | C7 | 8–12 人日 | 调度器抽象 + cron 触发 | 现有定时不回归 + cron 单测 + 重启恢复 |
| C-5（第 12 周） | C11 | 3–5 人日 | 智能主题 | 换壁纸跟随、时段切换、两套布局一致 |

**通用验收口径**（与原方案一致）：每项交付必须包含 ①`:app:assembleDebug` 通过；②可 JVM 测的部分补单测并通过；③`CHANGES.zh.md` 记一条（含「待真机验证」清单）；④方案进度表更新；⑤不新增未立项的引擎依赖。

---

*本文档与 [AutoJs6移植落地方案.md](AutoJs6移植落地方案.md) 配套：原方案描述「做什么、为什么」，本文只描述「剩下什么、怎么做、怎么验、何时做」。*
