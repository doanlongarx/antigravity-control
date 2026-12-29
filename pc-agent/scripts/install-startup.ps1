$ErrorActionPreference = "Stop"
$TaskName = "AntigravityControlPCAgent"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$AgentDir = Split-Path -Parent $ScriptDir
$NodeExe = (Get-Command node).Source

Write-Host "Đăng ký chạy ngầm khi đăng nhập Windows cho $TaskName..." -ForegroundColor Cyan
Write-Host "Node: $NodeExe"
Write-Host "Agent: $AgentDir"

$Action = New-ScheduledTaskAction -Execute "wscript.exe" -Argument "`"$ScriptDir\start-background.vbs`"" -WorkingDirectory $AgentDir
$Trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
$Settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1)

Register-ScheduledTask -TaskName $TaskName -Action $Action -Trigger $Trigger -Settings $Settings -Force | Out-Null
Start-ScheduledTask -TaskName $TaskName

Write-Host "Hoàn tất! Antigravity Control PC Agent đã được cài chạy ngầm và khởi động." -ForegroundColor Green
Write-Host "Mở trình duyệt tới http://localhost:4810/setup để kết nối Google Drive và xem mã QR." -ForegroundColor Yellow
