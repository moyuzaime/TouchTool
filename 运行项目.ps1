# 运行 TouchTool 到真机
#
#   .\运行项目.ps1                    # 安装并启动
#   .\运行项目.ps1 -EnableAccessibility   # 同时自动开启无障碍服务
#
# 前提：手机用 USB 连接，已开启「开发者选项 → USB 调试」，并允许本机调试。

param(
    [string]$Apk = "",
    [string]$Sdk = "",
    [switch]$EnableAccessibility
)

$ErrorActionPreference = "Continue"

# 未显式传入时：APK 取脚本所在仓库的 debug 产物，SDK 取环境变量 ANDROID_HOME
if (-not $Apk) { $Apk = Join-Path $PSScriptRoot "app\build\outputs\apk\debug\app-debug.apk" }
if (-not $Sdk) { $Sdk = $env:ANDROID_HOME }

$adb = Join-Path $Sdk "platform-tools\adb.exe"
$pkg = "top.bogey.touch_tool.debug"
$activity = "$pkg/top.bogey.touch_tool.ui.MainActivity"
$a11yComponent = "$pkg/com.google.android.accessibility.selecttospeak.SelectToSpeakService"

function Fail($msg) { Write-Host "失败：$msg" -ForegroundColor Red; exit 1 }

if (-not (Test-Path $adb)) { Fail "找不到 adb：$adb" }
if (-not (Test-Path $Apk)) { Fail "找不到 APK：$Apk，请先执行构建" }

& $adb start-server 2>&1 | Out-Null
$online = @(& $adb devices | Where-Object { $_ -match "\sdevice$" })
if ($online.Count -eq 0) {
    Fail @"
未检测到已授权的设备。
  1. 用 USB 线连接手机（需支持 arm64，Android 7.0 以上）
  2. 打开「开发者选项 → USB 调试」
  3. 手机上弹出授权框时点「允许」
  然后重新运行本脚本。
"@
}

Write-Host "设备：$($online -join ', ')" -ForegroundColor Green

Write-Host "安装 APK ..."
& $adb install -r $Apk
if ($LASTEXITCODE -ne 0) { Fail "安装失败（若提示 ABI 不兼容，说明手机不是 arm64 架构）" }

# 授予后可用设置界面开关无障碍；POST_NOTIFICATIONS 是 Android 13+ 运行时权限
& $adb shell pm grant $pkg android.permission.WRITE_SECURE_SETTINGS 2>&1 | Out-Null
& $adb shell pm grant $pkg android.permission.POST_NOTIFICATIONS 2>&1 | Out-Null

if ($EnableAccessibility) {
    Write-Host "开启无障碍服务 ..."
    # 保留已有服务，避免覆盖其他无障碍应用
    $current = (& $adb shell settings get secure enabled_accessibility_services) -replace "`r", ""
    if ($current -eq "null") { $current = "" }
    $parts = @($current -split ":" | Where-Object { $_ -and $_ -ne $a11yComponent })
    $parts += $a11yComponent
    $joined = ($parts -join ":")
    & $adb shell settings put secure enabled_accessibility_services $joined
    & $adb shell settings put secure accessibility_enabled 1
    Write-Host "  已启用：$a11yComponent"
}

Write-Host "启动 $activity ..."
& $adb shell am force-stop $pkg
& $adb shell am start -n $activity

Write-Host ""
Write-Host "最近日志（Ctrl+C 退出）：" -ForegroundColor Cyan
$pkgTag = "${pkg}:V"
& $adb logcat -d -t 120 "AndroidRuntime:E" $pkgTag "ActivityManager:I" "*:S"
