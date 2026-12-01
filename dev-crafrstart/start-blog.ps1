# 博客一键启动：后端 8090 → 前端 4324（前端代理 /blog/v1 到后端）
param([switch]$NoBrowser)
. "$PSScriptRoot\_common.ps1"

Test-Infra

$ok = (Start-App -Name 'blog-api' -FilePath 'java.exe' -Arguments @('-jar', (Get-Jar 'blog')) `
    -WorkDir (Join-Path $Packages 'blog') -Port $Ports.blogApi -TimeoutSec 90) -and $ok

$ok = (Start-NodeApp -Name 'blog-web' -WorkDir (Join-Path $Repo 'projects\blog\web-next') -Port $Ports.blogWeb) -and $ok

Show-Ports
if ($ok -and -not $NoBrowser) { Start-Process 'http://localhost:4324/' }
