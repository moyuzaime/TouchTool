# 点击助手Debug 蓝图加载/执行压测 + OOM/栈溢出修复报告

- 设备：Redmi K70（`23113RKC6C`），arm64-v8a，MIUI/HyperOS，debug 构建
- 包名：`top.bogey.touch_tool.debug`，`largeHeap=true`（Java 堆上限 512MB）
- 压测任务：`ManualStartAction → N×DelayAction(delay=0ms)` 串行链

## 一、修复前的压测结果（全量物化）

| 卡片数 N | 加载耗时 (ms) | 执行耗时 (ms) | 物化卡片 | 执行动作 | 单卡加载 (ms/卡) | 状态 |
|---:|---:|---:|---:|---:|---:|---|
| 100 | 6453 | 60 | 101 | 100 | 63.9 | 正常 |
| 200 | 14238 | 114 | 201 | 200 | 70.8 | 正常 |
| 300 | 24157 | 164 | 301 | 300 | 80.3 | 正常 |
| 400 | 38461 | 246 | 401 | 400 | 95.9 | 正常 |
| 500 | 51534 | 297 | 501 | 500 | 102.9 | 正常 |
| 600 | 68671 | 367 | 601 | 600 | 114.3 | 正常 |
| 700 | 89045 | 722 | 701 | 700 | 127.0 | 正常 |
| 800 | 112285 | 2642 | 801 | 800 | 140.2 | 正常 |
| 900 | 148725 | — | 901 | — | 165.1 | 加载后 ANR |
| 1000 | — | — | — | — | — | **OutOfMemoryError** |

> 900 档在部分测量优化落地后重测过一次：151620ms 可加载完成、Java 堆 ~519MB 逼近 512MB 上限（即 `stress_bench_result.json` 里的 `ok-after-fix` 记录；CSV 保留首测的 148725/ANR），随后 1000 档仍 OOM，两个根因见下节。

## 二、两个根因

### 1) 1000 张 OOM（你贴的崩溃栈）
```
ViewRootImpl.performMeasure（每次 addView 触发的整窗测量）
  → CardLayoutView(FrameLayout).onMeasure（测量全部 N 张卡）
    → ActionCard.onMeasure（double measure）
      → TextView.registerForPreDraw → ViewTreeObserver.addOnPreDrawListener
        → CopyOnWriteArray.add → Arrays.copyOf → OOM
```
- 每次 `addView` 触发整窗测量、且测量全部 N 张卡 → **O(N²) 全量测量**；
- 视口外 TextView 永远拿不到 layout，每次测量都重新注册预绘制监听 → O(N²) 注册/数组拷贝；
- 900 张时 Java 堆 518MB 主要是 **77,218 个 View（约 86 个/卡）**，1000 张越过 512MB 上限。

### 2) 执行链只跑 ~528 个动作
```
E VMStack : java.lang.StackOverflowError: stack size 1037KB
```
- 执行链是递归（`executeNext → execute → executeNext`），任务线程默认 1MB 栈，约 528 级溢出；
- 溢出被 `catch (Exception)` 漏掉（Error 不是 Exception），又被线程池 Future 静默吞掉，表现为"链悄悄提前结束"。

## 三、已实施的修复

1. **视口虚拟化（Step 9 最小版）** —— `CardLayoutView`
   - 任务动作数 > 500 时启用：只物化「视口 + 1 屏边距」的卡片；
   - 平移/缩放结束按新视口回收离开的卡片（`removeView` 触发 detach，释放针脚/动作监听，GC 真正回收）、物化进入的卡片；
   - 物化走**按帧预算分批**（每次 post <8ms / <8 张），避免一次建太多卡阻塞主线程（ANR）；
   - 截图/导出（`prepareTaskCapture`）与 `focusCard` 会自动补物化需要的卡片；
   - 普通任务（≤500 张）仍全量物化，行为与旧版一致。
   - `CardLoader` 增加首批上限，只建初始窗口。
2. **视口外卡片测量短路** —— `ActionCard.onMeasure`：已测量过且 `!needDraw` 的卡片直接沿用上次尺寸，杜绝 O(N²) 重测量与预绘制监听堆积。
3. **任务线程加大栈** —— `TaskThreadPoolExecutor`：池线程栈 16MB（栈是保留虚拟内存、按需提交），容纳几千级执行链递归。
4. **异常捕获改 `Throwable`** —— `TaskRunnable`：`StackOverflowError` 不再被吞，会落日志。
5. **打开流程异步加载** —— `BlueprintView`：首任务改用 `TaskSaver.loadAsync`，冷启动/内存回收后反序列化几千张卡不阻塞主线程；加载回调里再 `pushStack`，并对延迟期间的 `taskStack.peek()` 全部换成空栈安全的 `curTask()`。
6. **任务列表异步加载** —— `TaskPageViewAdapter.ViewHolder.refresh` 与 `TaskView.resetTags` 把 `getTasks/searchTasks/getTaskTags`（都要反序列化全部任务）放后台线程，回主线程再刷；带「tag 未变 / 已进搜索」丢弃过期结果的保护。冷启动任务列表 3.1s 出现，主线程不再被解析阻塞。
7. **虚拟化窗口边距收小 + 去重** —— 视口外扩从 1 屏收到 0.2 屏，并对同一视口去重；避免一次把近千张卡判进窗口逐张物化（表现为长时间 80%+ CPU）。

## 四、修复后实测（虚拟化）

| 卡片数 N | 加载耗时 (ms) | 物化卡片 | 执行耗时 (ms) | 执行动作 | Java 堆 | 状态 |
|---:|---:|---:|---:|---:|---:|---|
| 1000 | 9557 | 120 | 903 | 1000 | ~150MB | 正常 |
| 3000 | 9314 | 120→262 | 1931 | 3000 | ~178MB | 正常 |
| 3000（平移后） | — | ~260 | — | — | ~178MB | 正常，空闲 CPU 归零 |

- **1000/3000 张不再 OOM**：加载只物化 120 张卡，Java 堆 145–150MB（旧版 900 已 518MB）；
- **平移不崩**：视口虚拟化 + 分批物化，View 数量稳定在 1–2 万，无 ANR；
- **执行链完整**：1000→1000 动作、3000→3000 动作全部跑完。
- 注：3000 档执行耗时随构建阶段在 **1.87–1.97s** 间波动（本表 1931ms 为虚拟化修复后首测；§六 1.87s、§八 1931ms、§九 1974/1881ms 分别为阴影修复、加固与切任务 OOM 修复后的复测值）。

## 五、说明与边界

- 虚拟化阈值 500：≤500 张保持全量物化（普通任务无感）；>500 张只物化窗口，故「加载耗时」指标变为「初始窗口物化耗时」。
- 剩余边界：视口虚拟化下，**远屏卡片之间的连线不绘制**（两端都物化才画），这是最小版的取舍；文档 Step 9 完整的「几何缓存 + 占位卡」可让远屏连线也画出来，但工作量更大。
- 900 张以上首次打开已改为异步加载（`BlueprintView`+`TaskSaver.loadAsync`），冷启动任务列表也走后台解析，验证无 ANR。
- 窗口容量受「视口密度」限制：压测任务卡片排得很密（6×4 格），视口内本身就约 250 张，所以 3000 张时窗口稳定在 ~260 张、Java 堆 ~178MB；真实任务更稀疏，窗口更小。
- debug 构建内存高于 release，最终指标建议 release 复核。

## 六、卡片阴影/离屏连线异常修复

### 成因（结合当前实现）
1. **elevation 阴影不受 `draw(Canvas)` 控制**：`ActionCard` 是 `MaterialCardView` + `setElevation(8)`，阴影由硬件 RenderNode 在父容器合成时绘制。原 `needDraw=false` 只跳过 `draw(Canvas)` 的内容，**阴影照画** → 视口外卡片只剩阴影，叠成「幽灵阴影」。
2. **离屏卡片之间的连线仍在绘制**：`CardLayoutView.dispatchDraw` 遍历 `cards` 无条件画所有连线，没有判断两端是否在视口内 → 几百张离屏卡的贝塞尔连线在屏幕外叠加成大片黑色网格（截图中那片「网格」）。
3. **根 `CoordinatorLayout` 的 `clipChildren=false`** 让阴影/连线能画到视图边界外，叠加更明显。
4. 离屏卡每帧仍参与 RenderThread 合成（阴影+连线+内容），卡片越多反而越卡；`setX/setY` 缩放时阴影还会重算。

### 修复（已落地）
1. 视口外卡片由 `ActionCard.setNeedDraw` 统一置 `alpha=0` + `elevation=0`（早期试过的 `setVisibility(INVISIBLE)` 方案已弃用）：内容与阴影一起不画，命中检测与连线坐标仍按几何算。
2. `CardLayoutView.dispatchDraw` 的连线绘制增加 `!card.isNeedDraw()` / `!actionCard.isNeedDraw()` 判断：**只画两端都在视口内的连线**。
3. 保留 `draw(Canvas)` 短路；截图/导出前 `setNeedDraw(true)` 会把所有卡恢复绘制，保证导出完整（这条路径同样走 `invalidate()` 重录，见下节「透明卡」）。

### 修复后实测
| 场景 | 加载后帧数（5s） | 空闲 CPU | 结果 |
|---|---|---|---|
| 压测-300（全量物化） | 695 → 695 | 0% | 幽灵阴影/连线网格消失 |
| 压测-3000（虚拟化窗口） | 1295 → 1295 | 0% | 执行 3000 动作 1.87s，Java 堆 187MB |

### RecyclerView（任务列表）场景的补充建议
- item 固定 elevation，避免滚动中反复改；
- `setHasFixedSize(true)`、按需 `setItemViewCacheSize`；
- **复用 ViewHolder 时重置 `elevation/translationX/Y/scaleX/Y/alpha`**，否则回收残留会造成阴影错位/拖影；
- 不要全局 `clipChildren=false`，只在需要阴影外溢的局部容器上开。

## 七、滑动卡顿治理

### 成因（按当前实现）
1. **平移粒度是「每个 MOVE 事件」**：`onTouchEvent` 的 `TOUCH_DRAG_BACKGROUND` 与 `sideMove` 每次 MOVE 都调 `updateCardsPos()`；高刷屏一次手势上百个事件，等于上百次全窗口卡片重排。
2. **每次重排都有每卡分配**：`getCardArea` 与 `windowSize` 各 `new RectF`，`ActionCard.updateCardPos` 里 `posView.setText(x+","+y)` 每卡分配一个字符串。
3. **每帧 `dispatchDraw` 全量重算连线**：每条连线两次 `getSlotPosInLayout`（`DisplayUtil.getLocationRelativeToView` 走父链 + `new PointF`）再算贝塞尔；栅格背景每帧 100+ 条 `drawLine`。
4. **每帧 `new CornerPathEffect`**：其实只随缩放变化。
5. **离屏卡片仍在参与**：连线此前不判断两端可见性（已修）；`ShowTextActionCard` 每次刷新都 `bringToFront()`（重排子 View）。
6. **根 `CoordinatorLayout` `clipChildren=false`**：整棵树不做边界裁剪，离屏内容仍可能被遍历/合成。
7. **`setElevation(8)`**：每张卡带硬件阴影，窗口内 250+ 张，平移时阴影随位置重算，是 RenderThread 固定开销。

### 已实施
- 平移/边缘滚动合并到下一帧一次（`schedulePanUpdate` + `postOnAnimation`）。
- 复用 `RectF`、缓存坐标文本，去掉每卡每次分配。
- `CornerPathEffect` 按 gridSize 缓存。
- 原本离屏且仍在离屏的卡直接跳过位置更新。
- `bringToFront()` 仅在未置顶时调用。
- 根 `clipChildren` 改回 `true`（需真机目视确认悬浮工具卡阴影无裁切）。
- 离屏卡 `alpha=0`：内容 `draw()` 短路、阴影随 RenderNode alpha 一起透明。

### 阶段二：画布平移 + 连线路径缓存（已落地）
- **背景拖拽**：`TOUCH_DRAG_BACKGROUND` 分支只累加 `offsetX/offsetY` 并 `invalidate()`，不再逐卡 `setX/setY`；`dispatchDraw` 里用 `canvas.translate(offsetX - panBaseOffsetX, ...)` 整体平移画布，抬手指时一次性 `updateCardsPos()` 落到卡片（视觉连续、不跳）。
- **方向轮/跳卡动画**：`animateOffsetTo` 同样只在动画帧里改偏移 + `invalidate()`，`onAnimationEnd` 再一次性归位；新增 `offsetAnimator` 取消上一个动画，避免连续点击方向轮时偏移打架、收尾重复执行。
- **连线 Path 缓存**：拖拽期间卡片位置不变，`cachedLinkPath()` 按 `起始pinId|目标pinId` 缓存 `Path`，拖拽开始/结束清空；非拖拽态仍实时计算，避免缓存失效漏刷。
- **兜底**：`ACTION_CANCEL` 也把画布平移量归零并落到卡片。
- 冒烟：压测-100 在空白处拖动平移后执行 `actions=100 / 61ms`，无崩溃。

### 待办/风险
- 平移收益需真机手指 + Perfetto 复核（`input swipe` 的 gfxinfo 不可信）。
- 密集布局（压测任务）没有空白区域，背景拖动会被识别成拖卡片/拖针脚；实际操作主要靠方向轮（已一并优化）。

### 阶段三：观感相关优化（已实施，待目视验收）
1. **平移期关阴影**：`ActionCard.setShadowEnabled()` 把 elevation 在 `8f ↔ 0f` 间切换；`CardLayoutView` 在背景拖拽开始、方向轮/跳卡动画开始时对**可见卡**关阴影，拖拽结束/动画结束/`ACTION_CANCEL` 恢复。实测日志：`shadow off cards=31` → `shadow on cards=31`。
2. **混合色针脚渐变缓存**：`cachedLinkShader()` 在拖拽期间按「两端 pinId + 两端颜色」复用 `LinearGradient`，与 `cachedLinkPath` 同时清空；非拖拽态仍实时新建，视觉不变。
3. **栅格背景**：读代码确认 `drawBackground` 只按 `canvas` 宽高画可见行列（约 123 条 `drawLine`），**本就无离屏内容可裁**。真正的可选优化是把 10×10 网格预渲染成 `BitmapShader` 贴图（123 次 drawLine → 1 次 drawRect），收益小、视觉要对齐粗细分档，暂不实施。

#### 待目视验收清单
- 空白处拖动 / 点方向轮：**拖动瞬间阴影消失，松手立即恢复**，无闪烁、无残留；
- 松手后**所有可见卡都有阴影**（若有卡片永久无阴影，说明恢复路径漏了）；
- 混合类针脚（不同颜色）连线渐变正常，平移时不闪；
- 背景网格随平移连续、无跳变；缩放后网格粗细分档仍正确。

### 透明卡（空心卡）修复（真机定位）
- **现象**：平移画布后，新进入视口的卡片只剩一圈轮廓阴影，底色/标题/针脚全都不画，看起来像张「透明卡」。
- **成因**：`ActionCard.draw()` 在 `needDraw=false` 时整段短路，RenderNode 因此录下一份**空显示列表**。卡片回到视口内只改 `setAlpha(1f)` / `setElevation(8f)`——这两者都是 RenderNode 属性，不会让内容重录；阴影是按 outline+elevation 独立合成的，所以照画，内容却永远为空。逐卡导出真机状态可证：这些卡 `alpha=1.0 e=8.0 draw=true`，状态完全正常，画面却只有阴影。
- **改动**：`ActionCard.setNeedDraw()` 在 `false → true` 时补一次 `invalidate()` 强制重录显示列表；视口外仍保持 `alpha=0 + elevation=0`（阴影不随 alpha 一起消失）。
- **验证**：任务「1」（14 卡）与压测-100（101 卡）用同一套平移操作，修复前稳定复现空心卡，修复后同一布局全部正常绘制。

## 八、压测任务执行数异常（已定性）
- 现象：`压测-3000` 曾出现 `actions=79531`（任务只有 3001 个动作），新生成任务也复现过一次；`压测-100` 一直正常。
- 结构检查（`setTask` 新增诊断）：`actions=3001 links=6000 backLinks=0`，即**执行 pin 不存在回指/自指**，链是线性干净的（`links=6000` 是 `mutualAddLink` 双向各一条的正常值）。
- 运行诊断（`TaskRunnable` 新增 `distinct/maxRepeat`）：两轮干净复测均为 `actions=3000 distinct=3000 maxRepeat=1`。
- 结论：**执行链与引擎没有缺陷**；79k 是测试期间“执行未结束就重复点运行 / 边平移边点运行”造成的观测异常（旧构建无 `distinct/maxRepeat`，无法区分是同一 runnable 还是多次运行叠加）。
- 保留的两条诊断日志：`task <标题> actions= links= backLinks= firstBack=`、`exec <运行号>: ms actions= distinct= maxRepeat= maxId=`。

### 已落的加固
1. **步数上限保护**：`TaskRunnable.MAX_STEPS=200000`，超过即 `stop()` 并打印重复最多的前 5 个动作，即使成环也不会把任务线程占死。
2. **运行编号**：`runId = 标题#序号`，日志可区分「同一次运行跑飞」与「多次运行叠加」。
3. **回指提示**：打开任务时检测执行 pin 回指（`backLinks>0`）会 Toast「检测到执行链回指，可能重复执行」，并记录首条回指的源/目标动作 id。
4. **`getLinkedPin` 确定性**：多条链接时按 `pinId` 取最小（HashMap 迭代顺序不稳定），执行 pin 多条链接会写一条告警。
5. **运行按钮 300ms 节流**：执行未结束时连点不再叠加运行。

### 加固后验收
| 用例 | 结果 |
|---|---|
| 压测-3000 打开 | `backLinks=0`，无回指提示 |
| 压测-3000 执行 | `exec 压测-3000#1: 1931ms actions=3000 distinct=3000 maxRepeat=1` |
| 快速双击运行 | 只产生一次运行（`#2`），`actions=3000` |
| 压测-100 回归 | `actions=100 distinct=100 maxRepeat=1` |

### 测量方法的坑
`adb shell input swipe` 驱动的 `dumpsys gfxinfo` 帧统计不可用：实测在「visibility 隐藏 / alpha 隐藏 / elevation=0 / 冻结卡片位置」四种实现下 50th 都稳定在 150ms（冻结位置时反而 200ms），说明采到的是注入节奏而非真实帧耗时。有效验证应使用真机手指滑动 + Perfetto 或应用内 `Choreographer` 帧间隔统计。

## 九、切任务 OOM（视图树未释放，已修复）
- **现象**：`java.lang.OutOfMemoryError` 崩在无障碍事件解析（一次 152 字节分配），说明堆已先被填满（崩溃进程 511MB/512MB）。
- **定位**：每次打开任务后堆 **+110MB 且不回收**。三连开实测：`压测-3000 → 压测-1000 → 压测-300`，堆 242MB → 361MB → 472MB，第 4 次必 OOM。会话缓存按任务数留 3 个只是次要因素（单独修它时堆仍阶梯上涨）。
- **根因**：`BlueprintView.onDestroyView()` **既没有释放卡片树、也没有把 `binding` 置空**。卡片是 `Action` 的监听器，一整窗卡片（虚拟化 260 张、约 100MB）跟着视图树一起被留住。
- **修复**：
  1. `CardLayoutView.releaseAllCards()`：取消 loader 与平移动画，`removeView` 全部卡片并清空 `cards / sceneCache / materializeQueue / linkPathCache / linkShaderCache / selectedCards`；
  2. `BlueprintView.onDestroyView()` 调用它，并把 `binding / steeringWheel / zoomBar` 置空；
  3. 会话缓存改为按「缓存卡片总数 200」封顶淘汰，且**虚拟化任务不再缓存**。
- **验收**：连续开关 `3000/1000/300/200/400` 五个大任务，堆稳定在 **54–59MB alloc**、进程存活（修复前第 4 次 OOM）；随后执行 `exec 压测-3000#1: 1974ms actions=3000 distinct=3000`。
- **加压复验**：8 次开关（3000/300/1000/200 各两轮），Java 堆 alloc 稳定在 **56–57MB**、Heap Size ~155MB，进程存活。
- **补充定位（加载中闪退）**：新物化的卡片是在**布局完成前**计算可见性的（宽高为 0 → 一律按可见），之后没有再重算，导致窗口里视口外的卡一直按可见渲染、`needDraw` 恒为 true，内存压力时也无法释放。已在 `updateCardPos` 里补 `card.post()`，布局完成后重算一次。
- **内存压力安全网**：
  1. `CardLayoutView.releaseOffscreenCards()` 释放视口外卡片并清会话/连线缓存；
  2. `MainApplication.onTrimMemory`（≥ RUNNING_LOW）调用 `CardLayoutView.trimAll()`；
  3. 执行前（`BlueprintView` 运行按钮）也会先 `releaseOffscreenCards()`，给 `Task.copy()` 腾堆。
- **实测**：加载 3000 后触发 trim，日志 `trim offscreen removed=117 left=145`，堆从 280MB/182MB(alloc) 降到 **228MB/129MB(alloc)**，随后 `exec 压测-3000#1: 1881ms actions=3000` 正常。
- **关于两个崩溃点**：一次崩在无障碍事件解析（`AccessibilityEvent.createFromParcel`）、一次崩在通知排名解析（`NotificationRankingUpdate` → `NotificationChannel` → `AudioAttributes`）。两者都只是「堆满后第一个失败的分配」，失败量分别只有 152 字节 / 16 字节，说明不是这两条链路本身泄漏；通知与无障碍回调都是系统入口，无法也不需要在应用侧规避。

## 产物

- [stress_bench_result.json](stress_bench_result.json)（900 档含修复后重测记录，见 §一 注）
- [stress_bench_result.csv](stress_bench_result.csv)
- 压测脚本 [stress_bench.py](stress_bench.py)；单档验证 [test_open.py](test_open.py)
- 其余辅助脚本（硬编码 K70 serial `dae279cb` 与屏幕坐标，换设备需改；用法见各脚本 docstring）：`gen_stress.py`（生成压测任务）、`test_n.py` / `test_1000.py`（单档验证）、`measure_1000.py` / `measure_tail.py` / `measure_tail2.py`（执行耗时测量）、`measure_stress.ps1`（PowerShell 辅助测量）
