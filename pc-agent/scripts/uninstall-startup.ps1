$TaskName = "AntigravityControlPCAgent"
if (Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue) {
    Stop-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
    Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false
    Write-Host "Đã gỡ bỏ tác vụ chạy ngầm $TaskName." -ForegroundColor Green
} else {
    Write-Host "Không tìm thấy tác vụ $TaskName." -ForegroundColor Yellow
}
