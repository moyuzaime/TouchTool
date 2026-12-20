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

[三路回放](replay.md)复核列表筛选、文本与 JSON、集合别名、子任务透传和写入。7 组各 3 轮共 87 步、336 个事件。候选的 2 组透传走 RUST_FRAMES，5 组回退 Java。

## R16.1 请求生命周期

- TaskRunnable 以当前实例锁串行处理停止、暂停检查和请求登记。登记成功后退出锁再调用 Java 业务。每个分支同时最多持有一个未消费请求。业务开始后故障向上抛出，原路径不会重新执行。
- 请求带根实例、运行代次、分支、帧、步数、动作和递增序号。回调只移交结果。调度线程核对出口、处理暂停、消费并决定是否恢复 VM。线程外读取、错误身份、重复和迟到回执均不能再次推进。
- RequestLifecycleTest 用受控时钟及线程验证期限、回绕、同一步不同请求、取消唤醒、非所有者取值和释放失败。已有九种适配器仍为同步业务，异步样例与真实外部系统的结果未知情形另验。纯延时的当步行为保留。

## 待验证范围

R16.0 还需按样本逐一检查输入和回放。R16.1～R16.8 逐项留证，未验证的任务仍走原有路径。正式性能对照和长测仅在 R23 进行。


## R16.2 帧计划与版本隔离

[隔离构建记录](combined/manifest.json)和[67 项原始输出](combined/regression.log.gz)包含上面的 64 项，以及帧计划命中、编辑与活跃租约、独立原生实例三项。隔离 Release 单测 444 项，Rust 工作区 28 项，格式与 Clippy 检查通过。复现命令见 [Rust 执行器](../../../../rust/engine.md)。

控制帧和原有计划共用 16 MiB 预算。发布前按完整 TTD1、任务入口和出口表比较。每次启动使用独立程序位置、状态和工作副本。内存清理使缓存入口失效，进行中的旧实例仍持有租约。缓存关闭或缺少能力位时保留直接建帧路径。

固定小图为手动执行、条件、零延时，每侧冷启动一次，随后运行 100 次。两组依次运行，含预热差异，不能据此决定默认启用。

| 模式 | 热命中 | P50 / P95 毫秒 | 100 次 Java 分配字节 | JNI 字节 | 缓存字节 |
|---|---:|---:|---:|---:|---:|
| 直接建帧 | 0 | 0.523 / 0.841 | 28,772,936 | 24,000 | 0 |
| 复用帧计划 | 100 | 0.491 / 0.995 | 30,113,792 | 16,800 | 3,501 |

热命中与编辑隔离有测试证据。缓存组分配和 P95 均较高，不能勾选架构性能通过。两侧均未触发 GC，原始记录的进程 PSS 包含未回收对象。蓝图解析与密集平移另见[分项对照](blueprint/README.md)。

## 采集与业务页预检

- [10 秒虚拟屏记录](display1.zip)使用上面的隔离构建。独立 Windows 进程完成一次采集，5 和 10 秒均有负载。主机与设备记录逐字节一致，设备尾标、运行编号、序号、进程、时长及两包摘要已复核。解压后以 `python -B tools/bench/r23.py check --out <解压目录>` 重算。保留旧包 2940 秒中断事实。
- [私有屏首测](combined/panel.log.gz)未取得窗口焦点，触摸前退出。仅隔离测试在创建自有私有屏时临时取得 ADD_TRUSTED_DISPLAY，建屏后在 finally 归还。主屏不接收输入。[测试包](focus1/manifest.json)及[定向触摸结果](focus1/panel.log.gz)证明一次点击、一次滑动及两次页面变化。主程序日常建屏参数不变。
- [首次综合短测](business1.zip)中，文字识别组件只有测试包登记，宿主未发现注册器。[第二次构建](ocr1/manifest.json)给隔离宿主单独登记组件，[定向输入](ocr1/panel.log.gz)通过，[第二次综合短测](business2.zip)在加载模型时失败。两次均未通过，保留日志和部分原始样本。业务模型只随测试包分发，测试时在隔离包缓存目录临时挂载。
- [隔离短测版本](ocr2/manifest.json)在建屏和[定向业务页](ocr2/panel.log.gz)检查通过后，完成[120 秒短测](business3.zip)。ML Kit 在测试进程识别自有画面，图像、颜色、文字各命中 222 次、未命中 222 次。真机私有屏点击、滑动各 222 次，页面状态核对 444 次。实际 222 个数据循环、18,870 个日志节点、2 次停止和重启，最终活动实例、句柄、日志积压和丢失均为 0。每轮 P50/P95 为 544/567 ms。使用本包 Activity 面板，未验证系统悬浮窗或用户导入的 LiteRT 模型。
- 虚拟屏采集、识别及真实输入在隔离宿主执行。条件图走 RUST_FRAMES，含 LIST_ADD 的数据图启动前回退 Java。此处为两张受控任务配合宿主，并未证明一个混合图能由同一实例连续推进。R23 需在最终候选重新预检并独立计时。
- 同包完成 [T09 三轮千卡诊断](blueprint/t09-1000.log.gz)与 [T10 三轮千线诊断](blueprint/t10-1000.log.gz)。T09 解析阶段分配中位数 30,244,864 字节，阶段 PSS 增量中位数 29,586 KiB。取样会干扰正式口径。T10 的 36 个统计区间中 8 个超出刷新周期，P95 为 16.640 ms。同一 VSYNC 收到两条回调，截止时间互相冲突。逐项保留一致值，完整性检查未通过。
- [包体拆分与压缩试验](apk/README.md)在独立构建进行。未更改默认发布配置。
