# 单独启动身份中心前端 dev server（8071，代理 /api /oidc 到 8070）
# 注意：一键启动默认用 jar 内已打包的前端（8070），本脚本只用于前端开发调试。
param([switch]$NoBrowser)
. "$PSScriptRoot\_common.ps1"

$ok = Start-NodeApp -Name 'sso-web' -WorkDir (Join-Path $Repo 'projects\sso\web') -Port $Ports.ssoWeb

Show-Ports
if ($ok -and -not $NoBrowser) { Start-Process 'http://localhost:8071/' }
