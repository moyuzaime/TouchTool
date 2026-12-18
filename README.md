# <img src="docs/icon.svg" width="48" alt=""> TouchTool 点击助手

TouchTool 是一款 Android 自动化工具。在蓝图里把卡片连起来，就能让手机在指定时间、收到通知或打开应用时，自动查找控件、识别屏幕内容、点击或滑动。

[快速上手](#快速上手) · [示例任务](docs/examples/README.md) · [卡片手册](docs/卡片使用说明.md) · [本地构建](#本地构建) · [更新日志](更新日志.md)

本页对应 [moyuzaime/TouchTool 的 `test` 分支](https://github.com/moyuzaime/TouchTool/tree/test)，基于 [mr-bogey/TouchTool](https://github.com/mr-bogey/TouchTool) 开发。

## 快速上手

- **安装**　当前 APK 适用于 Android 7.0（API 24）及以上的 `arm64-v8a` 设备。可按[本地构建](#本地构建)生成并安装「点击助手Debug」。
- **启用**　在「设置」打开「功能启用」，按提示进入系统无障碍设置，开启对应版本的点击助手服务。其他权限可按任务需要在[权限自检](docs/UI组件说明.md#permissions)中查看和授予。

### 用两张卡弹出第一条提示

1. 在[任务页](docs/UI组件说明.md#tasks)点右下角 **＋**，输入任务名并保存。点刚创建的任务进入蓝图。
2. 点底栏 **＋**，分别添加「手动执行」和「弹出提示」。
3. 从「手动执行」底部的 **执行** 针脚拖到「弹出提示」顶部的 **执行** 针脚。连线决定了两张卡的执行顺序。
4. 在「弹出提示」的 **内容** 里填入 `运行成功`。保存后点顶栏 **▶**，屏幕上就会短暂显示「运行成功」。

| [手动执行](docs/卡片使用说明.md#card-MANUAL_START) | [弹出提示](docs/卡片使用说明.md#card-SEND_TOAST) |
| :---: | :---: |
| <img src="docs/cards/MANUAL_START.png" alt="手动执行卡片，执行输出位于左下角" width="252"> | <img src="docs/cards/SEND_TOAST.png" alt="弹出提示卡片，执行输入位于左上角，内容栏用于填写提示文字" width="144"> |

没有看到提示时，先检查两端的「执行」是否连通。也可以在「设置 → 任务设置 → 任务日志」开启「任务详细日志」，再到蓝图的「更多」菜单开启「记录日志细节」。重新运行后，打开[任务日志](docs/UI组件说明.md#live-log)查看执行到了哪张卡。

### 导入现成任务

从[示例任务包](docs/examples/README.md)选择一个练习，下载 `.tt` 文件，在「任务 → 右上角 ⋮ → 导入任务」中选择文件。导入加密任务包 `.ttp` 时还需输入口令。

> **保留本地修改**　再次导入同一任务时，打开「导入副本」可以保留原任务。默认关闭时，导入会覆盖本地相同 ID 的任务。运行外部任务前，请先检查触发条件、操作对象和所需权限。

## 按场景查文档

| 想做什么 | 从这里开始 |
| --- | --- |
| 定时运行，或响应通知、按键和应用切换 | 选择[开始卡片](docs/卡片使用说明.md#group-1)，设置触发条件，再连接要执行的动作。 |
| 找到并点击按钮 | 将[查找控件](docs/卡片使用说明.md#card-FIND_NODE)的结果传给[点击控件](docs/卡片使用说明.md#card-NODE_TOUCH)。如果目标没有对应控件，可以试试 [OCR 查找文本](docs/卡片使用说明.md#card-FIND_OCR_TEXT)或[点击图片](docs/卡片使用说明.md#card-TOUCH_IMAGE)。 |
| 重复滑动、缩放或旋转 | 用[手势滑动](docs/卡片使用说明.md#card-GESTURE)回放录制的路径，或用[双指手势](docs/卡片使用说明.md#card-MULTI_TOUCH_GESTURE)设置捏合和旋转。 |
| 把识别结果传给下一张卡 | 用数据线连接输出和输入，按[针脚类型说明](docs/针脚类型说明.md)核对类型。可用变量保存结果，供子任务复用。 |
| 整理和调试大型蓝图 | 用[蓝图工具栏](docs/UI组件说明.md#toolbar)搜索、撤销或重做，用[整图总览](docs/UI组件说明.md#overview)定位卡片。也可通过[任务代码和卡片代码](卡片代码.md)编辑 JSON。 |
| 在使用主屏时让任务操作另一个屏幕 | [虚拟屏](docs/虚拟屏使用说明.md)需要 Android 11 及以上，并通过 Root 或 Shizuku 授权。可以先用[计算器练习](docs/examples/virtual-screen-examples.md)试一下点击、滑动和截图。 |
| 编写脚本或对接其他服务 | 用[脚本卡](docs/卡片使用说明.md#card-SCRIPT)运行 JavaScript，或通过 HTTP、WebSocket 和[云端 LLM](docs/卡片使用说明.md#card-LLM_QUERY)处理数据。运行[本地 HTTP 服务器](docs/卡片使用说明.md#card-HTTP_SERVER_START)时，可通过同端口的 `/mcp` 调用手动任务。 |

## 本地构建

准备 Git、JDK 21 和 Android SDK。通过 SDK Manager 安装 Platform-Tools、Android SDK Platform 37、Build-Tools 37.0.0、NDK 30.0.15729638 和 CMake 4.1.2。以下命令在 Windows PowerShell 中运行，请按本机安装位置调整路径。

```powershell
git clone --branch test --recurse-submodules https://github.com/moyuzaime/TouchTool.git
Set-Location TouchTool

$env:JAVA_HOME = "C:\path\to\jdk-21"
$env:ANDROID_HOME = "C:\path\to\android-sdk"
.\gradlew.bat :app:assembleDebug
```

构建产物位于 `app/build/outputs/apk/debug/app-debug.apk`。连接一台已开启 USB 调试并授权的设备后，可运行以下命令安装。

```powershell
& "$env:ANDROID_HOME\platform-tools\adb.exe" install -r .\app\build\outputs\apk\debug\app-debug.apk
```

- 已克隆仓库但缺少 `AndroidBuildConfig/common.versions.toml` 时，在仓库根目录执行 `git submodule update --init --recursive`。
- 已安装 Cargo 时，Gradle 默认编译 Rust 模块。可加 `-PrustCore=false` 跳过。工具链配置和常见问题见[构建环境](构建环境.md)。
- 运行单元测试用 `.\gradlew.bat :app:testDebugUnitTest`。安装 Python 3 后，可用 `.\gradlew.bat checkDocs` 校验文档。

## 反馈与贡献

使用问题可在 QQ 群 **529463048** 反馈，请附设备型号、Android 版本、应用版本和复现步骤。提交 Pull Request 前请阅读[开发约定](AGENTS.md)，界面改动可参考[界面与交互图解](docs/UI组件说明.md)，性能数据见[项目报告](docs/reports/)。

感谢上游作者和所有贡献者。项目采用 [GNU GPL v3.0](LICENSE) 许可证。
