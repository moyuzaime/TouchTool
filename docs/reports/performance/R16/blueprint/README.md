# R16 蓝图读档与绘制分段诊断

## 读档实验复核

2026-12-20 复核 K70 的两组 E 组历史隔离测试。每组按 100、1000、3000、10000 张卡执行，各档 1 次预热、10 次正式运行。两组千卡、三千卡的电池温度中位数均为 30.4 ℃，每轮首屏核验 4 张卡和 3 条线。下表给出中位数。分配、堆、PSS 和 GC 逐轮取 `resources − before`，退出 PSS 取 `exit − before`，单位 MiB。解析时间取 `parseNs`，单位 ms。原测试退出后请求过 GC。

| 记录 | 卡数 | 解析 | 分配 | Java 堆 | Native 堆 | PSS | GC 次数 | 退出 PSS |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| [alloc1](alloc1-t09.out.gz) | 1000 | 51.07 | 18.71 | 18.69 | 5.79 | 27.20 | 0 | +0.01 |
| [alloc2](alloc2-t09.out.gz) | 1000 | 36.85 | 15.36 | 15.36 | 5.80 | 22.93 | 0 | 0.00 |
| alloc1 | 3000 | 125.98 | 51.32 | 32.81 | 6.05 | 39.95 | 1 | +0.01 |
| alloc2 | 3000 | 86.84 | 41.35 | 41.33 | 5.79 | 52.91 | 0 | +0.05 |

[alloc1 兼容性](alloc1-compat.log.gz) 11 项和 [alloc2 兼容性](alloc2-compat.log.gz) 14 项均通过。两包 `classes4.dex` 中只有 alloc2 包含 `restoreExecutePin` 与 `archiveConstructor`，对应 `7954ef28` 的执行针脚恢复和构造器缓存实验。两包版本、采集时间和实现均有差异。以下为本地归档包的 SHA-256，旧输出没有逐进程安装包哈希。

| 目录 | 主包 | 测试包 |
|---|---|---|
| alloc1 | `fb8b2af1a371a9e7b01d532fd5e9a0ee92f81e3454ebe4c82bcc3875ca692892` | `c61b8da7a0c35b033dedc0622f183c0cbffeebfb9c495def9bdc90deddbeddfe` |
| alloc2 | `025ba94560ba51a346925a0477eff3360e9006263c44a63127d4d5876ca79bae` | `505d659f68ae12d84964d70ae992e0afc7abda5e59fb2f1b48c8e26b99e7b7b4` |

三千卡在 alloc1 每次观测到一次 GC，alloc2 每次都为零。分配总量下降的同时，采样时堆和 PSS 增大。千卡 PSS 仍未达到原有降幅目标。两项读档实验均保留在分支中，后续按阶段观察自然 GC、分配和退出释放，再决定试验范围。

## 独立短测

[R7 密集平移](../../R7/v31/README.md)在 120 Hz 下三个规模的 P95 均接近 16.65 ms。跳过被覆盖连线的实验出现 99 个差异像素。保留现有绘制路径，用窗口记录检查绘制录制、同步、命令提交、交换缓冲和 GPU 各自的耗时。

使用带 Rust 的隔离 Release 和同构建 AndroidTest。主调度确认 K70 空闲、已核对两包摘要后串行运行，选择新的输出目录。另测三千卡内存或五千、万线平移时单独更换 `phaseSize` 和文件名。

```powershell
$runner = "top.bogey.touch_tool.r0.test/androidx.test.runner.AndroidJUnitRunner"
$class = "top.bogey.touch_tool.ui.blueprint.BlueprintBenchTest"
$out = New-Item -ItemType Directory -Path ("build/blueprint-" + [guid]::NewGuid())
adb -s dae279cb shell am instrument -w -r -e suite blueprintPhases -e group E -e only T09 -e rounds 3 -e phaseSize 1000 -e class $class $runner > "$out/t09.log"
adb -s dae279cb shell am instrument -w -r -e suite blueprintPhases -e group C -e only T10 -e panCoverage R7j -e rounds 3 -e phaseSize 1000 -e class $class $runner > "$out/t10.log"
python -B tools/bench/blueprint_phases.py "$out/t09.log" "$out/t10.log"
```

- T09 在窗口挂载、读取、解析、建图返回、补齐、交互完成、卸载和空闲 300 ms 后分别取样。诊断不请求 GC。差分保留负值。分配从上次探针结束开始计，`probeNs` 单列探针成本。`scene` 的主线程探针会影响首绘，累计时间不可用于正式判定。
- T10 复用正式手势和布局。在独立线程复制窗口帧，按实际 VSYNC 精确匹配前 12 个区间起点，第 13 个回调用来定位尾帧。报告中的 `alignment` 按轮列明收到和匹配的回调数、尾帧、未匹配项、丢报、额外记录以及重复项的原始行号和冲突值。行号从本轮 `frameMetrics` 数组的 0 开始。`metricsNs` 对每个区间起点的每个字段只取全部回调一致且可用的值。冲突或缺测不猜值。`callbackMetricsNs` 另报全部匹配起点的有效回调分布。窗口指标可能重叠，不能相加。重复、计数缺失、丢报或尾帧未收到时 `complete` 为假。采集结果只用于诊断，旧门槛和原矩阵保持不变。

## K70 千卡与千线短测

2026-12-20，隔离 Release `261220_1830`，每项一次预热和三次正式采样。下列附件保留完整原始输出。可直接用上面的分析脚本读取两个压缩包。

- [T09 千卡 E 组](t09-1000.log.gz)的读取、解析和建图中位数分别为 2.622、51.742 和 1.764 ms。解析期间分配中位数为 30,244,864 字节，PSS 增量中位数为 29,586 KiB。自然回收与探针对分段结果有影响。
- [T10 千线 C 组 R7j](t10-1000.log.gz)含 104 条窗口回调，每轮 13 个 VSYNC 各两条。52 对回调均只有 DEADLINE 不一致。正式三轮的 72 条起点回调对应 36 个平移间隔，另有 6 条尾帧回调。其余 26 条属于预热。按帧统计截止时间有效数为 0，完整性未通过。
- 36 个间隔 P95 为 16.640 ms，其中 8 个超过刷新周期。按 VSYNC 一致值统计，命令提交、未知等待、绘制和 GPU 耗时 P95 分别为 11.694、11.357、0.839 和 2.893 ms。窗口数据尚不能确定单条连线或具体卡片的耗时。

## 系统首选帧时间线复查

K70 [双包摘要](../timeline1/manifest.json)对应 [T09](../timeline1/t09-1000.log.gz) 与 [T10](../timeline1/t10-1000.log.gz)。复用上述命令。千卡读取、解析、建图中位数依次为 2.293、48.524、1.365 ms。读档复核保留现有 JSON 路径，不合入历史试验。

Android 13 及以上在 T10 诊断平移时另外保存系统首选帧的帧时间、VSYNC ID、截止时间和预计呈现时间。分析脚本逐轮核对全部 13 个时间戳及编号，第 13 帧只作边界。三轮共 36 个区间，系统首选截止时间相对帧起点的预算中位数 13.667 ms，P95 为 21.985 ms。预计呈现时间均比首选截止时间晚 10.333 ms。预算不代表实际绘制耗时。

同一批窗口回调仍有重复与截止时间冲突，按帧统计的有效截止时间为零，完整性未通过。保留原始值，不用系统首选值填补。正式测试的回调和判定不变。
