# R16 模块接口与验证边界

## 执行路径与拒绝位置

`tools/bench/engine_matrix.py` 从 ActionType、ActionInfo、ActionAdapters 生成[路径表](actions.md)和 [ExecutionCapability.java](../../../../app/src/main/java/top/bogey/touch_tool/runtime/engine/ExecutionCapability.java)。生成时对比 Rust 的业务针脚数与公式类型。运行时以类型名与实际实现类匹配，派生实现和未知类型保持 Java。生成器不改变反射构造、针脚顺序或任务 JSON。候选开关只影响后续启动，正式默认 Java。

| 预检与调用 | 责任范围 | 首个拒绝位置与释放 |
|---|---|---|
| Task.execute → EngineSession.open | 调度线程冻结配置、选定路径，发出一次启动回调 | 入口或原生能力不满足时在首步前选择 Java。已领取的原生分支不能按普通任务重跑 |
| TaskFrames.prepare → FramePlan | 检查任务树、作用域、原始连线、动作实现、入口和执行出口，绑定工作副本 | 递归、深度超限、未适配叶子、实时子任务等在启动前拒绝。每个控制帧保留源码索引 |
| DelayGraph → DelayContext | 顺序链的固定等待与单步业务 | 动态或已连数据针脚不满足白名单时回退。等待期间不占 JNI 栈 |
| ComputeContext → touch-compiler → touch-runtime | 闭合单循环的局部数值槽、纯公式和变量写入 | 非局部值、监听、调试、可变集合、多层公式及不兼容的操作数在首步前拒绝。轨迹在原任务线程提交 |
| TaskSnapshot → PlanCache → RustHandle | 只读版本包含精确 TTD1、入口、语义、能力和出口。共享计划上限 16 MiB | 版本不一致不复用。旧租约由最后使用者释放。原生表先摘除再在锁外析构 |
| BusinessAction → BusinessCall → AdapterRequest | 调度线程登记，异步生产者只交回结果，调度线程消费 | 身份不符、重复与迟到只丢弃本次结果。已提交后不整图回放。详见[请求收尾](requests.md) |
| TaskRunnable → LogSaver、VariableChangeBus | 保持运行副本、通知和父子日志顺序 | 日志正文与计数分开确认。拒写按同编号重试，耗尽保留故障分类，绝不重发业务。见[日志故障](detail/README.md) |

纯计算、控制帧和顺序 VM 的真实执行见[固定基准](baseline/README.md)、[并行与单实例链](requests.md)和[事件复核](causal/README.md)。外部等待包含在对应业务总耗时内。仅在隔离测试采集逐事件序列。常规运行不保存测试输入、位图或回执正文。

## A7 失败边界

- [原生契约测试](pilot1/contract.log.gz)加载一个不存在的库并拒绝协议版本 2，另有[协议与入口负向样本](preflight/README.md)。`EngineFallbackDeviceTest` 在原生能力关闭时启动同一条三步任务，确认一次回调、一次 Java 运行和零原生运行。
- [权限与派发故障](pilot2/failure.log.gz)包含在已登记的提交点抛出 SecurityException 的受控替身。未变更手机授权。记录动作、路径、代次、请求序号、结果未知、可能已经产生外部影响和剩余请求数，注入的异常正文不进入用户日志。明确失败、类型不符、过期出口、回执取消同样不重放。每次收尾一次，活跃句柄恢复基线。
- 缺库使用加载器真实失败和能力关闭两段验证。权限撤销用受控异常模拟。不能由这些结果推断所有外部服务都能撤销已经生效的操作。

## 进程隔离

在 K70 连续启动两个独立的隔离测试进程。[第一个进程](epoch1/send.log.gz)提交一次计数替身后模拟丢失回执。[第二个进程](epoch1/receive.log.gz)用旧进程标识和当前请求的其他完整字段构造冲突回执，拒绝一次、释放一次，仅消费本进程的新结果。两个进程的 PID 分别为 23621 和 23704。[同包 83 项回归](epoch1/regression.log.gz)通过。复测须分别运行 restart 组的 RestartRequestDeviceTest#send、RestartRequestDeviceTest#receive。测试只暂存标识，不会为用户任务写入待恢复请求。未模拟突然断电。

## A8 两项最小试点

- 取绝对值使用一元公式。编译器按运算声明取结果槽，原有二元和动态运算仍使用第三槽。运行时只增加对应的算术实现。K70 对比常量负零与循环值输入，逐位核对输入回显和输出。
- 写入文件沿用 Java 文件实现。顺序 VM 通过既有业务请求入口交还 Java，验证私有文件覆盖、追加、派发前停止和写入失败后原出口。成功消费表示已按原动作语义交还控制，不能据此认定文件落盘成功。
- 两项均未新增控制循环、JNI 入口或句柄协议。完整预检与试点结果见[首轮记录](preflight/regression.log.gz)和[接入生成表后的复测](cap1/regression.log.gz)。测试使用 K70 的隔离包，未接入其余卡片族。

## 诊断口径

[分段记录](settings1/regression.log.gz)使用 RustCore.DIAGNOSTICS，顺序链先冷启动一次，再取同一计划。执行从路径选定至会话关闭，绑定计量为原生实例启动，准备含快照、冷编译和绑定。下表为本轮单次诊断，不是性能比较。JNI 可能横跨多个阶段。任务的宿主业务与等待取 TaskRunnable 的本次累计值，见[单实例链](async5/regression.log.gz)。详细日志排空使用 LogSave.detailStats 的第六项，故障定位见[日志矩阵](detail/README.md)。

| 阶段（纳秒） | 准备 | 快照 | 编译 | 绑定 | 执行 | JNI |
|---|---:|---:|---:|---:|---:|---:|
| 冷 | 2848906 | 221563 | 271250 | 49375 | 267135 | 275677 |
| 热 | 1620260 | 155677 | 0 | 6510 | 34896 | 6561 |

异常日志在请求归还后生成，包含构建版本、任务、动作、实际路径、阶段、结果码、代次、分支和请求序号。结果未知不在日志保存外部异常正文。手工终止不会尝试重启有副作用的操作。分段计时关闭时不额外计量快照、绑定和会话耗时。

## 复核

```powershell
python -B tools/bench/engine_matrix.py --check
python -B tools/bench/action_contracts.py docs/reports/performance/R16/contracts.log.gz --out docs/reports/performance/R16/contracts.jsonl --check
python -B tools/bench/preflight.py docs/reports/performance/R16/preflight/regression.log.gz
python -B -m unittest discover -s tools/bench -p "test_*.py"
```

跨语言协议使用[TTCR v1](../../../../rust/README.md)和[TTD1](../../../../rust/touch-data/README.md)。任务正文仍以原 JSON 回读，运行时资源保留在当前实例的 Java 资源表。关闭候选引擎不会重写存档。
## 设计验收范围

运行入口先由 EngineSession 和 ExecutionCapability 校验任务及能力，详见[路径表](actions.md)与[预检](preflight/README.md)。顺序链交给 DelayContext，闭合数值循环使用 ComputeContext，复杂控制由 TaskFrames 驱动。TaskRunnable 收口业务请求、分支停止与日志。ExecutionTrace 只在启动前显式启用，限量持有代次、动作 ID、节点关系、请求序号与事件种类。运行事件和通知比较见[因果检查](causal/README.md)。

- 数值批处理限已登记且可证明的局部公式与赋值。需要调试、监听、持久化、未证明可变别名或超出运算能力的任务不走该批处理。别名沿用 Java 作用域，见[基准](baseline/README.md)。
- 控制帧只接受预检通过的入口、子图和控制边。未登记的脚本、动态跳转与任意第三方对象不能直接交给原生调度。逐动作能力不保证整图可运行。分支由宿主创建，外部业务不会因回执未知被自动重放。
- 只读计划与工作副本分离，按精确版本核对。已借出的计划不随源图编辑失效，后续实例重新选取。内存上限、版本变化与回收分别见[计划缓存](frames/README.md)、[编辑入口](edits/README.md)和[启动试验](trace2/README.md)。普通副本仍为默认路径。尚未证明跨任务类型的启动收益。
- 首版不提供进程间业务重放、持久化原生计划或任意资源跨实例共享。关闭能力继续执行原有 Java 路径。后续每族须分别给出实际执行、拒绝条件、故障行为和关闭路径证据。

## 第一版接口冻结

V4.0 第一阶段采用下表作为扩展边界。历史语义基线为 [bb97df4a 的样本索引](freeze/README.md)，事件与复制补充由 [d48c9835 的 11 批复测](trace2/README.md)给出。能力行按动作名和具体配置增补。[R14](../R14/actions.md)与冻结时的已有样本不随新增项重写。

| 变更 | 可用接口与约束 | 原有行为复核 |
|---|---|---|
| 新纯运算 | engine_matrix.FORMULAS、ExecutionCapability、touch-compiler 和 touch-runtime 对应算子。保持批次推进和按需回显 | A1、A8、Compute、Leaves、因果轨迹和带符号零 |
| Java 单步 | ActionAdapters、BusinessAction.perform、业务针脚表。业务只产生本次副本的合法出口，调度器负责推进 | A2、A3、A5、A7、A8、权限替身、异常出口 |
| 异步调用 | BusinessCall.submit 与 apply 分离。AdapterRequest.Key 绑定进程、根、分支、帧、步和请求身份。迟到结果只归还资源 | 两次独立进程、停止竞争、超时与重复完成 |
| 变量及控制 | TaskFrames、FramePlan、TaskRunnable 与 ComputeContext 按原作用域和事件顺序交付。分支各自有序 | A1、A4、A5、并行反序、日志清空和故障矩阵 |
| 版本和资源 | TTCR v1、TTD1、能力位、EngineOptions.Version、PlanCache 租约和 ResourceOwner。精确版本复核先于计划复用 | A3、A6、A7、编辑与导入、共享边界向量、句柄归零 |

新增条目在首次业务前选择执行路径。配置缺项或无法证明安全的图沿用 Java，显式关闭引擎保留旧入口。已提交请求的失败或结果未知终止当前路径，不能用切换执行器恢复。新增配置须记录输入顺序、线程、副作用、停止、资源、默认状态及证据。只新增测试样本时追加索引，不删旧方法或放宽历史差分。

新语义若超出现有接口，单独列出协议和能力协商、旧任务与旧卡的影响范围、版本失效方式和回退开关。先证明旧版本明确拒绝或兼容读取，再更新语义号与对应向量。调用约定、槽位含义或资源归属变化须重新验证受影响的旧路径。

## 第一阶段验收结论

2026-12-20 在 K70 对普通隔离包完成[11 批共 119 项复核](layout2/README.md)，原 113 项可比字段相符，新增 6 项受限副本与布局边界。另核对 15 项控制帧复测、独立退租 2 项、常规隔离包的脚本及反射等兼容检查 8 项、Debug 注册检查 3 项。Debug 与隔离 Release 各 470 项 JVM、离线 170 项通过。接口、实现及扩展验收结论限 R16 架构和登记的样本。逐卡真实业务、蓝图正式指标、发布包及 R23 长测仍需分别验收。

跨阶段精简试验分别保留[基线](apkb1/probe.log.gz)、[缺少 ML Kit 父类](apks1/probe.log.gz)、[反射注册失败](apks2/probe.log.gz)、[数据库初始化失败](apks3/probe.log.gz)和[修复后的隔离探针](apks4/probe.log.gz)。修复候选在其独立基线完成 7 项检查，不含历史导入和冷启动，未计入主区 8 项。普通发布配置不启用试验。蓝图[同色分批](blueprint/link-batches.md)仍有未达标轮次。采集故障演练只计入[短测](collection/README.md)。
