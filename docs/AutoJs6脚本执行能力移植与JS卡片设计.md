# AutoJs6 脚本执行能力分析与 JS 卡片设计

> 分析对象：`https://github.com/SuperMonster003/AutoJs6`（本地基线 `b95b98b`，浅克隆）
> 目标项目：TouchTool（Android / Java、ViewBinding、Material3、蓝图卡片任务引擎）
> 范围：只讨论「执行 JavaScript」相关能力；AutoJs6 的图像、OCR、UI 框架、Python/Lua/Node 等不展开
> 结论一句话：**不移植 AutoJs6 的脚本工程，只移植「解释器 + 沙箱 + 宿主能力白名单 + 结果/错误出口」这四件事**；TouchTool 已按此路线落地「脚本」卡，本文给出清单、方案与设计说明

---

## 1. AutoJs6 的 JavaScript 执行架构

### 1.1 分层总览

AutoJs6 的脚本执行不是单个类，而是一条从「脚本源」到「Rhino 运行时」再到「Android 能力」的完整管线：

```mermaid
flowchart TD
    A[脚本源 ScriptSource<br/>字符串/文件/项目/TypeScript] --> B[执行调度<br/>ScriptExecution / ScriptEngineService]
    B --> C[脚本引擎<br/>JavaScriptEngine / RhinoJavaScriptEngine]
    C --> D[Rhino Context<br/>AutoJsContext / AndroidContextFactory]
    D --> E[全局作用域 TopLevelScope<br/>标准对象 + require]
    E --> F[运行时 ScriptRuntime<br/>30+ API 对象 / 70 个 API 模块目录]
    F --> G[宿主能力<br/>无障碍、应用、文件、HTTP、UI、悬浮窗、图像...]
    C --> H[执行监听 / 控制台 / 通知栏停止]
```

这条管线对应 AutoJs6 的目录（均在 `app/src/main/java/org/autojs/autojs/`）：

| 层 | 代表类/目录 | 职责 |
| --- | --- | --- |
| 脚本源 | `script/ScriptSource.kt`、`JavaScriptSource.java`、`JavaScriptFileSource.java`、`StringScriptSource.java`、`TypeScript*` | 把字符串/文件/项目包装成可执行源，标记执行模式 |
| 执行调度 | `execution/ScriptExecution.java`、`ScriptExecutionTask.java`、`LoopedBasedJavaScriptExecution.java`、`RunnableScriptExecution.java`、`ScriptExecuteActivity.kt` | 创建引擎、设置监听、启动线程、处理循环/延迟/间隔 |
| 引擎 | `engine/ScriptEngine.java`、`JavaScriptEngine.java`、`RhinoJavaScriptEngine.kt`、`LoopBasedJavaScriptEngine.java`、`ScriptEngineManager.java` | 引擎生命周期、作用域、执行、停止、销毁 |
| Rhino 适配 | `rhino/AutoJsContext.kt`、`AndroidContextFactory.kt`、`TopLevelScope.java`、`AndroidClassLoader.kt`、`ClassFileDexer.kt`、`RhinoAndroidHelper.java` | Android 上的 Context 配置、类加载、字节码 dex 化、标准对象 |
| 运行时 | `runtime/ScriptRuntime.kt`、`ScriptBridges.kt`、`RuntimeEventLoop.kt`、`runtime/api/**` | 把 Java/Kotlin 能力装配成 JS 全局函数与对象 |
| 服务/UI | `engine/ScriptEngineService.java`、`ui/floating/controller/ScriptExecutionController.kt`、控制台 | 前台服务、通知栏停止、控制台输出、脚本编辑 |

### 1.2 脚本源与执行模式

`JavaScriptSource.java` 用位标记区分执行模式：

- `EXECUTION_MODE_UI`（`"ui"`）：脚本在主线程的 Looper 上跑，可操作界面；
- `EXECUTION_MODE_AUTO`（`"auto"`）：自动模式，执行前会 `ensureServiceStarted()` 拉起无障碍；
- `EXECUTION_MODE_JSOX`（`"jsox"`）：扩展内置对象；
- `EXECUTION_MODE_NODEJS` / `BUN` / `QUICKJS`：交给外部/插件运行时；
- `EXECUTION_MODE_RHINO`：Rhino 解释执行。

同一份「JavaScript 源码」在 AutoJs6 里可能由 Rhino、Node、Bun、QuickJS 等不同引擎执行，这是它作为「脚本 IDE」的定位决定的，也是移植时最需要剥离的部分。

### 1.3 引擎层：Rhino 的 Android 适配

AutoJs6 使用自编译的 Rhino（`libs/org-mozilla-rhino-2_0_0-SNAPSHOT.jar`，约 3.5 MB），关键点：

1. **解释模式**：`AndroidContextFactory.setupContext` 里 `isInterpretedMode = true`，即优化级别 -1。原因是 ART 不能直接加载 Rhino 优化器生成的 JVM 字节码。
2. **指令观察**：`instructionObserverThreshold = 10000`，每 1 万条指令回调一次；回调里检查线程中断并抛 `ScriptInterruptedException`，这是「死循环可停」的基础。
3. **ES6**：`languageVersion = Context.VERSION_ES6`，支持 `let/const`、箭头函数、模板字符串等。
4. **字节码 dex 化**：`ClassFileDexer.kt` 用内置 D8 / 旧版 dx 把 Rhino 运行时生成的 class 转成 dex（`JavaAdapter`、`defineClass` 等），这是 AutoJs6 自编译 Rhino 的独有能力，标准 Rhino 1.7.x 没有。
5. **独立作用域**：`TopLevelScope` 作为全局对象，`RhinoJavaScriptEngine` 负责 `WrapFactory`、`require`、模块、TypeScript 等。

`RhinoJavaScriptEngine` 的执行入口是 `doExecution(source)`：编译/预处理器 → `script.exec(context, scriptable, globalThis)`（或带 continuation 的入口）；`forceStop()` 是 `thread.interrupt()` + `runtime.cancelScriptJobs()`；`destroy()` 释放运行时。

### 1.4 运行时 API 层：能力面非常大

`runtime/ScriptRuntime.kt` 是一个 1000+ 行的装配类，暴露的 API 对象包括：

```
app console automator ui util dialogs events timers http device toaster ocr engines
threads floaty files notice sensors media images shizuku ...
```

`runtime/api/modules/` 下有 **70 个目录**（`app`、`automator`、`ui`、`floaty`、`http`、`files`、`images`、`ocr`、`sensors`、`shell`、`shizuku`、`sqlite`、`crypto`、`web`、`tasks`、`threads`、`timers`、`toast`、`tts`、`yolo`……），`runtime/api/` 下还有 50 个 Java/Kotlin 类。

`ScriptBridges.kt` 负责 JS↔Java 的调用与类型转换（`Context.javaToJS`、`NativeArray`、`JsonParser`、回调/协程调用等），并通过注解（`@ScriptInterface`、`@ScriptVariable`）标记哪些成员暴露给脚本。

### 1.5 执行生命周期与停止

- `ScriptEngineService` 是前台服务，持有 `ScriptEngineManager`、全局控制台和 `ScriptExecutionObserver`；通知栏提供「停止」入口。
- `ScriptEngineManager` 维护所有引擎，`stopAll()` 逐个 `forceStop()`。
- `LoopedBasedJavaScriptExecution` 负责循环次数、延迟、间隔：脚本可以在主 Looper 上反复执行，直到 `loopTimes` 用完或用户停止。
- **没有硬超时**：引擎与执行层都没有「最长执行时间」概念；用户不点停止，脚本可以一直跑。这与 AutoJs6「脚本 IDE」的定位一致，但与任务卡片需要「有界执行」的诉求不同。

### 1.6 UI 与开发体验

AutoJs6 的脚本体验还包括：代码编辑器、控制台、悬浮窗、通知栏、脚本文件/项目管理、TypeScript 编译、`require` 模块、脚本打包/加密等。这些是「脚本工程」能力，不是「执行一段 JS」的最小必需项。

### 1.7 Android 平台相关适配（不可直接照搬）

| 适配 | 作用 | 对 TouchTool 的含义 |
| --- | --- | --- |
| 自编译 Rhino 2.0 + `ClassFileDexer` | 支持 `JavaAdapter`/`defineClass` 生成类 | 我们不需要 JavaAdapter；用标准 Rhino 1.7.15 + 解释模式即可 |
| 自编译 Rhino 的 `AutoJsContext`/`TopLevelScope` | 多引擎共享 Context、continuation、模块 | 单卡片单次执行，不需要 |
| `AndroidClassLoader` + 运行时 D8 | 加载 jar/插件/生成类 | 不移植 |
| 70 个 API 模块 | 全量自动化能力 | 只取白名单子集 |
| 多运行时（Node/Bun/QuickJS/Python/Lua） | 多语言脚本 | 不移植 |

### 1.8 与 TouchTool 的模型差异

| 维度 | AutoJs6 | TouchTool |
| --- | --- | --- |
| 执行单元 | 一个脚本文件/项目，长生命周期 | 蓝图里一张卡，任务线程里的一个同步动作 |
| 线程模型 | 独立脚本线程 + Looper（UI 模式在主线程） | 任务线程池（`tt-pool-*`），动作同步执行 |
| 停止 | 通知栏/悬浮窗停止，线程中断 | `TaskRunnable` 停止标志 + 线程中断 + 指令观察器 |
| 结果 | 控制台输出/脚本返回值（弱约定） | `返回值`/`错误输出` 针脚 + 执行/未达成出口 |
| 能力面 | 70 个模块，几乎覆盖整个 App | 只保留变量/任务/日志/HTTP/节点查询/等待 |

这个差异决定了：**照搬 AutoJs6 的引擎/运行时不可行，也没有必要；正确做法是把「JS 执行」抽象成一个有界、可审计的动作。**

---

## 2. 可移植功能清单

结论分四类：**已移植 / 建议移植 / 参考即可 / 不移植**。依赖列只列直接影响。

### 2.1 P0：执行内核（已移植）

| 编号 | 功能模块 | AutoJs6 位置 | 层级 | 核心职责 | 依赖 | 结论 |
| --- | --- | --- | --- | --- | --- | --- |
| P0-1 | Rhino 解释执行 | `rhino/AndroidContextFactory.kt`、`RhinoJavaScriptEngine.kt` | 引擎 | 在 ART 上解释执行 ES6 脚本 | Rhino jar | 已移植（`ScriptEngineHost`，显式 `-1` + ES6） |
| P0-2 | 独立 Context/作用域 | `RhinoJavaScriptEngine`、`TopLevelScope` | 引擎 | 每次执行互不污染 | Rhino | 已移植（每次 `enterContext` + `initSafeStandardObjects`） |
| P0-3 | 指令上限 | `instructionObserverThreshold=10000` | 引擎 | 拦截死循环 | Rhino `ContextFactory` | 已移植（1 万条阈值） |
| P0-4 | 时间上限 | AutoJs6 无（用户手动停） | 执行 | 卡片必须有界 | `System.currentTimeMillis` | 已在 TouchTool 侧新增（默认 3 秒） |
| P0-5 | 停止标志 | `AndroidContextFactory.observeInstructionCount` + 线程中断 | 引擎 | 任务停止时中止脚本 | `TaskRunnable` | 已移植（停止/超时双检查） |
| P0-6 | 能力白名单 | 全量 Runtime API | 运行时 | 只暴露必要宿主能力 | 无 | 已按白名单裁剪（`ScriptApi`） |
| P0-7 | 结果/错误出口 | 控制台/监听器 | 执行 | 把执行结果交给任务图 | 无 | 已移植（返回值/错误输出/执行/未达成） |

### 2.2 P1：宿主能力子集（已移植）

| 编号 | 功能模块 | 对应 AutoJs6 | 层级 | 核心职责 | 依赖 | 结论 |
| --- | --- | --- | --- | --- | --- | --- |
| P1-1 | 读写全局变量 | `runtime/api` 变量相关 | 运行时 | 与任务变量互通 | `VariableSaver` | 已移植（字符串形式，`getVariable`/`setVariable`） |
| P1-2 | 按 id/标题执行任务 | `engines`/任务 API | 运行时 | 脚本触发其它任务 | `TaskSaver`、无障碍服务 | 已移植（主线程启动，5 秒等待） |
| P1-3 | 写任务日志 | `console` | 运行时 | 脚本输出可追溯 | `TaskRunnable.addLog` | 已移植 |
| P1-4 | HTTP GET/POST | `http` | 运行时 | 访问接口 | `HttpUtil` | 已移植（超时受卡片剩余时间约束） |
| P1-5 | 只读节点查询 | `automator`/`selector` | 运行时 | 读取界面文本 | `NodeSearchUtil` | 已移植（返回 JSON 文本，最多 50 条） |
| P1-6 | 可中断等待 | `threads`/`sleep` | 运行时 | 长脚本可响应停止 | 截止时间 | 已移植（`api.sleep`，50ms 粒度） |
| P1-7 | 沙箱黑名单 | `ClassShutter`/安全标准对象 | 引擎 | 禁止反射/文件/进程 | Rhino | 已移植（只放行 API 包、gson、java.lang 包装） |

### 2.3 P2：编辑体验（本次补齐）

| 编号 | 功能模块 | 对应 AutoJs6 | 层级 | 核心职责 | 依赖 | 结论 |
| --- | --- | --- | --- | --- | --- | --- |
| P2-1 | 全屏脚本编辑器 | 代码编辑器 | UI | 等宽、长脚本可编辑 | `ScriptEditDialog` | 已移植（本次新增） |
| P2-2 | 只读试运行 | 控制台/运行 | UI | 不跑整个任务也能验证脚本 | `ScriptEngineHost` + 只读 `ScriptApi` | 已移植（5 秒上限） |
| P2-3 | 插入示例 | 代码模板 | UI | 降低上手成本 | 字符串资源 | 已移植 |
| P2-4 | 语法错误可读化 | 异常格式化 | UI | 指出行号/错误 | Rhino 异常 | 已由 Rhino + 结果面板覆盖 |
| P2-5 | 脚本文件导入/导出 | 脚本文件管理 | UI | 复用已有 `.js` | SAF | 未做，建议下一步 |
| P2-6 | 语法高亮/行号 | 编辑器 | UI | 提升可读性 | 无 | 未做，收益/成本待评估 |
| P2-7 | 控制台面板 | 控制台 | UI | 查看多次运行日志 | 日志系统 | 未做，现有任务日志可替代 |

### 2.4 不移植清单（明确边界）

| 模块 | 原因 |
| --- | --- |
| 全量 `ScriptRuntime` 的 70 个 API 模块（UI、悬浮窗、图像、OCR、Shell、Shizuku、传感器、SQLite、YOLO…） | 攻击面过大；与 TouchTool 的原生卡片能力重复；授权/权限模型不同 |
| `require`/CommonJS/TypeScript 编译/项目打包 | 卡片只需要一段脚本，不需要工程体系 |
| Node/Bun/QuickJS/Python/Lua 运行时 | 多引擎会显著增加包体与生命周期复杂度 |
| Rhino 的 `JavaAdapter`/`defineClass`/运行时 D8 | 标准 Rhino 不需要；放开会直接破坏沙箱 |
| 脚本编辑器/控制台/悬浮窗整套 UI | 与蓝图卡片交互模型不一致 |
| 脚本加密/市场/插件 | 与本次目标无关 |

### 2.5 依赖关系

```mermaid
flowchart LR
    A[rhino-1.7.15.jar] --> B[ScriptEngineHost]
    B --> C[ScriptAction]
    B --> D[ScriptEditDialog 试运行]
    E[ScriptApi] --> C
    E --> D
    F[TaskRunnable] --> C
    G[VariableSaver/TaskSaver] --> E
    H[HttpUtil] --> E
    I[NodeSearchUtil] --> E
    C --> J[ActionType / ActionInfo / ActionMap / strings]
    C --> K[PinWidgetString 脚本分支]
    K --> D
```

---

## 3. 移植方案建议

### 3.1 总体策略

**移植「能力」，不移植「工程」。**

- 直接复用 Rhino 1.7.15（MPL 2.0，与 TouchTool 的 GPLv3 兼容），不引入 AutoJs6 的自编译 Rhino 与 D8 链路；
- 把 AutoJs6 的引擎/运行时思想抽成两个边界清晰的类：`ScriptEngineHost`（引擎与沙箱）与 `ScriptApi`（宿主能力白名单）；
- 卡片只负责「取脚本文本 → 执行 → 写结果针脚 → 选出口」，不把脚本生命周期扩散到任务引擎；
- 参考 AutoJs6 的「指令观察器 + 解释模式」组合，这是 Android 上最关键的工程经验。

### 3.2 分阶段路径

| 阶段 | 内容 | 状态 | 验收 |
| --- | --- | --- | --- |
| P0 内核 | Rhino 依赖、解释模式、ES6、指令/时间/停止三上限、白名单沙箱、JVM 逃逸测试 | 已完成 | 12 项 JVM 测试全绿 |
| P1 能力 | `ScriptApi` 变量/任务/日志/HTTP/节点/等待；`ScriptAction` 针脚与出口；卡片注册 | 已完成 | 真机试运行返回 1、日志正确 |
| P2 体验 | 全屏等宽编辑器、示例、只读试运行、错误面板；`return` 语义；`sleep` 命名修正 | 已完成 | 真机编辑 + 试运行通过 |
| P3 扩展 | 脚本文件导入/导出、语法高亮、控制台面板、类型化变量 | 未做 | 按需排期 |
| 不做 | 全量 Runtime、Node/QuickJS/Python/Lua、require/TS、UI 脚本 | 明确不做 | — |

### 3.3 关键技术决策

| 决策 | 选择 | 理由 |
| --- | --- | --- |
| 引擎版本 | Rhino 1.7.15 vendored | 体积约 1.4MB；API 稳定；不需要 JavaAdapter；避免自编译 Rhino 的维护成本 |
| 优化级别 | 显式 `-1`（解释执行） | ART 不能加载 Rhino 生成的 JVM 字节码；默认级别 0 在真机有失败风险 |
| 语言版本 | `VERSION_ES6` | `let/const`、箭头函数、模板字符串可用；不承诺 async/await |
| 返回值 | 包一层 IIFE 支持顶层 `return` | 卡片语义清晰；行号不偏移（前缀与首行同一行） |
| 线程 | 任务线程同步执行 | 动作本来就不在主线程；避免「脚本先结束、任务线程才 await」的竞态 |
| 能力面 | 只读优先、写操作最小化 | 变量/任务/HTTP 是任务自动化的刚需；文件/进程/反射一律不给 |
| 试运行 | 只读 `ScriptApi`，5 秒上限 | 编辑期不产生写变量/执行任务/POST 等副作用 |
| 针脚类型 | 复用 `PinString`，不新增子类型 | 避免旧任务反序列化迁移；用 `ScriptAction.getScriptPin()` 识别 |
| 超时 | 默认 3 秒，可改；HTTP 超时取剩余时间 | 任务卡必须有界；网络调用不能突破卡片截止时间 |

### 3.4 风险与规避

| 风险 | 说明 | 规避 |
| --- | --- | --- |
| 沙箱逃逸 | Rhino 的 Java 互操作是主要攻击面 | `initSafeStandardObjects` + `ClassShutter` 白名单；禁止 `Packages`/`getClass`；JVM 测试覆盖 11 类逃逸 |
| 绑定对象方法暴露 | `api.getClass()` 被 ClassShutter 拦；`api.wait()` 会解析到 `Object.wait` 并抛 `IllegalMonitorStateException` | 已验证；API 方法避开 `Object` 同名方法（`wait` → `sleep`） |
| 死循环/CPU 滥用 | 纯 JS 死循环 | 1 万条指令观察器 + 截止时间 + 停止标志 |
| 原生阻塞 | `HttpUtil` 等原生调用不响应指令观察器 | HTTP 超时取卡片剩余时间，调用后 `checkStop()`；文档标注 |
| Rhino CVE | 依赖库漏洞 | 锁定 1.7.15；升级需重跑沙箱测试 |
| ES6 不完整 | Rhino 1.7.15 无 async/await、模块 | 文档写明；示例只用已支持语法 |
| 密钥/脚本泄露 | 脚本文本随任务明文存储 | 敏感脚本建议用「加密任务包」（`.ttp`）导出；日志不回显脚本内容 |
| 包体 | Rhino 1.4MB 进 dex | 已接受；后续可用 R8 裁剪或按需拆分 |
| 许可 | AutoJs6 为 MPL 2.0，TouchTool 为 GPLv3 | MPL 2.0 与 GPLv3 兼容；如复制 AutoJs6 源文件需保留 MPL 声明；本实现为独立实现，仅参考设计 |

### 3.5 验收标准

1. JVM 单测覆盖：普通脚本、绑定调用、死循环、超时、停止、语法错误、空脚本、ES6、函数体 `return`、沙箱逃逸（程序/函数体两种模式）。
2. 真机：编辑器插入示例 → 试运行返回 `1`、日志 `当前值：0`、耗时可见；任务停止能中止死循环。
3. 卡片：成功走「执行」，失败/超时走「未达成」，`返回值`/`错误输出` 正确；停止时不写结果。
4. 文档：卡片说明、UI 组件说明、变更记录同步。

---

## 4. 新卡片设计说明

### 4.1 定位与边界

「脚本」卡是蓝图里的一个**同步动作**：收到执行信号 → 在任务线程里跑一段 JS → 把结果写到输出针脚 → 按成功/失败选择出口。它不是脚本 IDE，不提供工程、文件树、多脚本、require、UI 脚本。

### 4.2 卡片组成

| 针脚 | 方向 | 类型 | 说明 |
| --- | --- | --- | --- |
| 执行 | 输入 | 执行 | 触发脚本 |
| 脚本文本 | 输入 | 文本（多行） | JavaScript 源码；右侧铅笔按钮打开编辑器 |
| 超时（秒） | 输入 | 整数（隐藏） | 默认 3；展开卡片可见 |
| 返回值 | 输出 | 文本 | `return` 的字符串形式；无返回为空/undefined |
| 错误输出 | 输出 | 文本 | 语法错误、运行错误、超时/停止原因 |
| 执行 | 输出 | 执行 | 成功出口 |
| 未达成 | 输出 | 执行 | 失败/超时出口；任务被停止时两个出口都不走 |

卡片外观：标题「脚本」+ 图标 `icon_function`；`脚本文本` 行内可快速编辑（最多 10 行），铅笔按钮进入全屏编辑器；`超时` 默认隐藏（符合项目「按展开状态收起输出/低频针脚」的约定）。

### 4.3 组件架构

```mermaid
classDiagram
    class ScriptAction {
        +Pin scriptPin
        +Pin timeoutPin
        +Pin resultPin
        +Pin errorPin
        +Pin elsePin
        +execute(TaskRunnable, Pin)
        +getScriptPin() Pin
    }
    class ScriptEngineHost {
        +execute(script, bindings, timeoutMs, stopped) Result
        +executeFunction(script, bindings, timeoutMs, stopped) Result
    }
    class ScriptApi {
        +log(text)
        +getVariable(key) String
        +setVariable(key, value) boolean
        +runTask(key) boolean
        +httpGet(url) String
        +httpPost(url, body) String
        +queryNodesByText(pattern, limit) String
        +queryNodesById(pattern, limit) String
        +sleep(millis)
        +preview(timeoutMs, logger) ScriptApi
    }
    class ScriptEditDialog {
        +show(onDismiss)
        -test()
    }
    class PinWidgetString {
        -initScript()
    }
    ScriptAction --> ScriptEngineHost
    ScriptAction --> ScriptApi
    ScriptEditDialog --> ScriptEngineHost
    ScriptEditDialog --> ScriptApi
    PinWidgetString --> ScriptEditDialog
```

### 4.4 交互流程

正常执行：

```mermaid
sequenceDiagram
    participant Task as 任务线程
    participant Action as ScriptAction
    participant Host as ScriptEngineHost
    participant Rhino as Rhino Context
    participant Api as ScriptApi
    participant Pins as 输出针脚
    Task->>Action: execute(runnable, pin)
    Action->>Action: 读取脚本文本/超时
    Action->>Host: executeFunction(text, {api}, timeout, isInterrupt)
    Host->>Rhino: 解释执行（指令观察器 1 万条）
    Rhino->>Api: api.* 调用（受白名单限制）
    Rhino-->>Host: 返回值或异常
    Host-->>Action: Result(value, error)
    Action->>Pins: 写返回值/错误输出
    alt error == null
        Action->>Task: executeNext(outPin)
    else error != null
        Action->>Task: 日志 + executeNext(elsePin)
    end
```

编辑/试运行：

```mermaid
flowchart LR
    A[点脚本文本的铅笔] --> B[ScriptEditDialog]
    B --> C[插入示例 / 直接输入]
    C --> D[试运行]
    D --> E[只读 ScriptApi + 5 秒上限]
    E --> F[结果面板：返回值/错误/耗时/日志]
    F --> G[保存 → 回写针脚]
```

停止语义：任务停止时 `isCurrentInterrupt()` 为真，`ScriptAction` 直接返回，不写结果针脚、不走出口；Rhino 的观察器会在下一个 1 万条指令边界抛错结束。

### 4.5 UI 布局

**卡片内**（蓝图）：标题行（脚本 + 工具按钮）→ 执行输入 → 脚本文本行（输入框 + 铅笔按钮 + 复制按钮）→ 超时行（展开时）→ 返回值/错误输出 → 执行/未达成输出。

**编辑器**（全屏 `AlertDialog`，铺满窗口、键盘 `adjustResize`）：

```
┌──────────────────────────────────────────────┐
│  ✕   编辑脚本                             保存 │
├──────────────────────────────────────────────┤
│ Rhino 沙箱 · ES6 · 用 return 返回结果          │
│ ┌──────────────────────────────────────────┐ │
│ │ // 读取全局变量「计数」，加一后返回          │ │
│ │ const n = Number(api.getVariable("计数")… │ │
│ │ api.log(`当前值：${n}`);                  │ │
│ │ return String(n + 1);                     │ │
│ │                                          │ │
│ └──────────────────────────────────────────┘ │
│ [插入示例] [试运行]                            │
│ 试运行最多 5 秒；只读沙箱：不能写变量、执行任务或发 POST │
│ ┌── 结果（默认隐藏）────────────────────────┐ │
│ │ 返回值：1                                  │ │
│ │ 耗时 37 ms                                 │ │
│ │ 日志：当前值：0                             │ │
│ └──────────────────────────────────────────┘ │
└──────────────────────────────────────────────┘
```

设计取舍：

- 等宽字体 + 深色/浅色跟随主题，贴近代码阅读；
- 保存/关闭在顶栏，示例/试运行放底部拇指可达区；
- 结果面板按需出现，失败用 `colorError`，成功用 `colorOnSurface`；
- 不使用语法高亮（首版成本/收益不划算），错误靠 Rhino 行号 + 结果面板定位。

### 4.6 JS 执行方式

引擎宿主（`ScriptEngineHost`）关键片段：

```java
@Override
protected Context makeContext() {
    Context context = super.makeContext();
    context.setInstructionObserverThreshold(10_000); // 死循环拦截
    context.setOptimizationLevel(-1);                // ART 不能加载生成的 JVM 字节码
    context.setLanguageVersion(Context.VERSION_ES6);
    return context;
}

public static Result executeFunction(String script, Map<String, Object> bindings,
                                     long timeoutMs, BooleanSupplier stopped) {
    // 函数体模式：顶层 return 合法；行号不偏移
    return run("(function(){" + script + "\n})()", bindings, timeoutMs, stopped);
}
```

沙箱边界（`run` 内）：

```java
context.setClassShutter(new SafeShutter());       // 只放行 script.api.*、gson、java.lang 包装
Scriptable scope = context.initSafeStandardObjects(); // 去掉 Packages/getClass/JavaImporter/JavaAdapter
```

卡片执行（`ScriptAction`）：

```java
long timeoutMs = Math.max(timeout.intValue(), 1) * 1000L;
ScriptApi api = new ScriptApi(runnable, deadline, runnable::isCurrentInterrupt);
ScriptEngineHost.Result result = ScriptEngineHost.executeFunction(
        script.getValue(), Map.of("api", api), timeoutMs, runnable::isCurrentInterrupt);
if (runnable.isCurrentInterrupt()) return;
resultPin.getValue(PinString.class).setValue(result.value == null ? "" : result.value);
errorPin.getValue(PinString.class).setValue(result.error == null ? "" : result.error);
if (result.success()) executeNext(runnable, outPin);
else { runnable.addLog(...); executeNext(runnable, elsePin); }
```

试运行（`ScriptEditDialog`）：

```java
ScriptApi api = ScriptApi.preview(5000, logs::add);       // 只读：不写变量/不跑任务/不 POST
ScriptEngineHost.executeFunction(script, Map.of("api", api), 5000, cancelled::get);
```

### 4.7 安全边界

| 威胁 | 控制 |
| --- | --- |
| 反射/类加载 | `initSafeStandardObjects` 无 `Packages`、`getClass`、`JavaImporter`、`JavaAdapter`；`ClassShutter` 只放行 `top.bogey.touch_tool.script.api.*`、`com.google.gson.*`、`java.lang` 包装类型 |
| 文件/进程/原生网络 | 不暴露 `java.io`/`java.net`/`Runtime`/`ProcessBuilder`；HTTP 只能走宿主的 `HttpUtil` |
| 宿主对象泄漏 | 绑定对象必须是白名单包内的类；`ScriptApi` 只暴露基本类型方法，不返回 `TaskRunnable`/`Task`/`Variable` |
| 死循环/CPU | 1 万条指令观察器；截止时间；任务停止标志 |
| 阻塞调用 | `api.sleep` 50ms 粒度检查；HTTP 超时取剩余时间；`checkStop()` 前后各一次 |
| 编辑期副作用 | 试运行使用只读 API：拒绝 `setVariable`/`runTask`/`httpPost`，只允许读变量、GET、日志、查询、等待 |
| 凭据回显 | 错误信息只来自 Rhino/脚本，不回显宿主密钥；日志不打印脚本全文 |
| 存量任务 | 不新增针脚子类型，脚本针脚仍是 `PinString`，旧任务无需迁移 |

安全评审时验证过的逃逸尝试（前 8 项由 JVM 单测覆盖，后 2 项为绑定对象方法的探针验证）：

```
new java.io.File('/etc/passwd')
java.lang.System.exit(0)
java.lang.Runtime.getRuntime().exec('ls')
java.lang.Class.forName('java.lang.Runtime')
Packages.java.io.File
new java.net.URL('http://x')
this.getClass()
load('file:///etc/passwd')
api.getClass() / api.class          → Access to Java class "java.lang.Class" is prohibited
api.wait(1) / api.notify()          → IllegalMonitorStateException（Object.wait 不可作为脚本 API）
```

### 4.8 错误与停止语义

| 场景 | 行为 |
| --- | --- |
| 语法错误 | `error` 为 Rhino 信息（含行号），写 `错误输出`，走「未达成」 |
| 运行异常 | 同上；`返回值` 清空 |
| 超时 | 观察器抛 `脚本执行超时`，走「未达成」 |
| 指令超限 | 观察器抛错，走「未达成」 |
| 任务停止 | 直接返回，不写针脚、不走出口 |
| 空脚本 | `脚本为空`，走「未达成」 |
| 没有 `return` | 成功，`返回值` 为 `undefined`（编辑器显示「无返回值」） |

### 4.9 与 AutoJs6 的差异

| 能力 | AutoJs6 | 本卡片 |
| --- | --- | --- |
| 执行时长 | 无硬超时，手动停 | 默认 3 秒 + 指令上限 |
| 结果 | 控制台为主 | 返回值/错误针脚 + 双出口 |
| 能力面 | 70 个模块 | 7 类白名单能力 |
| 脚本来源 | 文件/项目/字符串/多语言 | 卡片内文本（后续可加文件导入） |
| 线程 | 独立脚本线程/Looper | 任务线程同步 |
| UI | 编辑器/控制台/悬浮窗 | 卡片内编辑 + 全屏编辑器 + 只读试运行 |

---

## 5. 验证与落地状态

### 5.1 代码索引

| 文件 | 作用 |
| --- | --- |
| `app/libs/rhino-1.7.15.jar` | Rhino 引擎（vendored） |
| `app/src/main/java/top/bogey/touch_tool/utils/script/ScriptEngineHost.java` | 引擎宿主、沙箱、三上限、`execute`/`executeFunction` |
| `app/src/main/java/top/bogey/touch_tool/script/api/ScriptApi.java` | 宿主能力白名单、只读试运行 |
| `app/src/main/java/top/bogey/touch_tool/bean/action/logic/ScriptAction.java` | 卡片动作、针脚、出口 |
| `app/src/main/java/top/bogey/touch_tool/ui/blueprint/selecter/select_script/ScriptEditDialog.java` | 全屏编辑器、试运行 |
| `app/src/main/res/layout/dialog_script_edit.xml` | 编辑器布局 |
| `app/src/main/java/top/bogey/touch_tool/ui/blueprint/pin_widget/PinWidgetString.java` | 脚本针脚分支与铅笔按钮 |
| `app/src/main/res/values/task_strings.xml` | 卡片与编辑器文案 |
| `app/src/test/java/top/bogey/touch_tool/utils/script/ScriptEngineHostTest.java` | 12 项 JVM 测试 |
| `app/src/androidTest/java/top/bogey/touch_tool/bean/action/logic/ScriptActionDeviceTest.java` | 3 项真机执行契约（结果/错误/停止） |
| `app/src/androidTest/java/top/bogey/touch_tool/bean/action/logic/ScriptLinkDeviceTest.java` | 2 项任务代码注入整链路（成功/未达成分支） |
| `app/src/androidTest/java/top/bogey/touch_tool/bean/action/CardSmokeDeviceTest.java` | 6 项纯逻辑卡片行为冒烟 + 连线按需计算 |
| `app/src/androidTest/java/top/bogey/touch_tool/bean/action/CardSmokeIoDeviceTest.java` | 4 项 I/O/设备卡片行为冒烟 |
| `app/src/androidTest/java/top/bogey/touch_tool/bean/action/AllCardsMountDeviceTest.java` | 232 张卡片全量挂载（真机主线程建卡） |

### 5.2 测试结果

- **JVM**：`ScriptEngineHostTest` 12 项全绿（普通脚本、绑定、死循环、超时、停止、语法错误、空脚本、ES6、函数体 `return`、函数体沙箱、程序模式逃逸）。
- **真机**：Redmi K70（23113RKC6C，Android 17）安装 debug APK；在「JS」任务里新增脚本卡，编辑器插入示例并试运行：
  - 返回值：`1`
  - 耗时：`36–37 ms`
  - 日志：`当前值：0`
  - 同时验证了 `const`、模板字符串、`api.getVariable`、`api.log`、顶层 `return`、只读沙箱与错误面板（先插入未转义示例时正确报 `ReferenceError: "计数" is not defined`，说明行号与错误回显可用）。
- **真机 instrumented test**：`ScriptActionDeviceTest` 3/3 通过（结果 `42` 写入返回值、运行错误写入错误针脚、任务停止时不写结果），直接覆盖 `ScriptAction` 在 ART 上的执行体；`DisplayContractTest` 的 2 项因本机无 Root/Shizuku 显示通道按 assumption 跳过（非失败）。
- **整链路手动验证**：在真机任务 `LINK` 中手工连「手动执行 → 脚本」，保存后点运行：
  - 成功脚本 `return 42`：任务日志为 `[1] 手动执行`、`[2] 脚本`，脚本卡返回值 `42`、错误为空；
  - 失败脚本 `return missingVariable`：脚本卡返回值为空、错误为 `ReferenceError: "missingVariable" is not defined. (script#1)`，日志出现「脚本执行失败」，并把 `未达成` 连到 `输出日志` 时日志里出现 `[3] 输出日志`，证明未达成分支被执行。
  - 任务日志直接读自 `cache/log/<taskId>`（MMKV 风格 UTF-16），不是只看界面提示。
- **任务代码注入整链路**：`ScriptLinkDeviceTest` 2/2 通过（成功走 `执行`、失败走 `未达成`，两个下游脚本只跑对应一个），覆盖 `TaskCode.dump → apply` 后连线恢复与分支路由。
- **卡片冒烟**：`CardSmokeDeviceTest` 6/6、`CardSmokeIoDeviceTest` 4/4 通过，覆盖数值加/乘/除/模/比较/表达式、文本拼接/替换/截取/分割、布尔组合/非、JSON 解析、列表/字典构造、条件分支、延时、日志、文件写读存在删除、写剪贴板、日期/时间/电量、坐标/区域偏移，以及一条「手动执行 → 输出日志 ← 对象转文本 ← 数值相加」的按需计算任务。
- **全部卡片**：`ActionInfoContractTest` 覆盖 236 种动作的真机实例化与 JSON 往返；新增 `AllCardsMountDeviceTest` 在真机主线程把 232 张卡片（4 个非卡片动作除外）逐一建视图，全部成功（约 250 秒）。
- **真机发现并修复**：`GetBatteryStatusAction` 在 `TaskInfoSummary` 尚未收到电量广播时对 `BatteryInfo` 空引用，补空值保护；其余冒烟失败均为测试环境/语义预期，不是产品缺陷（见 5.3）。
- **构建**：`:app:testDebugUnitTest`、`:app:assembleDebug` 通过；新增 5 个真机测试类逐类通过（全量同进程套件在本机偶发 instrumentation 启动后不进用例，改用逐类运行取证）。APK 增量约 1.4MB（Rhino jar 直接进 dex，方案文档原估 ≤1.5MB）。

### 5.3 已知缺口

1. **行为覆盖边界**：236 种动作已做真机实例化、JSON 往返与建卡冒烟，但逐卡行为只覆盖 21 种纯逻辑/I/O 卡与脚本/条件分支；点击、应用、OCR、网络、传感器、Shell 等卡需要外部能力或真实交互，仍以各自文档/手工任务验收。全量建卡测试约 250 秒，未放进每次提交的快速门禁。
2. **ES6 不完整**：无 `async/await`、模块、类字段等；文档已写明。
3. **无脚本文件导入/导出**、无语法高亮、无独立控制台。
4. **HTTP 阻塞**：`HttpUtil` 调用期间不能响应停止，只受剩余超时约束。
5. **gson 在白名单内**：当前没有可达的 gson 实例，属于预留；后续若收紧白名单需重新评审。
6. **个别卡片的既定约束**：子串卡按 1 基、含首含尾取子串（`1..4` 得 `abcd`）；读剪贴板卡依赖保活悬浮窗获得焦点（Android 10+ 限制），无悬浮窗时按设计返回 `null`；动态针脚卡建卡必须在有 Looper 的主线程进行。

---

## 6. 附录：AutoJs6 证据索引

| 主题 | 文件 |
| --- | --- |
| Rhino 解释模式/ES6/指令观察 | `app/src/main/java/org/autojs/autojs/rhino/AndroidContextFactory.kt` |
| Rhino 引擎入口/停止/销毁 | `app/src/main/java/org/autojs/autojs/engine/RhinoJavaScriptEngine.kt` |
| 执行调度 | `app/src/main/java/org/autojs/autojs/execution/LoopedBasedJavaScriptExecution.java`、`ScriptExecution.java` |
| 引擎管理 | `app/src/main/java/org/autojs/autojs/engine/ScriptEngineManager.java`、`ScriptEngineService.java` |
| 运行时装配 | `app/src/main/java/org/autojs/autojs/runtime/ScriptRuntime.kt`、`ScriptBridges.kt` |
| 脚本源/执行模式 | `app/src/main/java/org/autojs/autojs/script/JavaScriptSource.java` |
| Android 字节码 dex 化 | `app/src/main/java/org/autojs/autojs/rhino/ClassFileDexer.kt` |
| Rhino 版本/裁剪 | `app/build.gradle.kts`（`rhinoJar`、`slimRhinoJar`）、`libs/org-mozilla-rhino-2_0_0-SNAPSHOT.jar` |
| 许可 | `LICENSE`（MPL 2.0） |

> 说明：AutoJs6 仍在快速演进（多引擎、TypeScript、Node 项目等），本文结论绑定本地基线 `b95b98b`；升级基线后需重新核对引擎与 API 层。
