# R16.0 固定值和子任务回放

[EngineReplayDeviceTest](../../../../app/src/androidTest/java/top/bogey/touch_tool/runtime/engine/EngineReplayDeviceTest.java) 复用 `TaskFramesDeviceTest` 子任务构造方式和 `EngineComputeDeviceTest` 引用判定。用真实动作构造器、`TaskCode.newAction` 模板、局部变量及 `mutualAddLink` 建图。输入为固定的合成值，所有执行延时为零，无业务时钟或随机数依赖。构造器生成的 ID 用于同一张图的校验，正常结果行不输出 ID、完整任务或用户数据。

## 回放规则

每张图执行三次。第一轮 `java` 直接运行原图并核对固定期望。第二轮 `reload` 在 Java 路径运行回读图。第三轮 `candidate` 在同一回读图上开启候选引擎。每次由生产入口创建工作副本。候选路径在启动回调中核对，启动回调只允许一次，进度从零开始。回退用例必须有原因。每组退出时关闭引擎，检查活跃会话归零和原生句柄回到组前数量。

| 用例 | 固定输入与检查 | 预期结果 | 步数 | 候选路径 |
|---|---|---|---:|---|
| filter | 双精度列表 `[-1,2,1,3,2]` 依次取大于 1 的项，保留重复项，核对原列表、末次下标 | `[2, 3, 2]` | 9 | JAVA_FALLBACK |
| filter-empty | 同一筛选图输入空列表 | `[]` | 1 | JAVA_FALLBACK |
| text-json | 解析 JSON，按键获取 `A红🚀B`，取第 2 至倒数第 2 个 UTF-16 代码单元，动态拼接，核对主线程收到的局部变量 ID 和值 | `色红🚀!` | 1 | JAVA_FALLBACK |
| list-child-return | 同一整数列表经两路入参和两路返回透传 | `[7]` | 4 | RUST_FRAMES |
| map-child-return | 同一字符串到整数的字典经两路入参和两路返回透传 | `k=7` | 4 | RUST_FRAMES |
| list-child-write | 子任务经第一路追加 9，第二路同步可见 | `[7, 9]` | 5 | JAVA_FALLBACK |
| map-child-write | 子任务经第一路将原键 k 改为 9，第二路同步可见 | `k=9` | 5 | JAVA_FALLBACK |

- **任务代码**　从 `TaskCode.dump` 移除根任务的六个显示配置字段，校验缺省模式和屏幕标识。导入后再次导出和应用，递归检查动作 ID、针脚 ID、UID、顺序、方向、类型、子类型和成对连线。第二次应用须复用已有局部变量和子任务对象。另删去起点执行连线的一端并改标题，要求拒绝整次写入，原文档语义未变。
- **执行顺序**　`events` 每项为 `进度/动作枚举/操作`，操作 `1` 表示入栈，`0` 表示求值，`-1` 表示出栈。回读与候选两轮均逐项比较 Java 原图记录。此处观察日志入口，未开启详细日志落盘。变量通知仅校验一次赋值的最终消息，另用先行标记排除上一轮残留。
- **集合身份**　子任务返回后，调用卡的四个参数针脚必须与本轮工作变量指向同一对象。显式复制后清空运行容器，副本与原任务仍保留各自的正确内容。子任务之后接零延时动作，检查调用返回父任务。
- **适用范围**　表中为测试断言。回退仅证明候选入口能完整退回 Java。子任务透传走原生控制帧，针脚求值仍由 Java 完成。缺省字段测试覆盖一类兼容输入，实际历史文件、跨版本导入、日志编号、系统权限、OCR 和外部动作需要其他证据。

## K70 短测复核

由主代理统一调度，使用同一批 `-Pr0Benchmark=true -PrustCore=true` 构建的隔离 Release 主包和测试包。记录源码、设备环境和两包 SHA-256，保留完整输出。

```powershell
adb -s dae279cb shell am instrument -w -r -e suite replay -e class top.bogey.touch_tool.runtime.engine.EngineReplayDeviceTest top.bogey.touch_tool.r0.test/androidx.test.runner.AndroidJUnitRunner
```

核对 7 个测试成功且无跳过、无失败。核对 `INSTRUMENTATION_STATUS: r0=` 中 `kind=replay` 共 21 行，按 `case` 和 `pass` 唯一匹配。每组的步数、结果和事件序列须相同，路径合计 14 次 JAVA、5 次 JAVA_FALLBACK、2 次 RUST_FRAMES。保留失败记录，修复后用新包复跑整组。此组不计入正式性能对照。

## K70 归档

2026-12-20 的[两包与系统信息](replay/manifest.json)和[原始运行记录](replay/replay.log.gz)对应本组短测。归档时两份 APK 的 SHA-256 与记录一致。7 项均通过，21 次执行共 87 步、336 条事件。两次原生控制帧和五次候选回退均与各自的 Java 原图一致。运行 `python tools/bench/test_engine_replay.py` 可离线检查原始日志完整性，独立按输入推导各步及事件，并逐行核对。日志不内嵌安装包摘要，离线复算只验证归档结果。
