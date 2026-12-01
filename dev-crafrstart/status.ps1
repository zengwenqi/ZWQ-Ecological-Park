# 查看四个项目与基础设施的端口状态、包版本
. "$PSScriptRoot\_common.ps1"

Write-Host ''
Write-Host '服务状态' -ForegroundColor White
Write-Host '----------------------------------------' -ForegroundColor DarkGray
Show-Ports

Write-Host ''
Write-Host '基础设施' -ForegroundColor White
Write-Host '----------------------------------------' -ForegroundColor DarkGray
foreach ($item in @(@{ Name = 'MySQL'; Port = 13306 }, @{ Name = 'Redis'; Port = 6379 }, @{ Name = 'MinIO'; Port = 9005 }, @{ Name = 'Qdrant'; Port = 6333 })) {
  $state = if (Test-Port $item.Port) { 'UP' } else { 'DOWN' }
  $color = if ($state -eq 'UP') { 'Green' } else { 'DarkGray' }
  Write-Host ("  {0,-8} {1,-5} {2}" -f $item.Name, $item.Port, $state) -ForegroundColor $color
}

Write-Host ''
Write-Host '包与产物' -ForegroundColor White
Write-Host '----------------------------------------' -ForegroundColor DarkGray
Get-ChildItem $Packages -Recurse -File -Include '*.jar', '*.whl', 'index.html' -ErrorAction SilentlyContinue |
  Sort-Object FullName |
  ForEach-Object {
    $rel = $_.FullName.Substring($Packages.Length + 1)
    # switch 会覆盖 $_，先取出文件对象再格式化
    $file = $_
    $size = switch ($file.Extension) { '.jar' { '{0:N1} MB' -f ($file.Length / 1MB) } '.whl' { '{0:N0} KB' -f ($file.Length / 1KB) } default { 'web dist' } }
    Write-Host ("  {0,-52} {1,-10} {2:yyyy-MM-dd HH:mm}" -f $rel, $size, $file.LastWriteTime)
  }
Write-Host ''
