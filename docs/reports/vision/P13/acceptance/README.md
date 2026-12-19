# P13 识图验收 · 2026-12-19

Redmi K70（23113RKC6C，dae279cb），Android 17 / API 37，arm64-v8a。主包和测试包取自同一构建 261217_2207。默认精度优先通过计划规定的相对准确率、矩阵、稳定性和操作检查。**自然跨帧召回率只有 12.78%（23/180）**，当前用途以 UI 模板定位为主。智能极速档继续禁用。本轮只补测试和证据，不改变识别算法、阈值和卡片行为。

## 真实场景

[冻结的原图、帧对与标注索引](../../../../../tools/bench/vision_release.json)按应用包、图片内容、交通标志轨迹或视频序列去重。1,000 组，1,180 个不同图像文件，980 个标注目标。输入清单 SHA-256 为 `249671754883656820913f78fdaad2a3d40eae11d68eb340ccf6c62570d7c33a`。原图只在本地缓存，公开资源可能改址，下载失败或摘要不符会停止复测。

- [F-Droid](https://f-droid.org/docs/All_About_Descriptions_Graphics_and_Screenshots/) 的 660 个应用截图与 160 个原生图标沿用 P13 保留集及图标专项来源，同组只取一项，不把旧集和本表相加。应用与游戏按钮按可见功能标记位置，未逐个安装第三方应用验证点击。小图标模板边长 39 或 44 px，大图 256 px，透明模板中完全透明和完全不透明像素各至少 8%。
- [游戏内道具截图](https://www.mariowiki.com/List_of_Power_Moons_in_the_Cascade_Kingdom)来自同款游戏 7 个王国的 80 个不同场景，标注的是力量之月。覆盖不同背景和位置，不能推断跨游戏泛化能力。以上静态样本用原图裁剪模板和局部区域，重复、渐变和异色组使用清单指定区域，负例另取不相交纯色区。
- [GTSRB](https://github.com/houbensebastian/GermanTrafficSignBenchmarks) 120 条轨迹使用原始标注框，早帧截模板，后帧整图搜索。亮度组目标平均灰度差至少 12 且宽高变化均不超过 5%，缩放组两维均增大 10%～22%。
- [DAVIS 2017](https://davischallenge.org/davis2017/code.html) 60 条视频各选同一实例的前后帧，掩码外接框作真值，后帧目标周边留出搜索余量。中心位移 3～48 px，两帧共同背景中至少 10% 像素灰度变化达 24。三组是自然拍摄压力测试，姿态、模糊、曝光等因素会同时变化，不能把漏检全归于单一因素。

[逐档数据](release-summary.json)和[差例及定位偏差](release-differences.json)采用阈值 90，按输出顺序一对一匹配 IoU ≥ 0.5 的最佳剩余框。重复目标上限 100，其余为 1。完全重合列要求四边都与真值相同。

| 精确档 | 查询 | TP | FP | FN | 完全重合 |
|---|---:|---:|---:|---:|---:|
| 应用按钮 | 100 | 100 | 0 | 0 | 100 |
| 游戏按钮 | 100 | 100 | 0 | 0 | 100 |
| 游戏道具 | 80 | 80 | 0 | 0 | 80 |
| 小图标 | 80 | 80 | 0 | 0 | 80 |
| 大图 | 60 | 60 | 0 | 0 | 60 |
| 透明 PNG | 80 | 80 | 0 | 0 | 78 |
| 纯色渐变 | 60 | 60 | 0 | 0 | 60 |
| 同形异色 | 80 | 80 | 0 | 0 | 79 |
| 重复目标 | 80 | 160 | 12 | 0 | 160 |
| 亮度变化 | 60 | 4 | 0 | 56 | 1 |
| 动态干扰 | 60 | 15 | 0 | 45 | 0 |
| 缩放变化 | 60 | 4 | 0 | 56 | 0 |
| 未命中 | 100 | 0 | 0 | 0 | 0 |
| 合计 | 1000 | 823 | 12 | 157 | 798 |

精确率 98.56%，召回率 83.98%，F1 90.69%。精确档与完整参考逐条有序框、分数、倍率一致，新增 FP/FN 为 0/0。命中框平均 IoU 0.9967，左上角最大偏差 17 px。均衡档相对参考 123 组输出不同（含分数），完全重合 797，新增 FP/FN 0/0。[早期独立保留集](holdout-summary.json)另有 1,139 次查找，精确档新增 0/0，均衡档逐样本新增 1/1（各 0.088 个百分点）。历史极速算法仅作对照，在本表新增 95 个漏检。

157 个漏检均为空结果。12 个误检来自 repeat/421（2）、427、434、443、445、447（3）、454、486、489，均在正确的前两框之后。额外框分数约 0.910～0.997，保留全部为 FP。仅在标准为空时依次试多尺度、灰度，按现有输出离线推算为 843 TP、12 FP、137 FN。该策略使用已开封数据探索，需另设独立集验证误检和延迟，未启用。全局调高阈值会丢失接近 0.90 的真实命中。

## 同构建复核

- [10,000 组合成](generated-summary.json)、[1,010 组早期实图](corpus-summary.json)、[图标](icons-summary.json)、[图案](patterns-summary.json)、[满分重复目标](repeat100-summary.json)与历史摘要一致。保留 P0 的 18 个满分像素复核修正。[单项对照清单](final-checks.json)列出 P0、P11、P12、前次 P13 的适用组及本轮原始数据摘要。
- [基础矩阵](matrixAll-summary.json)共 19,200 组，17,415 个真值全部精确定位，冷、热一致。986 组阈值 100 的查询相对原始参考合计补回 1,242 个像素相同的目标，分辨率明细见[复核表](review.json)。不允许减少原命中或改变原顺序。
- [交叉矩阵](grid-summary.json)累计有效分片用时 24.92 小时。4 种分辨率 × 10 个边长 × 5 个区域 × 8 个阈值 × 4 种位置 × 3 种目标数量 × 4 种 OpenCV 线程设置 × 6 档模板量 = 460,800 组。默认线程数回读 8。清缓存和紧随的重复查询合计 921,600 批、28,569,600 次模板请求。各线程有序框、分数和倍率摘要一致，最高电池温度 40.0°C，热状态最大 0。
- 每批首模板跑指定分辨率和搜索范围，其余为同帧背景 8×8 区域的不同纯色模板，首个辅助项命中，其余必须未中。核对索引、坐标、数量及排序。此项验证批处理组合正确性，不代表 100 张大模板同时全屏搜索的吞吐量。每片 4,800 组混合耗时只作分布记录。
- 桌面应用更新后，1080 默认线程分片从仍在运行的设备进程取回完整结果，TestRunner 报告 1 通过、0 失败、0 跳过。1220 双线程首次运行时调试包被外部更新，系统退出原因为 PACKAGE UPDATED。该段未计入，恢复原构建后整片复跑通过。
- JVM 435 项，真机引擎及卡片 31 项、预览 6 项、横竖屏找图点击 1 项均通过，无跳过。Debug、AndroidTest 和 Release Native 构建通过。测试 APK 与调试 APK 通过 adb 覆盖安装，未清空应用数据。

## 14 小时长测

[原始检查点复核与逐小时统计](review.json)覆盖 315,073 帧。首尾为前后五分钟的分钟 P50 中位数，CPU 按进程 CPU 时间除以运行时间计算。每行链接含 Java、Native、PSS、温度、频率、GC、P95 和进程退出记录。

| 场景 | 秒 | 帧数 | 首段 ms | 末段 ms | 峰值 PSS MiB | CPU |
|---|---:|---:|---:|---:|---:|---:|
| [固定](endurance/fixed.json) | 1800.0 | 17943 | 0.458 | 0.386 | 192.8 | 1.0% |
| [未命中](endurance/absent.json) | 1800.1 | 17946 | 0.378 | 0.373 | 197.4 | 0.9% |
| [多模板](endurance/multiple.json) | 3600.1 | 14330 | 13.370 | 13.079 | 456.5 | 5.7% |
| [跟踪](endurance/track.json) | 3600.0 | 35712 | 4.273 | 4.211 | 196.9 | 4.8% |
| [双屏](endurance/dual.json) | 3600.1 | 14372 | 112.809 | 113.779 | 277.7 | 21.6% |
| [淘汰](endurance/evict.json) | 7200.0 | 71269 | 20.996 | 20.730 | 279.1 | 24.3% |
| [挂机](endurance/idle.json) | 28800.1 | 143501 | 12.539 | 7.901 | 241.3 | 5.8% |

双屏首次在约 295 秒时主屏中心颜色校验失败，原因未确定。失败记录单存，未放宽断言，重跑整小时 7,186 轮通过。其余场景和重跑双屏无检查点丢失、ANR 或崩溃，热状态均为 0。8 小时挂机各小时 PSS 中位数从 233.8 到 180.1 MiB，Native 低点约 25.8～26.5 MiB，未观察到持续增长。这些结果限于本机和本次时长。

## 延迟与适用范围

下列为同一设备的中位耗时，单位 ms。正式组各 300 或 3,000 次，分位数和最大值见各表。

- [局部匹配](bench-summary.json) 320×224 搜 48 px 命中，参考 / 精确 / 均衡为 8.643 / 8.597 / 1.685，未中为 8.552 / 8.550 / 9.895。透明命中为 15.845 / 15.834 / 15.814。144 px 命中参考 / 均衡为 5.465 / 7.271。[全屏](full-summary.json) 1080×2400 搜 96 px 命中参考 / 均衡为 186.563 / 45.782，未中为 193.118 / 237.007。均衡回退有代价，保留精确默认。
- [卡片](cards-summary.json)固定位置为 0.089，画面变化为 0.863，直接 JNI 分别为 0.763 和 0.764。静态复用收益不能外推到动态帧。[批量](batch-summary.json)副屏小区域单中，独立取帧 / 同帧逐张 / 批量，10 模板为 4.369 / 0.987 / 0.982，50 模板为 20.122 / 2.237 / 1.545。共享帧贡献了大部分收益。
- [主屏](main-summary.json) 300/300，端到端 355.057，取帧 354.580。[虚拟屏首轮](hot/virtual-summary.json) 39.1°C 时 1.653，[第二轮](hot/virtual-second-summary.json) 32.9°C 时 1.559。两轮各 300/300。[静置后复测](virtual-summary.json) 31.1°C 时仍命中 300/300，端到端 1.266，比 P11 的 1.024 增加 0.242（23.7%）。取帧 1.159，比 P11 增加 0.228，匹配 0.107，同帧参考 0.112。主要差值在取帧，绝对增量不足 0.25 ms。不同构建与温度的影响无法独立分离，未证明取帧提速，继续采用按需直接取帧。
- [线程](threads-summary.json)、[满分](perfect-summary.json)和[均衡满分](perfectBalanced-summary.json)保留原始对照。[高负载时的附加数据](hot/)也保留。不同时间的整机速度差异明显，按同轮参考判断收益。没有证据支持全面替换 OpenCV。精确增量优化需保留未变化区域中的次优候选，并在数值不确定时完整回退。

## 复现

沿用[首轮流程](../README.md)的构建、真机授权和环境。Python 3.11 以上、Pillow、完整 Git 历史和公开数据源网络访问。原始 JSONL 位于本机 build/vision。执行前将旧构建的 grid 目录单独归档。各组串行运行，主屏测试保持专用测试页前台，不能同时装其他 APK。逐项设备测试输出用 adb shell am instrument -w -r 保存为 p13core.log、p13overlay.log、p13click.log，按[测试清单](final-checks.json)检查每个用例。

```powershell
python -B tools/bench/vision.py -s dae279cb release generated corpus holdout icons patterns repeat100 perfect perfectBalanced matrix matrixAll bench full threads cards batch
python -B tools/bench/vision.py -s dae279cb main virtual
python -B tools/bench/vision_endurance.py -s dae279cb fixed absent multiple track dual evict idle
python -B tools/bench/vision_grid.py -s dae279cb
$runner = "top.bogey.touch_tool.debug.test/androidx.test.runner.AndroidJUnitRunner"
adb -s dae279cb shell am instrument -w -r -e class top.bogey.touch_tool.utils.VisionEngineDeviceTest,top.bogey.touch_tool.utils.VisionMatchDeviceTest,top.bogey.touch_tool.bean.action.image.ImageMatchModesDeviceTest $runner > build/vision/p13core.log
adb -s dae279cb shell am instrument -w -r -e class top.bogey.touch_tool.ui.blueprint.picker.ImagePickerPreviewDeviceTest -e visionOverlay true $runner > build/vision/p13overlay.log
adb -s dae279cb shell am instrument -w -r -e class "top.bogey.touch_tool.service.display.DisplayContractTest#landscapeTaskFindsAndClicksRightEdgeImage" -e displayShizuku true $runner > build/vision/p13click.log
python -B tools/bench/vision_acceptance.py
```
