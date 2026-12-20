# R16.0 固定输入与兼容性基准

2026-12-20，K70 隔离 Release。使用[同一对 APK](manifest.json)完成[固定输入短测](baseline.log.gz) 4/4 和[既有回放复测](replay.log.gz) 7/7。归档时两包 SHA-256 均与调度方记录相符。固定输入共 17 条状态行，复测的 21 条状态行与[第一轮](../replay.md)逐项相同。本组是功能检查，耗时不计入 R23 性能对照。

## A1 数值批处理和短路

[EngineBaselineDeviceTest](../../../../../app/src/androidTest/java/top/bogey/touch_tool/runtime/engine/EngineBaselineDeviceTest.java) 分别运行计算引擎和控制帧。两张图都核对独立推导的 Java 预期和实际路径。

| 输入图 | Java | 候选 | 执行证据 |
|---|---|---|---|
| `i=1..300`，初值 3，每轮写下标，再加下标和常量 2 | JAVA | RUST_COMPUTE | 601 步，1,801 个执行及求值事件，逐项核对主线程接收的 600 条变量变更，结果 45,753。原生提交按 JNI 计数变化分为 512 与 89 步 |
| 8 次条件判断，先判断 `i > 2`，再读随机数和时间，不短路 | JAVA | RUST_FRAMES | 17 步，65 个事件，随机和时间输入各消费 8 次 |
| 同图开启短路 | JAVA | RUST_FRAMES | 17 步，59 个事件，前两次跳过第二条件，两种输入各消费 6 次 |

- 数值图复用 `EngineComputeDeviceTest.program`。用不安装监听器的测试运行器观察执行进度和求值，在下一步前向主消息队列追加一次读取。逐项校验变量 ID、值和顺序，状态行仅记录数量及合成事件 CRC32。分批边界来自本次隔离运行逐步观察的 JNI 累计调用计数。
- 条件图保留真实的 `NumberRandomAction` 和 `GetTimeAction`。输入序列来自 `Random(16001)`，当次随机动作上下界相同，时间戳从 `1700000000400` 起每次递增 1,000 毫秒。仅在实际求值时消耗序列。测试固定可见输入，不改系统时钟和进程随机源。验证范围包括上下游求值次数和选中分支。控制帧中数据仍由 Java 求值，这组证据未覆盖将时钟或随机调用编入原生数值批次。

## A3 历史任务回退

[旧版公开示例](../../../../examples/virtual-screen-examples.tt)来自 2026-12-14 的 `66b0387f`。[测试资产](../../../../../app/src/androidTest/assets/r16/legacy-open.tt) 取其中第一个根任务。按[脱敏规则](../../../../../tools/bench/test_legacy_task.py)重映射标识、连线键、展示文本、目标包名和创建时间，保留原始结构、针脚及显示参数。

[LegacyReplayDeviceTest](../../../../../app/src/androidTest/java/top/bogey/touch_tool/runtime/engine/LegacyReplayDeviceTest.java) 用 `TaskRecord` 解析和 `TaskImportChecker` 预检，逐项核对 4 个动作、29 个针脚的标识、方向对应的双向连线和原顺序。先运行 Java 原图，开启候选后在启动回调内确认进度为零、请求记录为空且拒绝原因包含 `OPEN_APP` 和对应动作 ID。关闭候选后从隔离缓存的 `.tt` 文件重新读取并应用任务代码，第三轮回到 Java。三轮均为 3 步，记录顺序为启动、请求打开、等待 20,000 毫秒、请求 Toast，各一次。

工作副本仅在选路之后设置固定 Intent 动作，替换 Toast 投递端。运行器拦截应用启动和等待，没有启动目标应用、切屏、实际等待 20 秒或弹出系统提示。未向任务数据库写入或启用旧任务。图形导入界面、加密包、真实外部调用和其他历史版本需单独验证。

## A4 集合引用与根实例隔离

复用[回放任务](../replay.md)，列表和字典各测试透传与子任务写入两种情况。每种分别关闭和开启候选，8 条状态行共 16 个根实例。透传图走 JAVA 或 RUST_FRAMES，写入图走 JAVA 或 JAVA_FALLBACK。在第一根已从子任务返回且尚未退出时，第二根从同一模板启动，检查两个会话同时存活。每根的两个输入和两个返回值都与本根变量共享容器。第一根修改内部整数对象后，第二根、显式副本和原模板都保持原值。这里只验证重叠生命周期和对象隔离，多线程竞态另验。

## 复核

主调度在隔离设备执行以下短测，分别保留全部状态行。测试类的 `suite` 值不同，不能合并为一次 instrumentation。

```powershell
adb -s dae279cb shell am instrument -w -r -e suite baseline -e class top.bogey.touch_tool.runtime.engine.EngineBaselineDeviceTest,top.bogey.touch_tool.runtime.engine.LegacyReplayDeviceTest top.bogey.touch_tool.r0.test/androidx.test.runner.AndroidJUnitRunner
adb -s dae279cb shell am instrument -w -r -e suite replay -e class top.bogey.touch_tool.runtime.engine.EngineReplayDeviceTest top.bogey.touch_tool.r0.test/androidx.test.runner.AndroidJUnitRunner
```

在仓库根目录复算原始日志完整性、脱敏关系、路径、步数、输入消耗、结果和事件。

```powershell
python -B tools/bench/test_legacy_task.py
python -B tools/bench/test_engine_replay.py
python -B tools/bench/test_baseline.py
```
