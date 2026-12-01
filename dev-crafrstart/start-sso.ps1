# 身份中心一键启动（端口 8070，页面与 OIDC 同进程）
param([switch]$NoBrowser)
. "$PSScriptRoot\_common.ps1"

Test-Infra
# 开发模式：放开来源校验，手机通过局域网 IP 访问 dev 前端时不再报「请求来源不合法」
$env:SSO_DEV_MODE = 'true'
$ok = Start-App -Name 'sso' -FilePath 'java.exe' -Arguments @('-jar', (Get-Jar 'sso')) `
  -WorkDir (Join-Path $Packages 'sso') -Port $Ports.sso -TimeoutSec 90

Show-Ports
if ($ok -and -not $NoBrowser) { Start-Process 'http://localhost:8070/' }
