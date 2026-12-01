# 一键启动：身份中心 → Agent（AI / 控制面 / 前端）→ 博客（后端 / 前端）→ 门户（后端 / 前端）
# 用法：
#   .\start-all.ps1                # 全部启动并打开博客
#   .\start-all.ps1 -NoBrowser     # 不自动打开浏览器
#   .\start-all.ps1 -SkipAgent     # 只起身份中心 + 博客 + 门户
#   .\start-all.ps1 -SkipSso       # 只起 Agent + 博客 + 门户（需身份中心已在别处运行）
param(
  [switch]$NoBrowser,
  [switch]$SkipSso,
  [switch]$SkipAgent,
  [switch]$SkipBlog,
  [switch]$SkipPortal
)

. "$PSScriptRoot\_common.ps1"

Write-Host ''
Write-Host 'AgentHub 工作区 · 一键启动' -ForegroundColor White
Write-Host '----------------------------------------' -ForegroundColor DarkGray
Test-Infra
Write-Host ''

$ok = $true

if (-not $SkipSso) {
  Write-Host '[1/4] 身份中心 agenthub-sso' -ForegroundColor White
  # 开发模式：放开来源校验，手机通过局域网 IP 访问 dev 前端时不再报「请求来源不合法」
  $env:SSO_DEV_MODE = 'true'
  $ssoJar = Get-Jar 'sso'
  $ok = (Start-App -Name 'sso' -FilePath 'java.exe' -Arguments @('-jar', $ssoJar) `
      -WorkDir (Join-Path $Packages 'sso') -Port $Ports.sso -TimeoutSec 90) -and $ok
  Write-Host ''
}

if (-not $SkipAgent) {
  Write-Host '[2/4] Agent 工作台（智能面 / 控制面 / 前端）' -ForegroundColor White
  $aiDir = Join-Path $Repo 'projects\agent\ai'
  $aiPython = Join-Path $aiDir '.venv\Scripts\python.exe'
  if (Test-Path $aiPython) {
    $ok = (Start-App -Name 'agent-ai' -FilePath $aiPython `
        -Arguments @('-m', 'uvicorn', 'agenthub_ai.main:app', '--host', '127.0.0.1', '--port', '8000', '--no-access-log') `
        -WorkDir $aiDir -Port $Ports.agentAi -TimeoutSec 120) -and $ok
  } else {
    Write-Host '  [跳过] 未找到 ai/.venv，先按 docs/agent/08 创建虚拟环境' -ForegroundColor Yellow
  }

  $agentJar = Get-Jar 'agent'
  $ok = (Start-App -Name 'agent-api' -FilePath 'java.exe' -Arguments @('-jar', $agentJar) `
      -WorkDir (Join-Path $Packages 'agent') -Port $Ports.agentApi -TimeoutSec 120) -and $ok

  $ok = (Start-NodeApp -Name 'agent-web' -WorkDir (Join-Path $Repo 'projects\agent\web') `
      -Port $Ports.agentWeb) -and $ok
  Write-Host ''
}

if (-not $SkipBlog) {
  Write-Host '[3/4] 博客（后端 / 前端）' -ForegroundColor White
  $blogJar = Get-Jar 'blog'
  $ok = (Start-App -Name 'blog-api' -FilePath 'java.exe' -Arguments @('-jar', $blogJar) `
      -WorkDir (Join-Path $Packages 'blog') -Port $Ports.blogApi -TimeoutSec 90) -and $ok

  $ok = (Start-NodeApp -Name 'blog-web' -WorkDir (Join-Path $Repo 'projects\blog\web-next') `
      -Port $Ports.blogWeb) -and $ok
  Write-Host ''
}

if (-not $SkipPortal) {
  Write-Host '[4/4] 生态门户（后端 / 前端）' -ForegroundColor White
  # 开发态优先读仓库清单目录，新增 JSON 无需重新打包
  $manifests = Join-Path $Repo 'ecosystem\manifests'
  if (-not (Test-Path $manifests)) { $manifests = Join-Path $Packages 'portal\manifests' }
  $env:PORTAL_MANIFESTS_DIR = $manifests

  $portalJar = Get-Jar 'portal'
  $ok = (Start-App -Name 'portal-api' -FilePath 'java.exe' -Arguments @('-jar', $portalJar) `
      -WorkDir (Join-Path $Packages 'portal') -Port $Ports.portalApi -TimeoutSec 90) -and $ok

  $ok = (Start-NodeApp -Name 'portal-web' -WorkDir (Join-Path $Repo 'projects\portal\web') `
      -Port $Ports.portalWeb) -and $ok
  Write-Host ''
}

Write-Host '当前端口状态' -ForegroundColor White
Show-Ports
Write-Host ''
Write-Host '入口：' -ForegroundColor White
Write-Host '  博客      http://localhost:4324/'
Write-Host '  Agent     http://localhost:5173/'
Write-Host '  身份中心  http://localhost:8070/'
Write-Host '  门户      http://localhost:4334/'
Write-Host ('  日志目录  {0}' -f $LogDir) -ForegroundColor DarkGray
Write-Host ''

if (-not $ok) {
  Write-Host '部分服务未就绪，请查看 logs 下对应 *.err.log' -ForegroundColor Yellow
}

if (-not $NoBrowser -and (Test-Port $Ports.blogWeb)) {
  Start-Process 'http://localhost:4324/'
}
