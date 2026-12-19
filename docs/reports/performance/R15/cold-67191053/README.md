# 历史候选 67191053 的冷启动复核

仅供版本间追溯。此处 E 是旧候选安装包的应用冷启动，未运行带执行开关的任务，不能据此判断 Rust 虚拟机的执行耗时。V3.1 需对冻结后的构建重新采样。

首轮完成 A、B、E 各 11 条后，反向批次强停后进程仍存在。保留[失败原因](first/failure.txt)、[配置](first/env.json)和[不完整样本](first/cold.partial)，未纳入统计。复测的[四次排除](excluded.txt)均发生在预热，确认原进程退出后重试。

复测按 A、B、E 及 E、B、A 的顺序交错执行。每批每组排除 1 次预热，正式计入 10 次，每组共 20 次。三份应用包的 SHA-256 与大小同[环境记录](env.json)一致。[原始样本](cold.jsonl)可复算[摘要](summary.json)。

| 组别 | TotalTime P50（ms） | TotalTime P95（ms） | APK 字节 |
|---|---:|---:|---:|
| A | 264 | 298 | 34,887,145 |
| B | 270 | 298 | 34,887,145 |
| E | 265 | 303 | 35,419,381 |

E 相比 A 增加 532,236 字节，arm64 的 libtouch_core.so 未压缩大小为 455,120 字节。冷启动 P95 相差 5 ms。启动时延仅描述本次样本。

在仓库根目录复算，命令会写回本目录的摘要。

```powershell
python -B tools/bench/cold_start.py --out docs/reports/performance/R15/cold-67191053
```
