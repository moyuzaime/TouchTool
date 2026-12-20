# V3.1 兼容性复核

2026-12-20，Redmi K70（23113RKC6C，dae279cb），Android 17。[主包与测试包 SHA-256](apk.json) 按构建记录。此处为 S1～S4 的分项测试，正式矩阵与长测须另行冻结。计数只取 instrumentation 状态码 0。不同组可能覆盖同一行为。

| 构建 | 原始证据 | 实测范围 |
|---|---|---|
| Debug S1 | [详细日志](debug-log.txt) | 3 项通过，JSON、切换与迟到分支。基于 0cd3e38e 加入随后提交的三份详细日志测试 |
| c92e9299 | [日志等待](detailWait.txt)、[写入](detail-write.txt)、[读回](detail-read.txt) | 等待组 5 项通过，跨进程方法按参数跳过，随后分别运行写入和读回，均通过 |
| b60d7133 | [蓝图与悬浮窗](s4-special.log) | 29 项通过。含动态针脚 250 次增加和 250 次删除、万卡重开、导出、撤销、排序、横竖屏、内存回收。连续画布用例跳过，独立归入 S7。悬浮窗使用 Activity 宿主核对细条和动画误触，不覆盖系统窗口贴边 |
| b60d7133 | [设置与连线](s4-theme.log) | 13 项通过，包含主题取色、选择组、连线与智能接管设置 |
| b60d7133 | [动作](s4-action.log)、[窗口](windows/windows.jsonl.gz) | 4 项动作测试通过。真实本包面板两条路径各移动 24 px、点击一次，卸载后零句柄。节点执行为 Java 或整图回退 |
| b60d7133 | [T15](t15/runtime.jsonl.gz) | 混合与裁剪各 10/10，另有预热。每轮 10 次图像识别及有序模拟触摸请求，未向第三方应用注入手势 |
| b60d7133 | [识图](coexist/smoke-vision.jsonl.gz)、[虚拟屏](coexist/smoke-display.jsonl.gz) | 各 10 秒短测，工作量分别为 1653、10。两小时项目另外验收 |
| Debug S1 | [运行按钮](s4-run.log)、[图像与 OCR](s4-picker.log) | 1 项任务停止与隔离、40 项预览、保存、撤销重做、目标定位和实时匹配通过，无跳过 |

复核受控窗口及短测数据时，在仓库根目录运行以下命令。报告脚本会在指定目录生成摘要。

```powershell
python -B tools/bench/windows.py report --out docs/reports/performance/R15/v31/windows
python -B tools/bench/engine_soak.py report --out docs/reports/performance/R15/v31/coexist
```

## 识图准确率

Debug S1 使用 [P13 冻结输入](../../../../../tools/bench/vision_release.json)和原有合成规则。复测[真实 1,000 组](vision/release-summary.json)和[合成 10,000 组](vision/generated-summary.json)的逐档结果摘要、准确率记录均与 [P13 验收](../../../vision/P13/acceptance/README.md) 完全一致。真实样本中标准档、均衡档相对参考的[新增误检和漏检](vision/release-differences.json)均为 0。自然跨帧的 23/180 召回限制仍然存在。此处仅核对结果，未将 Debug 识图耗时与隔离 Release 对比。

[真实记录](vision/release.jsonl.gz)与[合成记录](vision/generated.jsonl.gz)解压后的 SHA-256 对应各自摘要中的 rawSha256。重采集用同一构建的 Debug 与 DebugAndroidTest，在备有冻结素材的工作区运行以下命令。

```powershell
python -B tools/bench/vision.py -s dae279cb release generated
```

## S5 冻结构建

[构建清单](frozen.json)记录三对隔离包。A 和 B 的 APK、原生库大小、测试包摘要分别与 [R0 对照](../../R12/ref-A/package.json)及 [R2 对照](../../R12/ref-B/package.json) 相同。均沿用原执行实现，隔离版本号和蓝图探针按可比口径统一。候选沿用 S4 验证过的 b60d7133 主包及测试包。413f3cdc 与该版本的 app、rust 和 gradle 目录相同。三对 APK 统一签名，主包均为 top.bogey.touch_tool.r0，versionCode 为 254300000。C、D、E 只切换同一候选的开关。采集器版本与 APK 来源分别记录。

Debug 和隔离 Release 的 JVM 单测各 436 项通过。普通 Release 在独立工作区生成未签名 APK，未覆盖设备正式应用。Debug [运行与停止](s5-debug.log)通过。文档检查通过。候选保留主线绘制路径和 Java 默认执行。密集图 120 Hz 指标待复核，实验性裁剪不进入候选。

```powershell
.\gradlew.bat --max-workers=3 -PrustCore=true checkDocs :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease
.\gradlew.bat --max-workers=3 -PrustCore=true -Pr0Benchmark=true :app:testReleaseUnitTest :app:assembleRelease :app:assembleReleaseAndroidTest
```

[R15 复测说明](../../../../../tools/bench/R15.md)中的构建目录替换为 `build/r0/v31/builds`。当前批次冷启动、五组和长测分别写入 `build/r0/v31/cold`、`build/r0/v31/matrix`、`build/r0/v31/long`。已存在的采集目录只可按同一构建续测。

## S6 首次冷启动

[环境](cold/env.json)、[样本](cold/cold.jsonl)、[未计时记录](cold/excluded.txt)、[统计](cold/summary.json)均保留。按 A、B、E 及 E、B、A 执行。每组每批排除一次预热，正式计入 10 次。遇到刚安装的进程未退出，重新强停并确认退出才开始计时。未排除任何有效慢启动。E 是同一候选包的进程启动，不说明 Rust 实际执行。

| 应用 | 计入次数 | TotalTime P50（ms） | P95（ms） | 最大值（ms） | 温度中位数（℃） |
|---|---:|---:|---:|---:|---:|
| A | 20 | 272 | 305 | 313 | 23.3 |
| B | 20 | 270 | 309 | 311 | 24.4 |
| E | 20 | 277 | 377 | 384 | 25.0 |

E 较 A 多 593,988 字节，符合 4 MiB 上限。冷启动 P95 增幅 23.61%，超过 5% 预算。E 首批索引 3 用时 377 ms，次批索引 2 和 5 分别为 359 和 384 ms。该项不通过。原始样本只含电池温度，未记录每次冷启的系统热等级，不能据此定位根因。

## S6 五组短测

[构建与顺序](matrix/manifest.json)对应 20 个独立进程，正向 ABCDE、反向 EDCBA。每组每轮 550 个运行样本、170 个蓝图样本，预热另存。A 每轮 680/720，T08 超时 2、4、8 分支与 T15 显式全图各失败 10 次。B、C、D、E 每组每轮 720/720。T12 需单独挂机 8 小时。

[计时及通过数](summary/timings.csv) · [内存与 GC](summary/resources.csv) · [实际执行与 JNI](summary/engine.csv) · [帧间隔与超帧率](summary/frames.csv) · [配对比较](summary/comparisons.csv)

420 项配对里 392 项可比、16 项历史故障已修复、12 项温差超过 3 ℃。这 12 项均在正向 A 对 E，含 T01 全部、T02 两档和 T03 万次。反向没有温差超限项。空白表示无数据或不可比。A、B 与候选来自不同版本，B 对 D 包含后续 Java 改动。C 对 E 同包同画布，按实际路径判断 Rust 收益。

### 执行

表中各格依次为正向、反向 P50，耗时单位 ms。T13 从创建至压栈，包含准备与复制。每轮 T01 千步 30 次、T13 百次。

| 组 | T01 千步 | T01 万步 | T13 千卡 | T11 关日志 | T11 开日志 |
|---|---:|---:|---:|---:|---:|
| A | 225.99 / 230.37 | 2091.09 / 2064.11 | 207.22 / 208.75 | 14.32 / 15.12 | 29.62 / 30.91 |
| B | 171.68 / 179.55 | 1641.94 / 1602.90 | 172.90 / 171.02 | 11.82 / 10.97 | 30.62 / 25.28 |
| C | 85.81 / 82.23 | 842.30 / 805.48 | 77.14 / 79.18 | 5.78 / 6.09 | 19.98 / 18.66 |
| D | 34.83 / 35.76 | 288.14 / 292.51 | 29.99 / 29.95 | 3.07 / 2.90 | 18.00 / 18.80 |
| E | 33.05 / 35.67 | 281.15 / 320.15 | 28.48 / 30.37 | 2.82 / 3.13 | 18.15 / 17.48 |

- C 到 E 千步耗时下降约 61% / 57%，反向 A 到 E 下降约 85%。T13 的 E 两轮各 100 次命中、0 次编译，句柄起止中位数均为 6。T13 P95 从 A 的 220.71 / 217.93 ms 降到 33.78 / 36.39 ms，满足重复启动降幅 50%。
- E 的 T01 固定链及其探针轮、T11、T13 实际走 Rust。各场景完整 JNI 时间占比的 P95 最高 1.02% 以内，包含原生计算，不能推断冷编译成本。T02、T03 十万次均为直接 Java，反向吞吐约为 A 的 93 倍、35 倍。T04～T08 和 T15 的输出通过不代表 Rust 已支持对应动作。
- 千步链 Java 分配中位数 C 为 38.41 MB、E 为 11.15 MB。反向 A 为 156.34 MB、E 为 11.15 MB，累计 GC 时间中位数 80 / 0 ms，阻塞 GC 均为 0，无法计算停顿降幅。Native 总量含 Rust，避免重复相加。该批未独立测量 C++ 存活量。
- T11 每档只有 10 次，E 开关差值约 15.33 / 14.35 ms，未证明附加耗时下降 30%。须结合[同引擎日志专项](../../R14/detail/README.md)的原路径、优化和关闭三组及排空时间判断。复制、针脚查询、连线解析、空间查询仍以各自专项为准。

### 蓝图

可交互、补齐取 P50，单位 ms。PSS 单位 MiB，按每次打开前后差值取中位数。帧间隔取 120 Hz 平移 P95，三个规模分列，单位 ms。

| 轮次与组 | 千卡补齐 | 千卡 PSS | 千卡 View | 千线 | 五千线 | 万线 |
|---|---:|---:|---:|---:|---:|---:|
| 正 A | 268.55 | 23.45 | 213 | 24.959 | 24.965 | 24.966 |
| 正 E | 124.35 | 42.75 | 5 | 16.644 | 16.648 | 16.643 |
| 反 A | 267.57 | 22.96 | 213 | 24.970 | 24.974 | 24.957 |
| 反 E | 126.49 | 42.64 | 5 | 16.644 | 16.644 | 16.645 |

- E 首次可交互，100 张为 231 / 225 ms，千张 284 / 286 ms，三千张 415 / 415 ms，万张 888 / 881 ms。各档满足基础目标。补齐耗时下降约 54% / 53%，View 数下降约 98%。T14 每组每轮 100 次切换成功。
- 千卡 PSS 未达到下降 30% 的要求。旧渲染器 D 也达到 43.86 / 44.23 MiB，需分段检查读入分配和 GC。三档密集平移均超过 12 ms，E 各档超过 8.3 ms 的比例均为 100%。缩放、拖卡和逐档超帧率见帧表。未据此启用新路径。

### 离线复核

在仓库根目录复制原始记录到空目录，避免派生文件写入归档目录。

```powershell
$dst = Join-Path $env:TEMP ([guid]::NewGuid().ToString())
Copy-Item docs/reports/performance/R15/v31/matrix -Destination $dst -Recurse
python -B tools/bench/r15_matrix.py --out $dst
python -B tools/bench/r15_summary.py $dst --out "$dst/summary"
```

### 冷启动扩样

同一批冻结 APK 改用 EAB、BAE 顺序，每批排除一次预热，各计 20 次。[环境](cold40/env.json) · [全部样本](cold40/cold.jsonl) · [未计时记录](cold40/excluded.txt) · [统计](cold40/summary.json)。

| 应用 | 扩样次数 | P50（ms） | P95（ms） | 最大值（ms） | 电池温度中位数（℃） |
|---|---:|---:|---:|---:|---:|
| A | 40 | 270 | 321 | 382 | 30.4 |
| B | 40 | 266 | 305 | 377 | 30.6 |
| E | 40 | 263 | 301 | 310 | 30.1 |

本批 E 的 P95 较 A 下降 6.23%。两批各组全部 60 次合并后的 P95 为 A 318、B 306、E 310 ms，仅供观察。两批环境温度和顺序不同，首批超预算仍然保留。未证明持续退化，也未证明所有批次均满足预算。离线复核可在副本上运行 `python -B tools/bench/cold_start.py --out <冷启动目录>`。
