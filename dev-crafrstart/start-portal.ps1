# 门户一键启动：后端 8100 → 前端 4334（前端代理 /portal/v1 到后端）
param([switch]$NoBrowser)
. "$PSScriptRoot\_common.ps1"

Test-Infra

# 开发态优先读仓库清单目录，新增 JSON 无需重新打包；包内缺失时回退到发布包
$manifests = Join-Path $Repo 'ecosystem\manifests'
if (-not (Test-Path $manifests)) { $manifests = Join-Path $Packages 'portal\manifests' }
$env:PORTAL_MANIFESTS_DIR = $manifests

$ok = $true
$ok = (Start-App -Name 'portal-api' -FilePath 'java.exe' -Arguments @('-jar', (Get-Jar 'portal')) `
    -WorkDir (Join-Path $Packages 'portal') -Port $Ports.portalApi -TimeoutSec 90) -and $ok

$ok = (Start-NodeApp -Name 'portal-web' -WorkDir (Join-Path $Repo 'projects\portal\web') -Port $Ports.portalWeb) -and $ok

Show-Ports
if ($ok -and -not $NoBrowser) { Start-Process 'http://localhost:4334/' }
