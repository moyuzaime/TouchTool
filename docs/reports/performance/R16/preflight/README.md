# R16.4 与 R16.5 编译、版本和资源边界

2026-12-20 K70 隔离 Release，[原始日志](regression.log.gz)含 83 项启动和 83 项成功标记，34 条诊断数据。解压 SHA-256 为 `da1503dde6fcbb07fd83072814d456f2835330b14fe3f169b9e3083030ae2ff0`。[设备与构建清单](manifest.json)已与本地 APK 逐个比对。以下命令复核协议、拒绝矩阵和运行中修改，输出只包含相应分项。其他测试的状态和诊断数据完整保留在同一份日志。

```powershell
python -B tools/bench/preflight.py docs/reports/performance/R16/preflight/regression.log.gz
```

## A6 在途编辑与重新启动

`EnginePreflightDeviceTest.editUndoWhileRunning` 在旧控制帧第一次业务等待期间，用真实编辑器命令记录后续延时值的修改，并执行撤销、重做、切入口、清缓存和关闭开关。延时使用受控时钟，结果为实际交付的毫秒参数，不代表墙钟耗时。下表命中和编译为每次新启动相对前一时刻的增量，旧计划保留量仅含已淘汰仍被借用的计划。

| 新启动阶段 | 期望与实测等待 ms | 路径 | 命中 | 编译 | 缓存 B | 旧计划 B |
|---|---|---|---:|---:|---:|---:|
| 未编辑 | 1、2 | RUST_FRAMES | 1 | 0 | 6093 | 0 |
| 编辑 | 1、5 | RUST_FRAMES | 0 | 1 | 6093 | 6093 |
| 撤销 | 1、2 | RUST_FRAMES | 0 | 1 | 6093 | 6093 |
| 重做 | 1、5 | RUST_FRAMES | 0 | 1 | 6093 | 6093 |
| 同根另一入口 | 8 | RUST_FRAMES | 0 | 1 | 6093 | 6093 |
| 再用另一入口 | 8 | RUST_FRAMES | 1 | 0 | 6093 | 6093 |
| 清缓存后重启 | 1、5 | RUST_FRAMES | 0 | 1 | 6093 | 6093 |
| 关闭后重启 | 1、5 | JAVA | 0 | 0 | 0 | 6093 |

放行旧实例后，原路径仍为 RUST_FRAMES，启动回调恰好一次，实际等待 1、2 与最初参数一致。旧计划保留量回到 0，原生句柄由测试前 0 回到 0。未发生执行失败。该样本验证计划与实例的隔离，不能证明所有任务都有性能收益。

## 拒绝与兼容

- `rejectBeforeBusiness` 在控制帧计划开、关两侧分别验证缺失入口、请求与入口不符、残缺连接、输出接输出、65 层任务。另测顺序链残缺连接及不支持的运算卡组合。全部 12 项在启动业务前选择 JAVA_FALLBACK，原因包含预期类别或源位置，回调 0 次，编译和命中计数均未增加。各项实际诊断见日志 `kind=r16Preflight`。
- `exactVersionKey` 单独改变入口 ID、首指令、实际出口、执行语义、协议版本及原生能力集，相同 TTD1 载荷下均拒绝跨版本复用。
- `RustWireDeviceTest.sharedContract` 与 [Rust 解码用例](../../../../../rust/touch-core/tests/wire.rs)共用 382 字节 TTCR 帧和 366 字节 TTD1 载荷。两个节点槽引用同一 Java 资源。内外层逐字节截断 748 项、篡改字段 8 项、诊断数组长度错误 1 项，共 757 项。断言有效数据无执行入口时返回不支持，错误后仍能正常解码。句柄从 0 回到 0。
- Rust 本机全特性测试另覆盖登记表 65,536 个槽用尽后拒绝、归还后恢复、代次耗尽永久退役、迟到访问、错误类型和重复关闭。这些故障仅在本机测试中构造，设备不执行大规模登记。
- 同一归档还包含 `pilotAbs` 的 Java 与 RUST_COMPUTE 结果，以及 `pilotFile` 的 Java 与 RUST_VM 结果。纯运算两组输入 0 和 -1 均得到 0 和 1，文件写入两条路径均记录覆盖、追加各一次，停止后 0 次，I/O 失败一次。

设备重跑使用隔离包的 `engine` 组，选择 `top.bogey.touch_tool.runtime.engine.EnginePreflightDeviceTest` 和 `top.bogey.touch_tool.runtime.nativecore.RustWireDeviceTest`。仅这两个类共 4 项，原归档的其他 79 项属于同批回归。
