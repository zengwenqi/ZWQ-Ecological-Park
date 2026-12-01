$ErrorActionPreference = 'Stop'

# 本轮停止失败的 PID；由 stop-all 决定是否请求管理员权限重试
$script:StopFailures = @()
$script:StopFailureLabels = @{}

# 统一路径与端口定义；所有脚本都从本文件取值，避免端口散落
$Root = $PSScriptRoot
$Repo = Split-Path -Parent $Root
$LogDir = Join-Path $Root 'logs'
$Packages = Join-Path $Root 'packages'
if (-not (Test-Path $LogDir)) { New-Item -ItemType Directory -Path $LogDir | Out-Null }

$Ports = [ordered]@{
  sso        = 8070
  ssoWeb     = 8071
  portalApi  = 8100
  portalWeb  = 4334
  agentAi    = 8000
  agentApi   = 8080
  agentWeb   = 5173
  blogApi    = 8090
  blogWeb    = 4324
}

function Test-Port {
  param([int]$Port)
  # Vite 默认把 localhost 解析到 ::1，只探 IPv4 会把运行中的前端误判为未启动
  foreach ($hostName in @('127.0.0.1', '::1')) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
      $client.Connect($hostName, $Port)
      $client.Close()
      return $true
    } catch {
      # 继续尝试下一个地址
    } finally {
      $client.Dispose()
    }
  }
  return $false
}

function Wait-Port {
  param([int]$Port, [int]$TimeoutSec = 90, [string]$Name = '')
  $deadline = (Get-Date).AddSeconds($TimeoutSec)
  while ((Get-Date) -lt $deadline) {
    if (Test-Port $Port) { return $true }
    Start-Sleep -Milliseconds 800
  }
  Write-Host ("  [超时] {0} 端口 {1} 在 {2} 秒内未就绪，查看 logs 了解原因" -f $Name, $Port, $TimeoutSec) -ForegroundColor Yellow
  return $false
}

function Get-Jar {
  param([string]$Project)
  $dir = Join-Path $Packages $Project
  $jar = Get-ChildItem $dir -Filter '*.jar' -File -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
  if (-not $jar) { throw "未找到 $Project 的包：$dir" }
  return $jar.FullName
}

function Save-Pid {
  param([string]$Name, [int]$ProcessId)
  Set-Content -Path (Join-Path $LogDir "$Name.pid") -Value $ProcessId -Encoding ASCII
}

function Read-Pid {
  param([string]$Name)
  $file = Join-Path $LogDir "$Name.pid"
  if (-not (Test-Path $file)) { return $null }
  $value = Get-Content $file -ErrorAction SilentlyContinue | Select-Object -First 1
  if (-not $value) { return $null }
  return [int]$value
}

function Start-App {
  param(
    [string]$Name,
    [string]$FilePath,
    [string[]]$Arguments,
    [string]$WorkDir,
    [int]$Port,
    [int]$TimeoutSec = 90
  )

  if (Test-Port $Port) {
    Write-Host ("  - {0} 已在运行（{1}），跳过" -f $Name, $Port) -ForegroundColor DarkGray
    return $true
  }

  $outLog = Join-Path $LogDir "$Name.out.log"
  $errLog = Join-Path $LogDir "$Name.err.log"
  Write-Host ("  -> 启动 {0}（端口 {1}）" -f $Name, $Port) -ForegroundColor Cyan

  $proc = Start-Process -FilePath $FilePath `
    -ArgumentList $Arguments `
    -WorkingDirectory $WorkDir `
    -RedirectStandardOutput $outLog `
    -RedirectStandardError $errLog `
    -WindowStyle Hidden `
    -PassThru

  Save-Pid $Name $proc.Id
  if (Wait-Port -Port $Port -TimeoutSec $TimeoutSec -Name $Name) {
    Write-Host ("     OK  {0}  {1}" -f $Name, $Port) -ForegroundColor Green
    return $true
  }
  Write-Host ("     FAIL {0}  日志：{1}" -f $Name, $outLog) -ForegroundColor Red
  return $false
}

function Start-NodeApp {
  param(
    [string]$Name,
    [string]$WorkDir,
    [int]$Port,
    [int]$TimeoutSec = 90
  )
  if (-not (Test-Path (Join-Path $WorkDir 'node_modules'))) {
    Write-Host ("  [跳过] {0} 未安装依赖，先在该目录执行 npm install" -f $Name) -ForegroundColor Yellow
    return $false
  }
  # 监听所有网卡：手机/局域网设备可直接访问 dev 前端（vite 配置里也设了 host: true）
  return Start-App -Name $Name -FilePath 'cmd.exe' -Arguments @('/c', 'npm run dev -- --host 0.0.0.0') `
    -WorkDir $WorkDir -Port $Port -TimeoutSec $TimeoutSec
}

function Test-IsAdmin {
  $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
  return (New-Object Security.Principal.WindowsPrincipal($identity)).IsInRole(
    [Security.Principal.WindowsBuiltInRole]::Administrator
  )
}

function Stop-PidTree {
  param([int]$TargetPid, [string]$Label)

  if (-not (Get-Process -Id $TargetPid -ErrorAction SilentlyContinue)) {
    return $true
  }

  # 管理员启动的进程会让 taskkill 报「拒绝访问」。把 stdout/stderr 落到临时文件再读，
  # 既避免原生程序写 stderr 触发 NativeCommandError 中断脚本，也能拿到干净的原因文本。
  $stamp = [guid]::NewGuid().ToString('N')
  $outFile = Join-Path $env:TEMP "agenthub-kill-$stamp.out"
  $errFile = Join-Path $env:TEMP "agenthub-kill-$stamp.err"
  $code = 1
  $lines = @()
  try {
    $proc = Start-Process -FilePath 'taskkill.exe' `
      -ArgumentList @('/PID', "$TargetPid", '/T', '/F') `
      -RedirectStandardOutput $outFile -RedirectStandardError $errFile `
      -WindowStyle Hidden -Wait -PassThru
    if ($proc) { $code = $proc.ExitCode }
  } catch {
    $code = -1
    $lines = @($_.Exception.Message)
  } finally {
    foreach ($file in @($outFile, $errFile)) {
      if (Test-Path $file) {
        $lines += Get-Content -Path $file -Encoding Default -ErrorAction SilentlyContinue
      }
    }
    Remove-Item $outFile, $errFile -ErrorAction SilentlyContinue
  }

  if ($code -eq 0) {
    Write-Host ("  - 已停止 {0}（PID {1}）" -f $Label, $TargetPid) -ForegroundColor Green
    return $true
  }

  $last = $lines | Where-Object { $_ -and "$_".Trim() } | Select-Object -Last 1
  $reason = if ($last) { ("$last" -replace '\s+', ' ').Trim() } else { "taskkill 退出码 $code" }
  $reason = $reason -replace '^(ERROR|错误|Reason)\s*[：:]\s*', ''
  if ($reason -match 'Access is denied|拒绝访问|exit code 5') {
    $reason = '拒绝访问：该进程以管理员权限启动，普通窗口无法结束'
  }
  Write-Host ("  ! 停止失败 {0}（PID {1}）：{2}" -f $Label, $TargetPid, $reason) -ForegroundColor Yellow
  if ($script:StopFailures -notcontains $TargetPid) {
    $script:StopFailures += $TargetPid
  }
  $script:StopFailureLabels[$TargetPid] = $Label
  return $false
}

function Stop-App {
  param([string]$Name, [int]$Port)

  $procId = Read-Pid $Name
  if ($procId) {
    if (Stop-PidTree -TargetPid $procId -Label $Name) {
      Remove-Item (Join-Path $LogDir "$Name.pid") -ErrorAction SilentlyContinue
    }
  }

  # 兜底：按端口清理残留进程（只杀 LISTENING，避免误杀连接到该端口的客户端进程）
  if (Test-Port $Port) {
    $rows = & netstat.exe -ano -p tcp
    foreach ($row in $rows) {
      $parts = ($row -split '\s+') | Where-Object { $_ }
      if ($parts.Count -ge 5 -and $parts[1] -match (":{0}$" -f $Port) -and $parts[3] -eq 'LISTENING') {
        $owner = $parts[4]
        if ($owner -match '^\d+$' -and [int]$owner -ne 0) {
          if (Get-Process -Id ([int]$owner) -ErrorAction SilentlyContinue) {
            $null = Stop-PidTree -TargetPid ([int]$owner) -Label ("端口 {0}" -f $Port)
          }
        }
      }
    }
    Start-Sleep -Milliseconds 200
  }
}

function Show-Ports {
  foreach ($key in $Ports.Keys) {
    $port = $Ports[$key]
    $state = if (Test-Port $port) { 'UP  ' } else { 'DOWN' }
    $color = if ($state -eq 'UP  ') { 'Green' } else { 'DarkGray' }
    Write-Host ("  {0,-8} {1,-5} {2}" -f $key, $port, $state) -ForegroundColor $color
  }
}

function Test-Infra {
  $checks = @(
    @{ Name = 'MySQL'; Port = 13306 },
    @{ Name = 'Redis'; Port = 6379 },
    @{ Name = 'MinIO'; Port = 9005 }
  )
  $missing = @()
  foreach ($c in $checks) {
    if (-not (Test-Port $c.Port)) { $missing += $c.Name }
  }
  if ($missing.Count -gt 0) {
    Write-Host ("  [提醒] 基础设施未就绪：{0}（后端会启动失败或功能降级）" -f ($missing -join ' / ')) -ForegroundColor Yellow
  } else {
    Write-Host '  基础设施 MySQL / Redis / MinIO 均在运行' -ForegroundColor Green
  }
}
