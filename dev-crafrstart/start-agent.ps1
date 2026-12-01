# Agent 工作台一键启动：Python 智能面 8000 → 控制面 8080 → 前端 5173
param([switch]$NoBrowser)
. "$PSScriptRoot\_common.ps1"

Test-Infra

$aiDir = Join-Path $Repo 'projects\agent\ai'
$aiPython = Join-Path $aiDir '.venv\Scripts\python.exe'
$ok = $true
if (Test-Path $aiPython) {
  $ok = (Start-App -Name 'agent-ai' -FilePath $aiPython `
      -Arguments @('-m', 'uvicorn', 'agenthub_ai.main:app', '--host', '127.0.0.1', '--port', '8000', '--no-access-log') `
      -WorkDir $aiDir -Port $Ports.agentAi -TimeoutSec 120) -and $ok
} else {
  Write-Host '  [跳过] 未找到 ai/.venv，先按 docs/agent/08 创建虚拟环境' -ForegroundColor Yellow
}

$ok = (Start-App -Name 'agent-api' -FilePath 'java.exe' -Arguments @('-jar', (Get-Jar 'agent')) `
    -WorkDir (Join-Path $Packages 'agent') -Port $Ports.agentApi -TimeoutSec 120) -and $ok

$ok = (Start-NodeApp -Name 'agent-web' -WorkDir (Join-Path $Repo 'projects\agent\web') -Port $Ports.agentWeb) -and $ok

Show-Ports
if ($ok -and -not $NoBrowser) { Start-Process 'http://localhost:5173/' }
