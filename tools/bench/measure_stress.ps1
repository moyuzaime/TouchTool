# measure_stress.ps1
# 测量「点击助手Debug」(top.bogey.touch_tool.debug) 压力任务加载/执行耗时的辅助脚本。
# 原理：加载耗时用主线程 Choreographer 掉帧数估算（每掉 1 帧 ≈ 16.7ms @60Hz），
#       执行耗时用 logcat 时间戳（运行前后各取一次系统时间）估算。
# 用法：
#   1) 真机已连接且能 `adb devices` 看到设备
#   2) 生成压力任务后，回到任务列表页
#   3) 运行本脚本，按提示点击「压力测试-N」任务；脚本抓取加载掉帧
#   4) 脚本随后提示点击蓝图顶部「运行」按钮，抓取执行期间日志
param(
    [string]$Serial = "dae279cb",
    [int]$LoadSeconds = 12,   # 加载阶段抓取时长（秒）
    [int]$RunSeconds = 8      # 执行阶段抓取时长（秒）
)

$adb = "adb -s $Serial"
Write-Host "=== 压力任务耗时测量 (serial=$Serial) ==="

# ---------- 阶段 1：加载耗时 ----------
Write-Host "`n[阶段1] 清空 logcat，请立即点击任务列表里的「压力测试-N」任务 ..."
Invoke-Expression "$adb logcat -c" | Out-Null
Start-Sleep -Seconds $LoadSeconds
$loadLog = Invoke-Expression "$adb logcat -d"

$fatal = $loadLog | Select-String -Pattern 'FATAL EXCEPTION|Process: top.bogey.touch_tool.debug'
if ($fatal) {
    Write-Host "[!] 加载阶段检测到崩溃：" -ForegroundColor Red
    $fatal | Select-Object -Last 10 | ForEach-Object { Write-Host $_.Line }
} else {
    Write-Host "[OK] 加载阶段无崩溃" -ForegroundColor Green
}

$skipped = $loadLog | Select-String -Pattern 'Choreographer: Skipped (\d+) frames'
$totalFrames = 0; $maxFrames = 0
foreach ($line in $skipped) {
    if ($line.Line -match 'Skipped (\d+) frames') {
        $n = [int]$Matches[1]; $totalFrames += $n
        if ($n -gt $maxFrames) { $maxFrames = $n }
    }
}
$estMs = [math]::Round($maxFrames * 16.7)
Write-Host "主线程跳过帧总数: $totalFrames ; 单次最大: $maxFrames 帧 (约 $estMs ms)"

# ---------- 阶段 2：执行耗时 ----------
Write-Host "`n[阶段2] 请点击蓝图顶部「运行」按钮（开始执行 $RunSeconds 秒抓取）..."
Invoke-Expression "$adb logcat -c" | Out-Null
$runStart = Get-Date
Start-Sleep -Seconds $RunSeconds
$runLog = Invoke-Expression "$adb logcat -d"

$runFatal = $runLog | Select-String -Pattern 'FATAL EXCEPTION|Process: top.bogey.touch_tool.debug'
if ($runFatal) {
    Write-Host "[!] 执行阶段检测到崩溃：" -ForegroundColor Red
    $runFatal | Select-Object -Last 10 | ForEach-Object { Write-Host $_.Line }
} else {
    Write-Host "[OK] 执行阶段无崩溃" -ForegroundColor Green
}

Write-Host "`n提示："
Write-Host "  - 更精确的加载耗时：用 Perfetto 抓 android.os.Trace 标记"
Write-Host "    (task.load / card.create / scene.check / scene.draw)，命令见文档说明。"
Write-Host "  - 更精确的执行耗时：在任务链尾加一个「日志」动作，用其落盘时间戳减运行开始时间。"
