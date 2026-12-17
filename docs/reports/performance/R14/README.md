# R14 业务、控制帧与回退

**限定通过。** 调用、并行、过期回调及受控业务联测通过。系统授权场景、所有外部动作的成功路径、完整识图精度及长时稳定性不能由本次专项证明。默认继续使用 Java。

## 证据范围

同一台 Redmi K70，序列号 dae279cb，Android 17，Release 隔离包，使用 [执行引擎对照](../../../../rust/engine.md) 的构建参数。应用和测试包摘要见 [46fd3a05](../R12/device.json) 与 [f8753eb2、bde4b03f](apks.json)。运行 `-e suite engine` 时按状态码 0 统计，7 项不属于本轮的性能和持续运行方法按 suite 跳过，未计入通过数。

| 提交 | 功能 | 控制帧 | 并发与释放 |
|---|---|---|---|
| 46fd3a05 | [31 / 31](../R10/46fd3a05-group.log.gz) | [6 / 6](46fd3a05-frames.log.gz) | 首轮受控短测见下文 |
| f8753eb2 | [35 / 36](f8753eb2-group.log.gz) | [6 / 6](f8753eb2-frames.log.gz) | 无服务文本的预期值断言失败 |
| bde4b03f | [37 / 37](bde4b03f-group.log.gz) | [6 / 6](bde4b03f-frames.log.gz) | [1 / 1](bde4b03f-lifecycle.log.gz) |

复现 f8753eb2 的失败时指定 `EngineBusinessDeviceTest#emptyServiceAndMissingTargets`，隔离包未接入无障碍服务。原断言要求底层字符串为 `""`，实际为 null。`PinString.toString()` 的空文本也可能来自 null。复测以非空旧值启动，要求两侧均清空显示文本、Java 与 Rust 底层字符串相等、原对象仍保持原值。未变更业务的空值规则。

## 显式控制与并行

| 用例 | 检查结果 |
|---|---|
| nestedReturn | 两层子任务、参数透传、第二返回出口及父级变量写回与 Java 对照。每轮进度为 8，原始父变量仍为 1。 |
| rejectRecursionBeforeStart | 直接调用帧预检，递归引用在第一个业务步骤前拒绝。未把递归任务交给旧引擎重跑。 |
| sequenceLoopsAndBreak | 普通与提前中断分别执行 20 和 17 步。内层末值分别 1 和 5，外层末值均 3。原生单测另核对完成出口只触发一次。 |
| orderedDynamicInputsAndShortCircuit | 动态顺序和短路对照，短路时被跳过的叶子求值次数为 0，非短路时为 1。 |
| branchMatrix | 2、4、8 个分支分别覆盖下表五种情况。仅替换提交入口，使用真实 TaskRunnable 和受控执行池。完成后无活跃引擎实例，分支监视器计数为 0，句柄数归还。 |
| staleCallbacks | 父级恢复或子级取消后，过期 fork、dispatch 和重复恢复均返回 STALE。 |
| versionsAndRaces | 8 线程重复争抢 128 轮，只接受 256 个有效结果，句柄最终为 0。核对忙碌、无效出口、错误步号、已停止或已关闭的旧代次。 |

| 每个分支数的子场景 | 成功输出 | 被停止的子分支 |
|---|---|---|
| 全数完成 | 是 | 0 |
| 选定完成数为 1 | 是 | 其余 n−1 个 |
| 提交被拒 | 否 | 0 |
| 10 ms 超时 | 否 | n 个 |
| 父任务停止 | 否 | n 个，父任务标记停止 |

暂停、等待、超限、同动作票据冲突及中途编辑的独立结果在 [R12 故障表](../R12/README.md)。原生单测及 Clippy 输出见 [R10](../R10/host.txt)。

## 条件输入与求值

[补充回归](../R13/README.md#条件动态输入与集合) 使用 `EngineLeavesDeviceTest` 逐次核对比较、布尔逻辑、取整、非确定性输入和动态顺序。条件和完成出口由 Rust 帧选择，叶子输入仍按原 Java 动作计算。注册表脚本同时检查 `FramePlan` 允许的叶子动作与登记表是否同步。

## 卡片与设备边界

- [逐卡路径](actions.md) 覆盖 242 个注册项。9 个外部动作都通过 REQUEST、动作及入口针脚下标、业务步数、恢复出口和释放检查。
- `EngineBusinessDeviceTest` 用私有目录核对有源文件和缺源文件两种行为。关闭浮层时日志各写入一次。合成图片检查裁剪尺寸、颜色、偏移与原图存活。无服务、缺少目标任务和不存在的网络连接走受控路径。屏幕失效替身在生成手势前拒绝，调用一次且不运行后继。
- `alternateAndNoReplay` 用显示操作替身检查两个出口和抛错后不重放。`detailedLog` 核对 50 张延时卡、手动入口和收尾消息共 52 条记录，动作 ID 顺序与运行图一致，完成后无实时路径。清空后身份隔离、跳转和高亮需要另看 T11 专项。
- 逐项关闭 RUST_DATA、RUST_COMPILER、RUST_PLAN_CACHE、RUST_VM、RUST_COMPUTE、RUST_CONTEXT、RUST_COMPLEX_TASK 后验证实际路径、步骤数、单次启动和缓存释放。复杂任务可独立关闭。变量全局同步、保存后独立解码和集合共享详见 [R10](../R10/README.md)。
- [并行短测](46fd3a05-parallel.jsonl.gz) 10 秒完成 10 个父任务和 44 个分支，共计 54 次原生运行。[虚拟屏短测](46fd3a05-display.jsonl.gz) 使用仅本应用内容的 Android 私有虚拟屏和实际 DisplaySession，10 秒完成 10 轮千步链与 10 帧校色。两组均零回退、零运行错误，收尾后活跃运行与句柄均为 0。未开启 Root、Shizuku 或真实无障碍权限。短测不能替代 2 小时长测。

尚未执行真实手势、移动其它应用、弹出系统提示、关闭已建立的外部连接或切换用户存档任务。对照不证明这些动作在所有授权和 ROM 上均可用。未出现新的业务卡片、UI 控件或存档字段。
