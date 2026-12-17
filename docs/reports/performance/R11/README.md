# R11 计划编译与复用

**限定通过。** 固定延时链在本次真机测试中达到首次编译、重复启动和计划缓存预算。复杂任务的帧计划独立建立，未验证所有业务图的等价性。继续以开发开关控制，默认使用 Java。

## 环境和证据

同 [R12 设备与产物](../R12/device.json)，候选 `46fd3a05`，Redmi K70 23113RKC6C，Android 17、API 37、arm64-v8a、120 Hz。Release 隔离压测包启用原生库及分配统计，电池温度中位数 27.3 ℃，热等级 0。见[功能原文](../R10/46fd3a05-group.log.gz)、[逐轮性能](../R12/samples.jsonl.gz)、[统计](../R12/summary.json)、[对照](../R12/comparison.json)。测试命令和方案开关见[执行引擎对照](../../../../rust/engine.md)。

| 预检、失效与回收 | 断言与结果 |
|---|---|
| `changesAndDanglingLinks`、`dynamicPinOrder` | 拖卡、说明、展开不改变计划内容。端点修改改变参数，连线及动态顺序改变结构，孤立链接不误绑。子任务变量变化传递到根快照。 |
| `validMinimumTarget`、`validTargetAndCycle` | 选择有效目标 ID 中最小的一项，核对断连出口和闭环。 |
| `versionsAndLeases` | 布局改动后复用。固定延时从 0 调至 7、解除连接及主动清表分别触发重编。已借出的实例仍按旧版本跑完 3 步。禁用计划缓存后缓存重量为零。 |
| `taskCodeRestoresConstants` | 通过原任务代码应用 9 ms，再恢复到 0 ms。删除对应计划后重建，结果相同。 |
| `wholeTaskFallback`、`unavailableAndDisabled` | 预检不符合或库不可用时在首次业务前退回 Java，启动回调只执行一次。 |
| `registeredRequests`、`orderedDynamicInputsAndShortCircuit` | 9 个请求类型的恢复口与动作下标可核对。控制帧使用原 Java 按需读值，见 [R14](../R14/README.md)。 |

## 计时

每格为 P50 / P95，单位 ms。每个规模清空计划后测 10 轮，另有 1 次预热。首编组的进程已启动，每个样本都只编译一次。原生编译区间包含校验和计划重量查询，位于准备区间内。准备还包括工作副本、快照和虚拟机创建，整轮另含执行和收尾。不可把各列相加。

| 动作 | 原生编译 | 全部准备 | 创建至压栈 | 整轮 | 缓存字节 |
|---|---:|---:|---:|---:|---:|
| 1,000 | 2.741 / 4.005 | 24.144 / 32.557 | 24.221 / 32.702 | 25.295 / 33.990 | 482,481 |
| 3,000 | 11.777 / 12.578 | 110.373 / 120.100 | 110.501 / 120.202 | 114.929 / 123.878 | 1,442,481 |
| 10,000 | 35.608 / 39.104 | 313.040 / 350.179 | 313.126 / 350.268 | 325.282 / 359.705 | 4,802,481 |

千卡和万卡即使取全部准备 P95，也分别低于 100 ms 和 800 ms。缓存统计包括 Java 只读字节、顺序控制表和 Rust 计划重量。万卡缓存低于 16 MiB。五万卡测试超出缓存预算时使用一次性计划，结束后句柄为零。

T13 千卡独立预热一次，随后 100 次均命中，重复编译零次。到压栈耗时为 29.160 / 33.383 ms，原始 R0 为 201.581 / 214.750 ms。P95 降幅 84.45%。整轮为 30.729 / 35.233 ms。未将整轮耗时或单次编译耗时当作进程启动时间。热命中每次仍需读取任务与生成版本快照，下一步可测其占比。

冷编译 JNI 包括原生编译本身，P95 占整轮约 10.9%～11.8%。该口径高于 10% 预算。热启动 P95 为 0.148%。首次编译与热启动应分别判断。

## 离线回归与并发实测

在 `bde4b03f` 上复核[工作区测试](../R10/host.txt)与 [Release JVM 用例清单](jvm.json)。在项目根目录执行 `./gradlew.bat --offline --max-workers=2 -Pr0Benchmark=true -PrustCore=true :app:assembleRelease :app:assembleReleaseAndroidTest :app:testReleaseUnitTest --tests "top.bogey.touch_tool.runtime.*"`。两包构建成功，13 个 JVM 用例通过。后续专项用例与前述 46fd3a05 性能测量分开归档。

- Rust `diagnostics_precede_any_execution`、`parameters_and_links_are_frozen`、`releases_compiler_indexes_and_preserves_action_order` 分别核对预检错误、参数连接冻结及编译索引释放。
- JVM `versionsAndEviction`、`trimDuringCompile`、`budgetAndFailedCompile` 分别核对 100 个实例、编译中清理、预算与失败释放。闭合数值循环另拒绝持久化变量写入。
- [真机版本隔离和并发回调](../R14/bde4b03f-lifecycle.log.gz) 由 `RustLifecycleDeviceTest` 执行。相同动作分别按 4 ms、7 ms 两版快照编译。8 线程争抢恢复，128 轮只接受 256 个有效结果，结束存活句柄为 0。
- [逐项回退](../R14/bde4b03f-group.log.gz) 逐一关闭 7 个开关，对照顺序链、变量循环和条件分支。禁用缓存后无留存，关闭数据、编译或虚拟机时新启动改用 Java。复杂图继续经过独立的帧计划检查，不计入 T13 命中率。

触发器、复杂卡片和未适配针脚保留原 Java 路径。详细映射与未覆盖项见 [R14 支持矩阵](../R14/actions.md)。

## 命令撤销和子图版本

[候选包](../R13/a857e086/device.json) `a857e086` 的[真机组](../R13/a857e086/group.log.gz)中实际执行 43 项并通过，8 项由独立压测开关跳过。

- `undoRedoChangesVersion` 使用编辑器实际的 `BlueprintUndoManager`、`PinValueCommand`、`LinkCommand` 和 `TaskCodeApplyCommand`。延时 0→7→0→7 ms，含初版共编译 4 次。断线、撤销、重做的业务步数分别为 1、2、1。重新连线后应用整树、撤销、重做，分别为 9、7、9 ms，恢复回调 2 次。全程借出的旧版本最终按 0 ms 跑完 2 步。
- `childStructurePerInstance` 在旧根完成预检后向子任务插入 11 ms 延时。后启动的实例执行 4 步并进入新增延时。原实例执行 3 步，未进入该卡。两次实际路径均为 RUST_FRAMES，没有计入顺序计划命中。
- 本项直接调用正式命令，未覆盖界面按钮分发和所有历史任务组合。
