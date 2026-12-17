# R5 普通卡片绘制对照

测试使用 r7g 隔离版，真机 23113RKC6C，Android API 37。运行进程 5211。

## 方法

由 `CanvasDeviceTest.compareRenderedCards` 为每组输入分别创建自绘层和原生普通卡片。原生参照在真实窗口的覆盖层完成预绘制。两条路径都在 Android 画布上按目标倍率独立栅格化，不对截图做二次缩放。截图不含窗口合成的投影、输入焦点或按压动画。原生端点直接按已布局的实际控件定位。

每个像素取红绿蓝及透明度四个通道中差异最大的绝对值。全图均值须 ≤ 4，并且该差值大于 32 的像素占比须 ≤ 2%。外框宽高相等，各针脚端点每轴误差 ≤ 0.5 px。延时固定填入 500 ms，另以 888 ms 做等宽数值差异检查。备注有两行，两边均校验完整文本所需高度。每张自绘卡的 View 数须低于或等于原生卡的 20%。

测试还在同一个千卡窗口按原层级替换编辑器，跨越 20% 总览边界并平移离屏、返回和搜索定位。每次返回检查可见节点与重复挂载。

## 结果

14 种动作、两种主题、三种展开状态、四种画布倍率共 336 组通过。混合层级与总览、真实窗口浅色竖屏和深色横屏的独立用例均通过。[逐组记录](pixels.csv) 和 [真机日志](canvas.log) 保留各项实测结果。

| 倍率 | 样本数 | 最大均值 | 最大超差像素占比 |
|---|---:|---:|---:|
| 20% | 84 | 0.5488 | 0.6182% |
| 40% | 84 | 0.1939 | 0.2186% |
| 75% | 84 | 0.0994 | 0.0879% |
| 100% | 84 | 0.1810 | 0.1897% |

两侧均依次绘制 20%、40%、75% 和 100%，随后再绘制 20%。另外 84 次回缩最大均值为 0.2903，超差占比最高为 0.3289%。两侧采用相同顺序，避免图标栅格缓存经历不同的缩放过程。

## 适配矩阵

下表各单元格包含两种主题及三种展开状态。

| 动作 | 20% | 40% | 75% | 100% |
|---|---:|---:|---:|---:|
| BATTERY_START | 6/6 | 6/6 | 6/6 | 6/6 |
| BOOLEAN_NOT | 6/6 | 6/6 | 6/6 | 6/6 |
| DELAY | 6/6 | 6/6 | 6/6 | 6/6 |
| GET_CURRENT_TIME | 6/6 | 6/6 | 6/6 | 6/6 |
| NUMBER_ABS | 6/6 | 6/6 | 6/6 | 6/6 |
| NUMBER_DIV | 6/6 | 6/6 | 6/6 | 6/6 |
| NUMBER_GREATER | 6/6 | 6/6 | 6/6 | 6/6 |
| NUMBER_MOD | 6/6 | 6/6 | 6/6 | 6/6 |
| NUMBER_SUB | 6/6 | 6/6 | 6/6 | 6/6 |
| NUMBER_TO_INT | 6/6 | 6/6 | 6/6 | 6/6 |
| SCREEN_START | 6/6 | 6/6 | 6/6 | 6/6 |
| STRING_EQUAL | 6/6 | 6/6 | 6/6 | 6/6 |
| STRING_REPLACE | 6/6 | 6/6 | 6/6 | 6/6 |
| STRING_SUBSTRING | 6/6 | 6/6 | 6/6 | 6/6 |

## 原图抽查

保留浅色延迟和深色文本比较 24 对 PNG。每对用 PNG 原始 RGBA 数据交叉复算，结果与测试进程输出一致。此处点击图片可看原图。

| 主题与卡片 | 展开 | 倍率 | 原生 | 自绘 |
|---|---|---|---|---|
| 浅色延迟 | NONE | 20% | [<img src="captures/delay-none-20-native.png" width="101" alt="浅色延迟 native">](captures/delay-none-20-native.png) | [<img src="captures/delay-none-20-canvas.png" width="101" alt="浅色延迟 canvas">](captures/delay-none-20-canvas.png) |
| 浅色延迟 | NONE | 40% | [<img src="captures/delay-none-40-native.png" width="155" alt="浅色延迟 native">](captures/delay-none-40-native.png) | [<img src="captures/delay-none-40-canvas.png" width="155" alt="浅色延迟 canvas">](captures/delay-none-40-canvas.png) |
| 浅色延迟 | NONE | 75% | [<img src="captures/delay-none-75-native.png" width="155" alt="浅色延迟 native">](captures/delay-none-75-native.png) | [<img src="captures/delay-none-75-canvas.png" width="155" alt="浅色延迟 canvas">](captures/delay-none-75-canvas.png) |
| 浅色延迟 | NONE | 100% | [<img src="captures/delay-none-100-native.png" width="155" alt="浅色延迟 native">](captures/delay-none-100-native.png) | [<img src="captures/delay-none-100-canvas.png" width="155" alt="浅色延迟 canvas">](captures/delay-none-100-canvas.png) |
| 浅色延迟 | HALF | 20% | [<img src="captures/delay-half-20-native.png" width="155" alt="浅色延迟 native">](captures/delay-half-20-native.png) | [<img src="captures/delay-half-20-canvas.png" width="155" alt="浅色延迟 canvas">](captures/delay-half-20-canvas.png) |
| 浅色延迟 | HALF | 40% | [<img src="captures/delay-half-40-native.png" width="155" alt="浅色延迟 native">](captures/delay-half-40-native.png) | [<img src="captures/delay-half-40-canvas.png" width="155" alt="浅色延迟 canvas">](captures/delay-half-40-canvas.png) |
| 浅色延迟 | HALF | 75% | [<img src="captures/delay-half-75-native.png" width="155" alt="浅色延迟 native">](captures/delay-half-75-native.png) | [<img src="captures/delay-half-75-canvas.png" width="155" alt="浅色延迟 canvas">](captures/delay-half-75-canvas.png) |
| 浅色延迟 | HALF | 100% | [<img src="captures/delay-half-100-native.png" width="155" alt="浅色延迟 native">](captures/delay-half-100-native.png) | [<img src="captures/delay-half-100-canvas.png" width="155" alt="浅色延迟 canvas">](captures/delay-half-100-canvas.png) |
| 浅色延迟 | FULL | 20% | [<img src="captures/delay-full-20-native.png" width="155" alt="浅色延迟 native">](captures/delay-full-20-native.png) | [<img src="captures/delay-full-20-canvas.png" width="155" alt="浅色延迟 canvas">](captures/delay-full-20-canvas.png) |
| 浅色延迟 | FULL | 40% | [<img src="captures/delay-full-40-native.png" width="155" alt="浅色延迟 native">](captures/delay-full-40-native.png) | [<img src="captures/delay-full-40-canvas.png" width="155" alt="浅色延迟 canvas">](captures/delay-full-40-canvas.png) |
| 浅色延迟 | FULL | 75% | [<img src="captures/delay-full-75-native.png" width="155" alt="浅色延迟 native">](captures/delay-full-75-native.png) | [<img src="captures/delay-full-75-canvas.png" width="155" alt="浅色延迟 canvas">](captures/delay-full-75-canvas.png) |
| 浅色延迟 | FULL | 100% | [<img src="captures/delay-full-100-native.png" width="155" alt="浅色延迟 native">](captures/delay-full-100-native.png) | [<img src="captures/delay-full-100-canvas.png" width="155" alt="浅色延迟 canvas">](captures/delay-full-100-canvas.png) |
| 深色文本比较 | NONE | 20% | [<img src="captures/string_equal-none-20-native.png" width="101" alt="深色文本比较 native">](captures/string_equal-none-20-native.png) | [<img src="captures/string_equal-none-20-canvas.png" width="101" alt="深色文本比较 canvas">](captures/string_equal-none-20-canvas.png) |
| 深色文本比较 | NONE | 40% | [<img src="captures/string_equal-none-40-native.png" width="155" alt="深色文本比较 native">](captures/string_equal-none-40-native.png) | [<img src="captures/string_equal-none-40-canvas.png" width="155" alt="深色文本比较 canvas">](captures/string_equal-none-40-canvas.png) |
| 深色文本比较 | NONE | 75% | [<img src="captures/string_equal-none-75-native.png" width="155" alt="深色文本比较 native">](captures/string_equal-none-75-native.png) | [<img src="captures/string_equal-none-75-canvas.png" width="155" alt="深色文本比较 canvas">](captures/string_equal-none-75-canvas.png) |
| 深色文本比较 | NONE | 100% | [<img src="captures/string_equal-none-100-native.png" width="155" alt="深色文本比较 native">](captures/string_equal-none-100-native.png) | [<img src="captures/string_equal-none-100-canvas.png" width="155" alt="深色文本比较 canvas">](captures/string_equal-none-100-canvas.png) |
| 深色文本比较 | HALF | 20% | [<img src="captures/string_equal-half-20-native.png" width="155" alt="深色文本比较 native">](captures/string_equal-half-20-native.png) | [<img src="captures/string_equal-half-20-canvas.png" width="155" alt="深色文本比较 canvas">](captures/string_equal-half-20-canvas.png) |
| 深色文本比较 | HALF | 40% | [<img src="captures/string_equal-half-40-native.png" width="155" alt="深色文本比较 native">](captures/string_equal-half-40-native.png) | [<img src="captures/string_equal-half-40-canvas.png" width="155" alt="深色文本比较 canvas">](captures/string_equal-half-40-canvas.png) |
| 深色文本比较 | HALF | 75% | [<img src="captures/string_equal-half-75-native.png" width="155" alt="深色文本比较 native">](captures/string_equal-half-75-native.png) | [<img src="captures/string_equal-half-75-canvas.png" width="155" alt="深色文本比较 canvas">](captures/string_equal-half-75-canvas.png) |
| 深色文本比较 | HALF | 100% | [<img src="captures/string_equal-half-100-native.png" width="155" alt="深色文本比较 native">](captures/string_equal-half-100-native.png) | [<img src="captures/string_equal-half-100-canvas.png" width="155" alt="深色文本比较 canvas">](captures/string_equal-half-100-canvas.png) |
| 深色文本比较 | FULL | 20% | [<img src="captures/string_equal-full-20-native.png" width="155" alt="深色文本比较 native">](captures/string_equal-full-20-native.png) | [<img src="captures/string_equal-full-20-canvas.png" width="155" alt="深色文本比较 canvas">](captures/string_equal-full-20-canvas.png) |
| 深色文本比较 | FULL | 40% | [<img src="captures/string_equal-full-40-native.png" width="155" alt="深色文本比较 native">](captures/string_equal-full-40-native.png) | [<img src="captures/string_equal-full-40-canvas.png" width="155" alt="深色文本比较 canvas">](captures/string_equal-full-40-canvas.png) |
| 深色文本比较 | FULL | 75% | [<img src="captures/string_equal-full-75-native.png" width="155" alt="深色文本比较 native">](captures/string_equal-full-75-native.png) | [<img src="captures/string_equal-full-75-canvas.png" width="155" alt="深色文本比较 canvas">](captures/string_equal-full-75-canvas.png) |
| 深色文本比较 | FULL | 100% | [<img src="captures/string_equal-full-100-native.png" width="155" alt="深色文本比较 native">](captures/string_equal-full-100-native.png) | [<img src="captures/string_equal-full-100-canvas.png" width="155" alt="深色文本比较 canvas">](captures/string_equal-full-100-canvas.png) |
