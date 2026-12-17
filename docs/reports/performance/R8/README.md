# R8　Rust 工程与 JNI 真机验收

[开发方案](../../核心性能架构升级开发方案.md#r8) · [构建与协议](../../../../rust/README.md) · [测量脚本](../../../../tools/bench/r8_device.py) · [冷启动脚本](../../../../tools/bench/cold_start.py)

Redmi K70（23113RKC6C，dae279cb）上使用 arm64-v8a。Rust 基础设施按需加载，业务任务仍走 Java。以下 Release 均为隔离性能包，独立工作区从 R2 引入 R8（2a70207e），把蓝图的影响排除在外。

## 逐项验证

| 项目 | 证据与边界 |
|---|---|
| 双库打包 | [Debug](debug/debug.jsonl) 与 [Release](device/release.jsonl) 在实际进程先加载 libnative，再查 Rust 能力并自检。Gradle 同一构建负责 Java、CMake 和 Cargo，合并 R4 后复验 Debug。 |
| 增量与回退 | 改动 Rust 源码触发 buildDebugRust，重复构建显示 UP-TO-DATE。关闭 rustCore 的 [缺库包](device/off.jsonl) 仍能加载 C++，Rust 能力为零。版本 1、能力不匹配、主动关闭和错误码由 RustContract 校验。 |
| 循环与资源 | Release 每轮新开进程，10 轮各 100 万次简单调用、10000 次句柄创建释放，结束时均为 0。Debug 另测一次，独立统计。 |
| 并发与越界 | 同一契约覆盖句柄复用、并发关闭、过期句柄、重复关闭、空值和非法帧。JNI 内只借用本次参数，资源登记表按下标和代次校验。 |
| 往返与定位 | 数值原始位、中文、Emoji、批量数组和二进制帧均校验回读。随包 libtouch_core.so 的 Build ID 为 cb2567d7dbd040102f36668f8185bf1b1f047a7a，三个 LOAD 段对齐均为 0x4000，发布时需保留同 ID 的未剥离符号。 |
| 成本 | [JNI 与内存汇总](device/summary.json) 和 [冷启动汇总](cold/summary.json) 分列。计时单位为 ms，分位数按最近秩计算。 |

## 进程内成本

| Release 项目 | P50 | P95 |
|---|---:|---:|
| 首次查询及自检 | 1.908 | 2.313 |
| 100 万次简单 JNI 往返 | 30.221 | 35.184 |
| 1 MiB 编码 | 0.651 | 0.881 |
| 1 MiB JNI 解码与返回 | 1.383 | 3.095 |

加载前后用 Debug.getNativeHeapAllocatedSize 取差，10 次的中位数为 +864 B，最大值 +1744 B。该值只表示初始化区间的进程原生堆净变化，未计入共享库映射，不能据此推算 Rust 总驻留。Debug 100 万次往返 90.776 ms，另见 [Debug 数据](debug/summary.json)。

## APK 和启动

[四组构建清单](cold/env.json) 包含 SHA-256 和原生库体积。R0（653ac81a）、R2（41183d31）和关闭 Rust 的 R8 均为 34887145 B，R8 为 35216933 B，增量 329788 B（0.95%），其中 Rust 库为 318224 B。隔离包统一 versionCode 254300000，R0/R2 仅对齐测试入口和隔离版本号。正式包沿用原版本策略。

每批按正序、逆序各跑一次，每组每批预热 1 次、正式 5 次。逐轮强停并确认进程消失，am start -W 仅接收目标 Activity 且状态为 COLD 的轮次。[原始结果](cold/cold.jsonl) 中 index 为 -1 的记录只作预热。

| 构建 | P50 (ms) | P95 (ms) | 等待 P95 (ms) | 电池温度中位数 (℃) |
|---|---:|---:|---:|---:|
| R0 | 282 | 375 | 381 | 28.5 |
| R2 | 280 | 325 | 330 | 28.7 |
| off | 264 | 308 | 315 | 28.7 |
| R8 | 269 | 291 | 300 | 29.0 |

R8 的进程冷启动 P95 相对 R0 -22.40%，相对 R2 -10.46%，相对同源缺库包 -5.52%。10 次样本的 P95 为最大值，默认发布需在 R15 对完整候选包重复测量。

合入 R4 后，418 项 JVM 单测和文档校验通过。安装合并后的 Debug 包，主界面冷启动成功，[蓝图交互](debug/debugE2E.log) 2/2、[几何与 JNI 契约](debug/r8merged.log) 7/7。

## 失败记录及复核

最初连续拉起测试进程时，第 10 轮在 Android 发布内容提供者时超时。[系统退出原因](diagnostics/exit-info.txt) 与同期样本单列，整批未计入结果。增加 3 秒进程间隔后重新采集完整 10 轮。冷启动首次采集也因系统返回 WARM 而中止，增加显式强停与进程检查后从头重测。

在仓库根目录执行以下命令可离线复核。

```powershell
python -B tools/bench/r8_device.py --out docs/reports/performance/R8/device
python -B tools/bench/r8_device.py --out docs/reports/performance/R8/debug
python -B tools/bench/cold_start.py --out docs/reports/performance/R8/cold
```
