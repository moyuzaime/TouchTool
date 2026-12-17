# R1 基础针脚复制验收

[开发方案](../../../核心性能架构升级开发方案.md#r1) · [42 个注册项与所有权](registry.md) · [对照分位表](summary.csv) · [原始复制样本](copy.jsonl.gz) · [运行回归](runtime.jsonl.gz) · [第二轮](repeat/runtime.jsonl.gz)

## 范围与结论

**R1 通过。** `PinBase.FAST_PIN_COPY` 默认开启，关闭即恢复原 `GsonUtil.copy`。识别具体类和 Type/SubType 后，9 种包装走字段复制。存档、整张卡、整个任务仍用原有序列化。R1 不引入 Rust、JNI 或界面选项。

基点为修复两项 R0 失败后的 `02666fbd`。真机 Redmi K70（23113RKC6C / dae279cb），Android 17，arm64-v8a，1440 × 3200，560 dpi。Release `261217_0850`，构建时 HEAD 及驱动参数见[复制环境](copy-env.json)和[运行环境](runtime-env.json)。性能对照用同一 APK 同一输入交替切换开关。基线与候选分别为关和开。

## 逐项验证

| 条目 | 验证及结论 |
|---|---|
| 复制契约 | 反射核对 42 个注册项，逐项比较两条路径的实际类、Type、SubType、序列化与重置。JVM 覆盖空包装内容、负值、正负零、最小非零值、上下界、非有限数拒绝、旧 NUMBER/NORMAL、反向范围和越界坐标。真机覆盖矩形原始坐标、屏宽、空值和锚点。 |
| 所有权 | 重置副本不改变源值。用真实动作返回方法检查列表和字典按引用传递，主动复制后修改元素互不影响。位图按原约定共享，下拉多选保留选项。 |
| 编辑契约 | 真实 PinView 编辑、复制延迟卡、撤销、重做和针脚身份校验通过。另跑连线手势和条件列表的编辑、重载和旧格式恢复。 |
| 调用路径 | ART 方法跟踪在独立轮同时执行 9 类 copy/newCopy。关闭时检测到 PinBase 与 Gson，开启后检测到 PinBase 与 FastPinCopy，未发现 Gson。正反两轮均有非空跟踪，检测记录在[汇总](summary.json)中。 |
| 耗时 | 18 个组合里降幅最小的一组，P50 降低 90.13%，P95 降低 87.36%，均超过 60%。 |
| 分配量 | 相同次数下，最小 P50 降幅 97.02%，最小 P95 降幅 97.00%。按 ART 进程分配计数采样，存在分块计数和后台线程噪声。 |

每个组合每侧预热 1 轮，正式 30 轮，每轮 1000 次。交替 AB/BA，保留对象数组至计时结束，序列化校验在区间外。共 1080 个正式批次。下表为每千次复制的 P50，耗时单位 ms，分配单位 KiB。P95、P99 和 GC 计数见分位表。

| 组合 | 耗时关 / 开 | 分配关 / 开 |
|---|---:|---:|
| PinDouble.copy | 7.636 / 0.043 | 15808 / 32 |
| PinString.copy | 7.888 / 0.031 | 16000 / 32 |
| PinPoint.copy | 11.314 / 0.053 | 19488 / 64 |
| PinArea.copy | 20.369 / 0.194 | 24031 / 48 |
| PinArea.newCopy | 24.165 / 2.385 | 24686 / 735 |

## 复现

```powershell
.\gradlew.bat -Pr0Benchmark=true :app:assembleRelease :app:assembleReleaseAndroidTest
adb -s dae279cb install -r app/build/outputs/apk/release/app-release.apk
adb -s dae279cb install -r app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
python -B tools/bench/r1.py -s dae279cb --out build/r1/copy
python -B tools/bench/r1.py --out docs/reports/performance/R1
python -B tools/bench/r0.py runtime -s dae279cb --out build/r1/runtime
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest checkDocs
```

## 运行回归与限制

- 同一真机两轮执行矩阵各 550/550，包含已修复的 T08 和 T15。千卡正常链 runNs 中位数为 169.30 / 151.47 ms，万卡为 1576.23 / 1391.06 ms。R0 同组为 237.43 / 2035.56 ms。整链仍包含任务级 Gson，不能将值复制专项的降幅套用到端到端耗时。
- T02 十万次计算中位数为 51.88 / 46.13 ms，T03 十万次读写为 150.05 / 150.95 ms。这两组电池温度中位数为 21.2 ℃，与 R0 相差 3.9 ℃，不作跨版加速比。复制验收采用上面的同进程交错结果。
- 首轮 T01 第一个正式样本进程尚未发生 GC，Java 堆 476.68 MiB，PSS 642.04 MiB，超过预算提醒线。下一普通轮 Java 堆回到约 83 MiB。第二轮全矩阵正式样本 Java 堆峰值 232.67 MiB，PSS 峰值 365.60 MiB。R0 前两次预热也有首次 GC 前的堆增长。保留异常样本，不在产品里强制 GC，不能把进程首个 GC 前的读数解释为长期保留量。后续版本继续关注低内存机型和长期存活量。
- JVM 415/415，Release 真机 11/11（FastPinCopyDeviceTest、PinLinkGestureDeviceTest、NodeFilterPinDeviceTest），Debug 安装、启动及 12 项真机回归通过。原有存档格式与编辑界面未修改。
