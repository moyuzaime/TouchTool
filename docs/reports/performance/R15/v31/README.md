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
