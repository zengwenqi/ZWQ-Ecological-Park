param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$Rest
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$python = Join-Path $projectRoot 'projects\agent\ai\.venv\Scripts\python.exe'

if (-not (Test-Path $python)) {
    Write-Error "未找到 Python 虚拟环境：$python，请先在 projects\agent\ai 下创建 .venv"
    exit 1
}

& $python (Join-Path $PSScriptRoot 'backup_knowledge.py') @Rest
exit $LASTEXITCODE
