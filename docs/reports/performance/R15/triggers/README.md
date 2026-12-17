# R15 受控触发入口

2026 年 12 月 17 日，Redmi K70（23113RKC6C，dae279cb），Android 17、API 37、arm64、120 Hz。隔离 Release `.r0` 构建 `8eef07e9`，开启 Rust 任务开关。共 8 次业务执行，2 次 Rust 顺序链、6 次 Java 整任务回退，全部完成各 1 步。6 份临时任务均已移除，最终在途实例及原生句柄均为 0。

| 路径 | 执行结果 | 对照 |
|---|---|---|
| MCP 调用 | 1 次 RUST_VM | 等待任务完成，错误 HTTP 方法和不存在的工具均不启动任务 |
| HTTP 手动入口 | 1 次 RUST_VM | 与 MCP 选择同一任务。不存在的任务返回 404 |
| HTTP 服务器卡 | 1 次 JAVA_FALLBACK | 回环 TCP 收到的中文和补充字符正文经真实针脚传递，由响应卡原样回写 |
| 到点触发 | 1 次 JAVA_FALLBACK | 禁用时零次，启用时定时投递给系统接收器，记录一次闹钟重排请求 |
| 通知 | 2 次 JAVA_FALLBACK | 类型不符时零次，两条匹配的通知正文均与对应运行副本一致 |
| 广播 | 1 次 JAVA_FALLBACK | 先排除名称不匹配的事件 |
| 电量事件 | 1 次 JAVA_FALLBACK | 连续两次相同上报只执行一次，任务读取到 37% |

仅验证应用侧派发和执行。采用本地回环、合成事件、受控提交线程和重排计数，未申请系统权限，没有实测待机唤醒、厂商限制、真实通知监听或无障碍授权连接。首轮环境采集因尚未创建 Activity 失败，在读取刷新率前先初始化压测窗口后完整复跑。未将中断轮次计入结果。

[采样环境](triggers-env.json) · [原始记录](triggers.jsonl.gz) · [测试结果](triggers.log) · [构建摘要](sha256.json) · [原生符号核对](symbols.json) · [复跑方法](../../../../../rust/soak.md#入口回归)

离线运行 `python -B tools/bench/triggers.py report --out docs/reports/performance/R15/triggers` 可复核原始记录的 SHA-256、路径、步数、任务归属和清理。符号文件与 APK 的 Build ID 匹配，六个 JNI 导出均能映射到源码。该项属于符号解析演练。
