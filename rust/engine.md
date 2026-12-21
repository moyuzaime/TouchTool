# 执行引擎对照

## 主线构建与启动

| 构建 | 打包和启动行为 |
|---|---|
| 默认 Release | 使用 Cargo 和 Android NDK 编译 arm64 Rust 库。应用启动时配置任务引擎，首次执行时按需加载。缺少编译工具时构建失败。 |
| `-PappIdSuffix=.rust` | 与正式版共用启动配置，使用独立包名和应用数据，可在 K70 验证原生执行。 |
| `-PappIdSuffix=.java` | 签名 Release 对照包，始终排除 Rust 库，保留 Java 和既有 C++。 |
| `-PrustCore=false` | 构建时排除 Rust 库，关闭默认入口。保留原包名时可作为回退版本构建。 |
| Debug 与 `-Pr0Benchmark=true` | 保留显式测试开关。基准包由对照组配置执行路径。 |

启动配置不改变任务存档。预检不支持的入口、任务或原生能力按现有规则交给 Java。执行中已提交的操作不得因引擎切换而重放。系统动作仍由 Android 适配器处理，实验控制帧缓存和固定布局仍关闭。

## R19 集合

[能力清单](../docs/reports/performance/R19/actions.md) · [批处理与回退](../docs/reports/performance/R19/README.md)。计划语义版本 4。集合对象及资源引用由 Java 持有，控制帧只处理出口。单出口集合写入执行 performWrite 后交还后继。计算输出借出集合、修改输出交出原成员，重置时解除旧引用。切片逐项复制，拼接保留成员共享。遍历和排序仍用原 Java 迭代器及比较器。

## R18 变量和调度

[能力表](../docs/reports/performance/R18/actions.md) · [K70 复算](../docs/reports/performance/R18/README.md)。计划语义版本 3。无循环直写仅接受局部、同型、保存关闭的常量、GET 和已支持的条件结果。嵌套控制帧的等待条件沿用 Java 取值顺序和时钟，睡眠返回先取值，仍为假且中断时不交付出口。独立等待仍走 Java。分支未处理异常只停止当前分支，不能计入正常完成数。

## R17 数值和条件

- 本阶段[能力表](../docs/reports/performance/R17/actions.md)由 engine_matrix.py 生成。计算快照只对闭环预检通过的固定 NUMBER_TO_INT 编码 I32 模式，普通快照仍保留选择对象。计划语义版本为 2。取整遵循 Java 的半数向正无穷、long 收窄 int 和 ceil/floor 直接转 int。
- RustVm.TraceReader 归单个运行所有，只在交付返回后复用等长数组，禁止在回调中重入。外部 trace() 始终返回新数组。末批精确等长，取消、异常与终态不再交付旧记录。有限数运算溢出时保留失败行，Java 发布输出后在复制位置抛错，未完成的变量写入不生效。
- 数值比较、范围判断、反转、组合条件和随机来源沿用 Java 按需读取。无循环条件直写要求手动入口、可达、局部同型、保存关闭。数学公式仅在控制帧中为不带连线的短固定公式保留一个 exp4j 模板，每次复制后再绑定变量。空白构造错误与解析错误分开处理。
- [K70 数据与复算](../docs/reports/performance/R17/README.md)分列直接运算、端到端执行和队列排空。小任务不自动切换。

## 启动与回退

默认不接管用户任务。开发包通过 `EngineOptions.configure(true)` 启用候选路径，控制帧计划缓存单独试验，`EngineOptions.configure(false)` 关闭后续启动并释放空闲计划。两个开关都不改存档。单独试验可向 `configure` 传入 `EnumSet<EngineOptions.Feature>`。对运行中实例修改开关不会重放已经开始的业务。

| 条件 | 结果 |
|---|---|
| 缺少 RUST_DATA、RUST_COMPILER 或 RUST_VM 任一项 | 新启动选 JAVA |
| 关闭 RUST_PLAN_CACHE | 顺序链和计算使用一次性计划，控制帧直接建运行实例。结束后不保留缓存 |
| 关闭 RUST_FRAME_PLAN_CACHE（常规开发开关默认关闭此项） | 控制帧每次直接建运行实例。顺序链和计算计划缓存仍由 RUST_PLAN_CACHE 控制 |
| 关闭 RUST_CONTEXT | 顺序链保留 Java 整任务副本。计算与复杂任务回退 |
| 关闭 RUST_COMPUTE | 闭合数值循环回退 |
| 关闭 RUST_COMPLEX_TASK | 系统适配请求、复合控制帧、子任务及并行回退 |
| 配置允许但原生能力或输入不符合 | 首次业务前选 JAVA_FALLBACK。原因由对应实例的 getExecutionFallback 返回 |
| 手动入口与固定延时，或支持的系统请求 | RUST_VM。Rust 批量调度，Java 按业务顺序交付进度、日志、随机数、等待和请求 |
| 单层闭合整数或双精度循环 | RUST_COMPUTE。每批最多 512 个业务步骤，Java 读取一次本批轨迹。变量值和通知按原顺序交付 |
| 顺序、条件、嵌套、子任务或并行 | RUST_FRAMES。Rust 负责控制帧，业务层按需取值。含子任务的根仍需复制整树 |

每次执行从 `TaskRunnable.getExecutionPath()` 取实际路径。关闭 RUST_CORE 或缺库也会导致原生能力不可用。并行分支跟随提交方的请求，过期后停止。

## 控制帧与计划缓存

RUST_VM、RUST_COMPUTE 和 RUST_FRAMES 共用 16 MiB 的计划预算。每套开关只登记每个根任务最近的一个版本。比较入口 ID、入口下标、完整 TTD1 字节、执行语义版本、原生协议版本与能力集合，控制帧还比对解析后的完整出口表。后者覆盖只存为 Java 资源槽的调用目标。布局与纯显示备注不进入载荷。原始 ID、UID、类型、针脚顺序、有效连接、标量值改变会触发新计划。资源、参数、位置、控制栈和请求票据仍由本次运行持有。

控制帧计划复用要求 `EnumSet` 显式包含 RUST_FRAME_PLAN_CACHE、RUST_PLAN_CACHE、RUST_CONTEXT、RUST_COMPLEX_TASK 和三项基础能力。控制帧先在工作副本同步子任务参数并检查支持范围，再生成控制表。启用复用时额外生成完整快照。命中时省去控制表跨 JNI 传输与原生解码，Java 仍需准备副本和比对版本。关闭缓存或原生库缺少能力位 2048 时沿用一次性建帧。任务删除、清缓存、切换开关和更新版本使旧计划停止对外借用。在途旧编译仅供自己的实例使用。已启动的分支有独立的原生计划引用。

隔离压测可通过 `EngineOptions.configure(features, true)` 额外试验固定小图的副本构造，仅在上述帧计划缓存已开启时生效。普通布尔开关和仅传 `EnumSet` 都保持常规逐动作复制。试验限根任务、不带变量和子任务、最多 16 张固定针脚的手动入口、条件和定值延时，不接数据连线。每张动作通过 Gson 树和原构造器恢复，在本次运行独占所有动作、针脚和连线，沿用相同的完整 TTD1、入口和控制表比较。试验不保留任务树或对象池。

`EngineOptions.configureFrameLayout(features)` 单独验证相同范围的固定图，和逐卡树复制开关互斥。手动入口保留原构造器，每次新建应用配置。条件和定时动作按原 ID、UID 和原始标题恢复，针脚标量、连线与运行实例各自独占。唯一常驻增量是冻结的控制帧入口、动作和出口标识，按字符串、行、列表及引用的保守估算纳入同一 16 MiB 预算。没有服务、运行副本或资源对象进入缓存。

热启动时先按原图校验连线，再用本次副本检查每一槽位，重新解析所有出口并重建完整控制表。槽位变化时重新生成行。TTD1 各段在小图临时表逐字节比对，仅在完全相同的情况下复用整个旧载荷。计划租用仍按版本、能力、入口、初始 PC、控制表和完整字节比较。旧版本提示不提供原生句柄，删除、清理和并发替换之后均以重新租用时的缓存为准。对照组保留普通开发开关的逐次建帧。两组都执行真实业务，单独核对每段 100 次实际命中与资源。

两种副本试验都要求动作与针脚标识有效、动作内针脚 ID 和 UID 唯一、执行输入输出位置不变、手动入口配置槽位与本次恢复出的动作相符、无动态针脚及数据连接。延时端点须相等且非负，检查不排序、不修正旧任务。只读槽位试验遇到不满足条件的控制图时按普通配置逐次建帧，原本应在预检拒绝的图继续回退。新请求撤销先前在途编译的发布资格，退出试验路径只淘汰启动时观察到的旧槽位版本，在途实例持有它直至最后退租。

每套试验配置最多留一个可清理的小图编码器。无子任务、动作和变量各自不超过 16 个、针脚不超过 64 个、名称不超过 192 个且九张字节表实际容量合计不超过 16 KiB 时，清零写入区并清空全部索引后归还。字节表和索引的开销在计划预算之外，发布的版本载荷独立持有。并发借空时临时新建。编码失败和超限不会归还，内存回收和更换开关作废旧临时空间。

`EngineDiagnostics.snapshot().cachedBytes()` 统计可再次借用的计划。另以 `EngineOptions.leasedBytes()` 统计未进入缓存或已淘汰、仍由 Java 租约持有的计划，每份只计一次。两者均不含实例工作副本、控制栈和分支单独保留的原生引用。后者纳入进程资源和 Rust 堆采样。

详见[二进制契约](touch-data/README.md)、[原生协议](README.md)、[逐卡支持矩阵](../docs/reports/performance/R14/actions.md)及[五组持续负载](soak.md)。

## 真机采集

在隔离压测包中执行。设备由主调度独占，避免同时运行识图压测、屏幕录制或其它 UI 自动化。使用 `-Pr0Benchmark=true -PrustCore=true` 构建同版本的 Release 和 AndroidTest。每次运行记录应用与测试包 SHA-256、提交号、机型、序列号、系统和构建参数。状态行需完整保留，不能只保存末尾的 JUnit 汇总。

下表省略公共类前缀 `top.bogey.touch_tool.runtime.`。运行 `engine` 包时，其他 suite 的受控性能用例会跳过，报告需另列实际执行数。五万卡链单独启动，防止其它组的预热缓存混入堆峰值。

| suite | 目标 | 检查范围 |
|---|---|---|
| engine | package engine | 结构、作用域、计划、执行、等待、停止、回退、业务请求与资源 |
| engine | class adapter.TaskFramesDeviceTest | 调用、并行、短路、嵌套、过期回调、帧计划版本与释放，framePlanReuse 另报四段各 100 次执行 |
| engine | class engine.EnginePreflightDeviceTest | 启动前拒绝、同根双入口、精确版本键和 A6 运行中改图、撤销与租约回收 |
| engine | class nativecore.RustWireDeviceTest | TTCR 与 TTD1 共享标准样本、逐字节截断、协议故障后恢复与句柄数 |
| engine | class engine.TaskSnapshotDeviceTest | 载荷一致性、异常、并发清理、大小边界，frameSnapshotCost 另报四段各 100 次快照 |
| engineperf | class engine.EnginePerfDeviceTest#chainMatrix | 清空缓存后编译 10 轮。T01-probe 分别 30、10、10 轮。T13 热启动 100 轮 |
| engineperf | class engine.EnginePerfDeviceTest#startupAllocation | 交错 Java 与 Rust，每侧 10 轮热启动，仅此组在压栈位置读分配计数 |
| engineperf | class engine.EnginePerfDeviceTest#nativeMemory | 万卡冷计划 5 轮，总 Native 堆每 5 ms 轮询一次，另列 Rust 采样 |
| engineperf | class engine.EnginePerfDeviceTest#distinctLongChain | 50,000 张独立延时卡，核对首末 JVM 栈深 |
| enginemix | class engine.EngineComputePerfDeviceTest#compare | 写变量与闭合累加各 10 轮，交错两侧，含创建和执行，另报主线程排空时间 |
| enginematched | class engine.EngineComputePerfDeviceTest#matched | 普通 Java、同格式器 Java、Rust 三路轮换。单写、写读回写、混合累加、34 输入累加各 12 轮 |
| engineequivalent | class top.bogey.touch_tool.perf.EngineEquivalentDeviceTest#compare | 此类用完整包名。对齐 T02 独立加一和 T03 单写单读求和，1 万与 10 万次 |

## 汇总与解释

`--env` 指向本轮采集设备的 JSON，含 `serial`、`system`、`size` 和 `fixture`。前三者按 R0 记录命令读取，只有沿用同版 `Bench.chain` 与零延时配置时才能填写同样的输入版本。其余字段直接读取 APK 发出的环境行。每组从轮号 0 起统计，-1 只作预热。压缩归档可解压为 JSONL，直接交给脚本重新计算。

```powershell
python -B tools/bench/engine_report.py chain.log allocation.log memory.log depth.log --full --out result/chain --env device.json --baseline docs/reports/performance/R0 --baseline docs/reports/performance/R2 --baseline docs/reports/performance/R3/runtime
python -B tools/bench/engine_report.py mix.log --mix --out result/mix
python -B tools/bench/engine_report.py matched.log --matched --out result/matched
python -B tools/bench/engine_report.py equivalent.log --equivalent --out result/equivalent
python -B tools/bench/engine_matrix.py --check
```

- `editUndoWhileRunning` 输出 `r16A6`。受控等待拦住旧实例第一次延时，此后按实际编辑器命令改值、撤销、重做，在同一任务切换另一个手动入口，清空缓存并关闭引擎。核对各次启动路径、预期与实际等待、命中和编译次数，归还旧租约后句柄数恢复。
- `rejectBeforeBusiness` 输出 `r16Preflight`。缓存开关两侧分别检查入口缺失、请求错配、悬空连接、出口接出口和 65 层子图，再检查顺序链残缺与不支持的动作。编译路径拒绝残缺连接，独立数据快照仍保留有效连接并提供 `missingLinks()` 数量。兼容执行沿用 Java 既有连线语义。
- `framePlanReuse` 和 `frameSnapshotCost` 共用手动入口、条件和零延时图。两种路径各预热 25 次，按关、开、开、关分四段采集，`block` 从 0 开始。每段 `runNs` 为 100 次逐轮时间，`alloc` 是区段累计 ART 分配。结果数组预分配，结束后才写 JSON。
- `kind=framePlan` 只切换控制帧计划缓存，每段重新配置并先测一次冷准备。`coldCompileNs` 为一次性建帧或计划编译及读取重量的区间。随后 100 次热执行的 `prepareNs`、`compileNs`、`jniCalls`、`jniNs`、`bytes` 为累计值，`before`、`after` 为资源快照。每段校验路径、进度、命中、编译、句柄、缓存和租约。
- `kind=frameSnapshot` 单测全量编码和字节比较。`reuse=false` 使用原始快照含调试索引，`reuse=true` 使用控制帧编码器。`payload` 是独立载荷长度，`scratchBytes` 为本路径归还的空闲字节表容量。两种分项仅用于诊断，发布结论待正式对照。
- `toStackNs` 从构造运行器至压栈，`executeNs` 从压栈至最后一次动作日志出口，`finishNs` 为其余收尾。候选 `prepareNs` 是准备执行器的区间，`compileNs` 仅覆盖原生计划编译和重量查询。区间可能包含彼此，不能相加。整轮相同边界的对照使用 `runNs`。
- `startupAlloc` 只含构造至压栈。R0 只有整轮 `delta_alloc`，不能据此推算 R0 的独立启动分配。候选本轮整体分配用 `alloc`，按同口径分别列出。
- `nativeTimeRatio` 是每轮 `jniNs / ns`，包括实际 Rust 执行时间。它是传输费用的保守上界。Rust 内存按请求字节计量，峰值为进程累计峰值。与总 Native 堆有重叠，不相加。
- `mixed` 含两次赋值、两次取值及一次算术更新，`writes` 是单次变量写入。两组均包含通知开销，工作量与 R0 独立针脚测试不同。对照只解释当前任务，不替代 T02、T03 的原指标。三路轮换中的 reuse 由 Java 实例提供与 Rust 路径相同的通知格式器，仍按每次赋值向主线程发通知。
- `--equivalent` 的 direct 在候选包里沿用 R0 工作量。T02 的 direct 调用 `Bench.sum`，FOR 图每步执行 GET + 1 和 SET，包括通知。T03 每步执行一次 SET 和独立 GET，逐次检查 0 至 n−1 并求和，避免多出第二次写回。T03 的 GET 在 Java、Rust 两端都通过 Java 卡片读取已交付值。
- T02 额外提供 vm 范围，从任务快照至取回全部轨迹、释放句柄，未触发 Java 通知、停止和进度，只作耗时分解。完整图各轮从空缓存开始，`ns` 包含创建、编译、运行及检查结果，`drainedNs` 额外包含主线程队列屏障。每轮通知均保留原触发时序。
- 温度中位数差超过 3 ℃、热等级、设备或输入不一致时，不报跨组收益。保留不完整的原始输出与复测记录，勿将回退或失败混入性能分位。
