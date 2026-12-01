# 单独启动 Agent 的 Python 智能面（FastAPI，端口 8000）
param([switch]$NoBrowser)
. "$PSScriptRoot\_common.ps1"

Test-Infra

$aiDir = Join-Path $Repo 'projects\agent\ai'
$aiPython = Join-Path $aiDir '.venv\Scripts\python.exe'
if (-not (Test-Path $aiPython)) {
  Write-Host '未找到 projects\agent\ai\.venv，请先创建虚拟环境并安装依赖：' -ForegroundColor Yellow
  Write-Host '  cd projects\agent\ai; python -m venv .venv; .\.venv\Scripts\pip install -e .' -ForegroundColor DarkGray
  exit 1
}

Start-App -Name 'agent-ai' -FilePath $aiPython `
  -Arguments @('-m', 'uvicorn', 'agenthub_ai.main:app', '--host', '127.0.0.1', '--port', '8000', '--no-access-log') `
  -WorkDir $aiDir -Port $Ports.agentAi -TimeoutSec 120 | Out-Null

Show-Ports
