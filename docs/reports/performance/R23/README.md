# R23 候选验收

## 构建与适用范围

| 构建 | 来源 | 验证范围 |
|---|---|---|
| [隔离包](candidate.json) | dd8ec075，启用 r0Benchmark 和 rustCore，35,541,405 字节 | K70 独立包名 top.bogey.touch_tool.r0，使用基准运行入口 |
| [测试包](candidate.json) | 3ea09af9，应用源与 dd8ec075 一致 | 仅调整编辑器测试宿主。以下兼容性样本全部使用摘要 33d7e2a6… 的测试包 |
| [普通 Release](release.json) | dd8ec075，启用 rustCore，35,497,821 字节 | 项目签名构建和 v2 验签通过，未覆盖日常应用。交付包独立真机验证待完成 |

[包内容对照](size.json)显示普通包少 43,584 字节。两包的声明契约一致，基准包的 Rust 库带测试入口。签名、包名、原生库不同，隔离测试不能证明普通包全部行为。未启用实验 R8。原始 APK 和原生符号仅保留在本机。冻结清单内 appSource 和 testArgs 分别记录应用、测试包的实际来源和参数。

## 兼容性短测

- [x] [安装清单](compat/manifest.json)、两份 APK、原生库与符号的 SHA-256 和 GNU Build ID 在本机交叉核对。归档离线复查只复核清单和日志。
- [x] [31 份日志](compat) 共 222 次运行、217 个不同方法、762 条回传，无跳过。核对 243 项动作结构、历史回放、保存及编辑、网络和系统回执、日志失败与并发。跨进程读写记录在 [调用回执](compat/diskReceipt.jsonl) 中。
- [x] 编辑器 6 项、横屏 4 项、取图与 OCR 14 项、蓝图专项 29 项、主题和交互 13 项、纹理 5 项。专项包含 500 次动态针脚编辑。内存压力后离屏缓存从 673,248 字节降至 0。
- [x] 前后台 100 次均保留原 Activity，每次 Rust VM 执行 1,000 步，结束时存活句柄为 0。恢复前台 P95 为 123 ms，进入后台 P95 为 237 ms。详细分布见[本机复核](compat.json)。
- [ ] 独立验证普通包和依赖真实服务的全部场景。单独的 [Debug 运行按钮](debug-run.log) 在[另一构建](debug-manifest.json)验证任务停止与隔离。此后 Debug 无障碍组件未列为启用，未写入系统设置。S4 尚有 26 项依赖无障碍的预览场景未在本轮验证。受控撤权与锁屏不代表真实系统撤权或锁屏，未覆盖进程死亡。

早期试跑中，后台启动 ScreenActivity 被 ROM 拒绝。预先启动主页会被测试框架清理，ActivityScenario 收尾还触发跨包确认。出现阻塞后主机终止了试跑，产生的 Process crashed 回执保留在本机，不计作通过。新测试从前台直接打开应用内页面，按任务匹配旋转后的实例并直接关闭，不更改权限。

离线复核命令如下。完整文件核对可改传本机 build/v40/reference/candidate 目录。

```powershell
python -B -X utf8 tools/bench/r23_compat.py docs/reports/performance/R23/compat --frozen docs/reports/performance/R23/candidate.json
```

## 统一性能对照

- [x] [五组原始样本](matrix)按 ABCDE 和 EDCBA 顺序执行，每组每轮 720 个正式样本，另有 42 个预热。A 是原始 Java，B 是优化 Java，C 关闭 Rust，D 关闭编辑器加速，E 同时开启。C、D、E 为同一应用与测试包。边界频率见[采集记录](matrix-env)，不代表整个区间的频率。
- [x] [V3.1 与 V4.0](pair)各两轮，顺序为旧、新、新、旧，均使用 E。每轮 720/720。五组与配对合计 10,080 个正式样本，588 个预热样本。归档复算所得完整 JSON 与原始结果字节一致。
- [x] [各场景分位、路径和分配](matrix.md)与[重复退化清单](comparison.json)记录全部结果。A 两轮各 680/720，2、4、8 分支的 T08 超时和 T15-clip 各失败 10 次。B 至 E 每轮均为 720/720。五组 404 项可比、16 项历史失败后续已通过，新旧版 84 项可比，无温差超限。T12 单独采集。
- [ ] 千卡增量 PSS 中位数 A 为 33,792 / 36,744 KiB，E 为 43,608 / 43,656 KiB，未降低 30%。千卡可交互时间中位数由 400.11 / 407.03 ms 降至 290.99 / 280.95 ms。万线平移 P95 从 24.95 / 24.95 ms 降至 16.64 / 16.64 ms，仍超过 12 ms。
- [ ] 五组间有 31 个指标在两个方向都增加超过 5%，其中 C 对 E 为 9 个。V3.1 对候选另有 6 个。[各 30 轮单场景对照](focus.md)中，6 个版本差异均未再次双向超限。同包 C 对 E 的 T04/50 中位数和 P95 仍双向超限，走 java-direct 且计时段 JNI 调用为零。该入口直接创建 Java 执行上下文，执行条件链和短路断言，不能用这组数据推断 Rust 计算提速或退化。保留性能风险，不扩大启用范围。

复现单场景时使用 [C/E](focus) 或[新旧版](focus-pair)目录对应的 runtime-env.json 中的 flags。每种场景使用独立进程，复核正反两轮。第一次补充版本对照在末组连接本机 ADB 失败，未收到该组数据。中断批次留在本机，归档使用全新目录重跑的四组完整样本。

```powershell
$d = "docs/reports/performance/R23"
python -B -X utf8 tools/bench/r23_matrix_check.py --out "$d/matrix" --frozen "$d/candidate.json" --pair "$d/pair"
```

## 综合业务预检

- [x] 同一候选在 K70 私有虚拟屏完成校色、定向输入、ML Kit OCR 和页面结果核对。[120 秒记录](smoke/status.json)共 232 轮、2 次停止重启。最终在途执行、引擎句柄、缓存字节和原生错误均为零。仅作为正式长测的前置检查。
- [ ] 九项正式长测和独立功耗证据单独验收。

```powershell
python -B -X utf8 tools/bench/r23.py check --out docs/reports/performance/R23/smoke
```
