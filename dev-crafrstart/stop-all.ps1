# 一键停止：按 pid 文件停止，再按端口兜底清理（仅限本项目固定端口）
. "$PSScriptRoot\_common.ps1"

Write-Host ''
Write-Host '正在停止 AgentHub 工作区服务...' -ForegroundColor White
Write-Host '----------------------------------------' -ForegroundColor DarkGray

Stop-App 'portal-web' $Ports.portalWeb
Stop-App 'portal-api' $Ports.portalApi
Stop-App 'blog-web'   $Ports.blogWeb
Stop-App 'blog-api'   $Ports.blogApi
Stop-App 'agent-web'  $Ports.agentWeb
Stop-App 'agent-api'  $Ports.agentApi
Stop-App 'agent-ai'   $Ports.agentAi
Stop-App 'sso-web'    $Ports.ssoWeb
Stop-App 'sso'        $Ports.sso

Write-Host ''
Write-Host '停止后的端口状态' -ForegroundColor White
Show-Ports

# 管理员启动的进程（IDE / 服务）普通权限杀不掉；失败时自动请求提权重试一次
$failed = @($script:StopFailures | Where-Object { $_ } | Select-Object -Unique)
if ($failed.Count -eq 0) {
  Write-Host ''
  Write-Host '全部服务已停止。' -ForegroundColor Green
  Write-Host ''
  return
}

$describe = ($failed | ForEach-Object {
  if ($script:StopFailureLabels.ContainsKey($_)) {
    '（{0}）PID {1}' -f $script:StopFailureLabels[$_], $_
  } else {
    'PID {0}' -f $_
  }
}) -join '、'
$killCommands = ($failed | ForEach-Object { 'taskkill /F /T /PID {0}' -f $_ }) -join '; '

Write-Host ''
Write-Host ("仍无法停止：{0}" -f $describe) -ForegroundColor Yellow

if (Test-IsAdmin) {
  Write-Host '当前已是管理员权限仍失败，请确认这些进程是否由 Windows 服务或其它账号托管。' -ForegroundColor Red
  Write-Host ''
  return
}

Write-Host '原因：这些进程是用管理员权限启动的（通常来自「以管理员身份运行」的终端），普通窗口无权结束。' -ForegroundColor Yellow
Write-Host '正在以管理员身份重新执行停止脚本，请在 UAC 弹窗中点击「是」...' -ForegroundColor Yellow
$elevated = $false
try {
  $arguments = @(
    '-NoProfile',
    '-ExecutionPolicy', 'Bypass',
    '-NoExit',
    '-File', "`"$PSCommandPath`""
  )
  Start-Process -FilePath 'powershell.exe' -Verb RunAs -ArgumentList $arguments | Out-Null
  $elevated = $true
} catch {
  $elevated = $false
}

if (-not $elevated) {
  Write-Host ''
  Write-Host '无法自动提权（当前会话无法弹出 UAC）。请任选一种方式：' -ForegroundColor Red
  Write-Host '  1) 右键 stop-all.cmd →「以管理员身份运行」' -ForegroundColor Red
  Write-Host ("  2) 在管理员 PowerShell 中执行：{0}" -f $killCommands) -ForegroundColor Red
}
Write-Host ''
