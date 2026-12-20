# R16 底层架构验证

## R16.0 基准与停止复现

2026-12-20，Redmi K70，Android 17。主包为隔离 Release，均通过 `-Pr0Benchmark=true -PrustCore=true` 构建。安装后读取主包及测试包的 SHA-256 核对。以下各批只确认表内行为，不计入 R23 性能与长测。

| 源码及证据 | 结果 | 限制 |
|---|---|---|
| 8d2d27d5 加下述两份测试，[环境与两包](before.json)、[构造器](before-contracts.log.gz)、[回归](before-reference.log.gz) | 动作导出 1 项、既有 61 项通过 | 测试类为 ActionContractsDeviceTest 和 DispatchStopDeviceTest，未修改主包源码 |
| 同版本 [停止复现](before-stop.log.gz) | 3 项均失败。进度监听器调用 stop 后，移动应用仍各调用一次 | 真实任务、原执行器和回调，仅移动应用及日志写入用替身 |
| 请求登记修复后 [两包](dispatch.json)、[回归](regression.log.gz)、[清单](contracts.md) | 同一测试包 64 项通过，停止后的调用数均为 0。另做构造器导出 1 项，前后逐行比较全部动作结构一致 | 441 项 Release JVM 单测和 6 项离线清单测试通过。同步测试没有向外部应用注入动作 |

短测由 `-e suite engine -e class` 选择，类名前缀为 `top.bogey.touch_tool.`。原始日志以 instrumentation 状态码 0 计成功，保留失败栈及跳过状态。复测按表内类名执行同一组，运行路径由测试断言。

| 包 | 用例与工作量 |
|---|---|
| runtime.engine | EngineAdapterDeviceTest、EngineBusinessDeviceTest、EngineComputeDeviceTest、EngineLeavesDeviceTest、EngineFallbackDeviceTest、EngineScopeDeviceTest、EngineSequenceDeviceTest。覆盖请求、计算、求值顺序、别名、日志、旧路径、开关、编辑和停止 |
| runtime.engine | DelayContextDeviceTest、DelayGraphDeviceTest、TaskSnapshotDeviceTest、TaskSnapshotOrderDeviceTest。覆盖延时、冻结、断链、动态顺序和资源 |
| runtime.adapter | TaskFramesDeviceTest。覆盖子任务、嵌套、分支、短路、过期回调 |
| bean.action | CardSmokeDeviceTest。数值、文本、JSON、列表、字典、条件和按需计算 |
| runtime.engine | DispatchStopDeviceTest。直接 Java、Rust 顺序 VM、带条件的控制帧各运行一次，停止发生在移动应用的进度监听器内 |

## R16.1 请求生命周期

- TaskRunnable 以当前实例锁串行处理停止、暂停检查和请求登记。登记成功后退出锁再调用 Java 业务。每个分支同时最多持有一个未消费请求。业务开始后故障向上抛出，原路径不会重新执行。
- 请求带根实例、运行代次、分支、帧、步数、动作和递增序号。回调只移交结果。调度线程核对出口、处理暂停、消费并决定是否恢复 VM。线程外读取、错误身份、重复和迟到回执均不能再次推进。
- RequestLifecycleTest 用受控时钟及线程验证期限、回绕、同一步不同请求、取消唤醒、非所有者取值和释放失败。已有九种适配器仍为同步业务，异步样例与真实外部系统的结果未知情形另验。纯延时的当步行为保留。

## 待验证范围

R16.0 还需按样本逐一检查输入和回放。R16.1～R16.8 逐项留证，未验证的任务仍走原有路径。正式性能对照和长测仅在 R23 进行。
