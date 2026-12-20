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
