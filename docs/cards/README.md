# 卡片渲染图

[卡片使用说明](../卡片使用说明.md) 和[文档站](../docs/cards/index.html) 共用此目录的 PNG。新增卡片时，在手册的用途下方按同样格式引用 `ActionType` 同名图片，保留点击查看原图的链接。

```md
- **渲染图**　[<img src="cards/MANUAL_START.png" alt="手动执行卡片" width="320">](cards/MANUAL_START.png)
```

## 统一规格

- 使用中文模拟器和 debug 包的 `CardRenderService`。离屏上下文固定项目默认浅色主题、标准字号和 320 dpi，不套用动态配色。
- 卡片全展开、未连线，按内容直接绘制，四周各留 24 px。生成脚本把预览宽度设为原宽的 40%（四舍五入，上限 320 px），高度按比例变化。
- 任务和变量选择入口的卡片单独加入渲染队列。执行任务卡使用临时子任务「登录流程」，三张变量卡使用临时局部文本变量「示例文本」。
- 查找控件和控件是否存在的默认图展示「身份」，文件名后缀 `_1` 至 `_5` 依次代表文本、ID、正则路径、类名、描述。

## 在 PowerShell 中重新生成

先用 `adb devices` 核对模拟器序列号。服务每次覆盖同名图片。启动后等本轮 `_DONE.txt` 写出，确认失败数为零再复制，避免混入旧图或辅助文件。

```powershell
$serial = 'emulator-5554'
$dir = '/sdcard/Android/data/top.bogey.touch_tool.debug/files/cards'
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
adb -s $serial install -r app/build/outputs/apk/debug/app-debug.apk
adb -s $serial shell am start-foreground-service -n top.bogey.touch_tool.debug/top.bogey.touch_tool.debug.CardRenderService
adb -s $serial shell cat "$dir/_DONE.txt"
```

```powershell
$dest = New-Item -ItemType Directory -Path "$env:TEMP/card-render-$([guid]::NewGuid())"
adb -s $serial pull "$dir/." $dest.FullName
# 只复制手册引用的文件，跳过设备中遗留的旧卡。
$manual = Get-Content docs/卡片使用说明.md -Encoding utf8 -Raw
foreach ($match in [regex]::Matches($manual, 'src="cards/([A-Z0-9_]+[.]png)"')) {
    Copy-Item -LiteralPath (Join-Path $dest.FullName $match.Groups[1].Value) -Destination docs/cards/ -ErrorAction Stop
}
python tools/docs/gen_cards_html.py
python tools/docs/gen_cards_html.py --check
```

生成后检查卡名、针脚和默认值是否完整，确认新增图片在 Markdown 和站点中都能打开。

## 已知边界

- 动态针脚卡片（四个方位的 RecyclerView）在小屏上可能只显示部分针脚。
- 渲染器使用离屏测量，个别卡片（依赖窗口布局的）与画布上的观感可能有细微差别。
- 下拉选项类针脚（`NotLinkAblePin`）槽位在实机就是灰色空心圆，图中同样如此。
