# P0 识图真机基准 · 2026-12-16

[开发计划](../../../识图引擎开发计划.md) · [区域性能](bench-summary.json) · [全屏性能](full-summary.json) · [实图](corpus-summary.json) · [合成](generated-summary.json) · [主屏](main-summary.json) · [虚拟屏](virtual-summary.json)

## 验收范围

P0 只验收测量能否复现、参考与卡片标准入口是否一致、差例能否定位。结果达标。既有算法仍有下述漏检，不能把本阶段通过解释成算法零误差。基线为仓库 5b4395d7 的识图实现加 Debug 探针，设备 Redmi K70（23113RKC6C），Android 17 / API 37，arm64-v8a，OpenCV 4.11。工作区同时有未提交的其他模块改动，未纳入识图提交。设备构建版本、时间戳、环境采样和原始记录 SHA-256 见各组 JSON。

原图 reference 由 DisplayUtil 的单目标和多目标 JNI 入口调用，固定原尺寸、无边缘、无降采样、无金字塔。standard 走卡片 ImageMatcher。两者共享 P0 底层评分实现，另存输入及结果摘要防止后续两条路径一起漂移。真实位置由图像标注或生成位置决定。每个结果按分数顺序与剩余真值一对一匹配，IoU ≥ 0.5 才算 TP，exact 另计四边完全相同。different 计入分数与比例的变化，equalBoxes 只看有序框。全透明输入没有期望命中。多点找色用固定三个点、容差 10，排除掩码和多目标，不能代替模板匹配。

## 准确率

共 1010 组实图用例，来自 53 张应用界面、248 张真机卡片渲染图、8 张游戏截图和 1 段动画。含界面标注 127、卡片标题及左上区域各 248、游戏按钮 100、道具 80、状态图标 5、动画帧 60、负例 142。帧与同源裁剪相关，不能视为 1010 个独立场景。正例是同图裁剪定位，动画组是变化画面旁的固定按钮，未衡量跨版本、跨帧形变的泛化能力。两个原始标注左上角只有留白或横线，改用框内居中区域。dialog-profile 第 3 框仍出现横向同分，最高分的 x 比指定位置小 28，保留为差例。

| 方式 | TP | FP | FN | 坐标完全相同 | 与参考有序框相同的用例 |
|---|---:|---:|---:|---:|---:|
| 原图及卡片标准 | 868 | 0 | 0 | 867 | 1010 |
| 智能均衡 | 868 | 0 | 0 | 867 | 1010 |
| 智能速度优先 | 274 | 0 | 594 | 182 | 325 |
| 快速 2 倍 | 796 | 0 | 72 | 794 | 937 |
| 快速 4 倍 | 814 | 1 | 54 | 812 | 955 |
| 金字塔 | 865 | 0 | 3 | 864 | 1007 |
| 边缘 | 754 | 0 | 114 | 753 | 895 |

实图阈值 90。速度优先在细文字、非采样格点目标上损失大，不建议作为精确模式的硬筛选。均衡有 338 例分数或比例与原图不同。其他模式和逐分类分母见 JSON。

合成集固定种子 20261216，10 类各 1000 组，含 1000 组双目标，共 9000 个期望框。原图与标准入口的有序框、分数、比例在实图及合成集全部一致。合成 TP 8982、FP 0、FN 18，18 例均为阈值 100 的原样粘贴，最高分仅 0.999999225～0.999999762，详见 rejectedAt100。后续应在临界处分辨像素完全一致与近似，不能统一放宽阈值。

## 耗时

每轮预热 20 次，正式 100 次，三轮交错，112×88 小图为每轮 1000 次。单位 ms，以下给出 P50 / P95，计时不含文件写入。固定合成图只统计匹配，单次识别率不能视为真实帧率。

| 场景 | 原图 | 智能均衡 | 速度优先 |
|---|---:|---:|---:|
| 1080×2400，96×96 命中 | 169.46 / 257.07 | 53.35 / 98.21 | 26.96 / 31.08 |
| 同尺寸未命中 | 165.90 / 256.89 | 228.17 / 328.98 | 26.84 / 34.26 |
| 320×224，48×48 命中 | 6.28 / 7.35 | 1.20 / 1.44 | 0.99 / 1.15 |
| 320×224，144×144 命中 | 4.32 / 6.44 | 5.76 / 7.90 | 5.77 / 8.11 |

全屏原图命中时 Native 搜索中位 168.07 ms，源图读取 1.08 ms。均衡未命中会增加原图回退。分段 template/source 只计初次解码和颜色转换，后续缩放、金字塔、排序等归入 search，review 单计 verifyHits。各段中位数不能直接相加。env 各项依次为标签、毫秒时间戳、型号、API、电池温度（0.1℃）、热状态、进程累计 CPU 毫秒、PSS KiB 采样、Native 堆字节、版本及种子。PSS 为采样值，不代表瞬时峰值。

主屏无障碍 1440×3200 取帧中位 343.28 ms，中心 24×24 验证 2.13 ms。测试页纯红，Display P3 原始字节为 (234,51,35)，与 sRGB 纯红的原始分数 0.8521。阈值 98 时原路径 0/300，同帧按 sRGB 绘制后 300/300。虚拟屏 720×1600 静态蓝色页取帧 1.43 ms，中心验证 0.16 ms，两路径都为 300/300。虚拟屏可返回已确认的静态帧副本，不能由此推断实时采集帧率。两通道的分辨率和画面不同。色域修正仅在测试对照中执行。

## 复现

从项目根目录运行，使用 Python 3 和 Pillow。先安装 Debug 和 androidTest 两个 APK，保证设备已解锁，主屏组需要既有无障碍服务连接，虚拟屏组需要已经授权且正在运行的 Shizuku。安装及启动 instrumentation 可能使系统断开应用服务，未连接时该组失败，不能拿旧报告验收。测试页仅显示测试图案，不导出设备截图。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest
python -B tools/bench/vision.py -s <serial> generated corpus bench full virtual main
python -B tools/bench/vision.py --report --compare docs/reports/vision/P0 generated corpus bench full virtual main
```

脚本在 build/vision 下输出 JSONL 原始记录、清单、CSV、差例与汇总。smoke 仅验证连通性。正式复测核对输入和结果摘要、分组数量与分位数。更换截图或 Pillow 导致清单摘要变化时，先固定原数据再比。

## 外部测试输入

原文件只下载到本机缓存，按 [文件名与 SHA-256](../../../../tools/bench/vision_sources.json) 核对。下列链接提供原始作者和许可说明。仅在测试内存或本地输入包中解码、截取窗口和模板，不分发图像。

- [Minetest 背包小图](https://commons.wikimedia.org/wiki/File:Minetest_creative_mode_.png)和[大图](https://commons.wikimedia.org/wiki/File:Minetest_creative_mode.png)，Vanessa Ezekowitz、Perttu Ahola 等，[CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/)。
- [Minetest 创造模式库存](https://commons.wikimedia.org/wiki/File:Minetest_creative_inventory.png)，SmallJoker，以及[动态游戏界面](https://commons.wikimedia.org/wiki/File:Tetris_basic_game.gif)，Cezary Tomczak、Maxime Lorant，[CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)。
- OpenTTD 项目贡献者的[工具栏](https://commons.wikimedia.org/wiki/File:Openttd_interface.png)、[旧菜单](https://commons.wikimedia.org/wiki/File:OpenTTD-1.0.1-en.png)和 theki 的[新菜单](https://commons.wikimedia.org/wiki/File:OpenTTD-15.3-en.png)，各文件页注明 GPL 版本。
- Watabou 的 [Pixel Dungeon 主菜单](https://commons.wikimedia.org/wiki/File:Pixel_Dungeon_Main.png)和[游戏界面](https://commons.wikimedia.org/wiki/File:Screenshot_of_Pixel_Dungeon.png)，许可见对应 GPL 文件页。

保留 theme、smart-takeover、takeover-badge 来源及外部清单索引 8、10，不加入本轮调参。P13 仍需按计划补足分层配额及独立保留样本，特别是跨帧、缩放和亮度变化场景。
