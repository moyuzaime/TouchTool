# 卡片渲染图

这些 PNG 是各动作卡片在真机上的实际渲染结果，供 [卡片使用说明](../卡片使用说明.md) 与文档站 [卡片说明](../docs/cards/index.html) 引用。文件名 = `ActionType` 名（如 `MANUAL_START.png`），一张卡片一张图；统一缩放到 **480 px 宽**（文档里按原尺寸显示，不会再占满整页）。

## 重新生成

渲染器是 **debug 专用**（`app/src/debug`，不进 release 包）：它把 `ActionMap` 里的全部动作卡片离屏渲染成 PNG，存到应用外部目录 `cards/`。

1. 连接真机并安装 debug 包：

   ```
   gradlew.bat :app:assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

2. 打开渲染页（渲染完会写出 `_DONE.txt`，显示成功/失败数量）：

   ```
   adb shell am start -n top.bogey.touch_tool.debug/top.bogey.touch_tool.debug.CardGalleryActivity
   ```

3. 等 `_DONE.txt` 出现后拉回图片：

   ```
   adb shell cat /sdcard/Android/data/top.bogey.touch_tool.debug/files/cards/_DONE.txt
   adb pull /sdcard/Android/data/top.bogey.touch_tool.debug/files/cards/ docs/cards/
   ```

   已有同名图会跳过，失败项会写进 `_DONE.txt`，可单独重跑补齐。渲染器会先拉起 `MainActivity`——针脚槽颜色由 `PinInfo.getColor()` 从该活动主题解析，没有它时全部针脚无色。

4. 同时会导出 `_pins.csv`（每张卡实际显示的针脚 → 类型 → 颜色），据此生成 [卡片针脚颜色对照.md](../卡片针脚颜色对照.md)：

   ```
   python check_pin_colors.py     # 校验图中针脚颜色是否与 _pins.csv 一致（需 Pillow/numpy）
   ```

## 已知边界

- 卡片按「未连线、默认值、按全局卡片展开状态」渲染，图中不体现用户自己填的针脚值。
- 动态针脚卡片（四个方位的 RecyclerView）在小屏上可能只显示部分针脚。
- 渲染器使用离屏测量，个别卡片（依赖窗口布局的）与画布上的观感可能有细微差别。
- 下拉选项类针脚（`NotLinkAblePin`）槽位在实机就是灰色空心圆，图中同样如此。
