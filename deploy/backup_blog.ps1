<#
.SYNOPSIS
博客本地备份：mysqldump 导出 blog 库，并按 MinIO blog-media 桶生成对象清单。

.DESCRIPTION
默认值取自本地开发环境，可用参数或环境变量覆盖：
  BLOG_DB_HOST / BLOG_DB_PORT / BLOG_DB_USER / BLOG_DB_PASSWORD / BLOG_DB_NAME
  BLOG_MINIO_ENDPOINT / BLOG_MINIO_ACCESS_KEY / BLOG_MINIO_SECRET_KEY / BLOG_MINIO_BUCKET

.PARAMETER Out
输出目录；缺省为 backup/blog-backup-时间戳

.EXAMPLE
powershell -File deploy/backup_blog.ps1
powershell -File deploy/backup_blog.ps1 -Zip
powershell -File deploy/backup_blog.ps1 -SkipMinio -Out D:\backup\blog
#>
param(
    [string]$Out = '',
    [string]$DbHost = $(if ($env:BLOG_DB_HOST) { $env:BLOG_DB_HOST } else { '127.0.0.1' }),
    [int]$DbPort = $(if ($env:BLOG_DB_PORT) { [int]$env:BLOG_DB_PORT } else { 13306 }),
    [string]$DbUser = $(if ($env:BLOG_DB_USER) { $env:BLOG_DB_USER } else { 'root' }),
    [string]$DbPassword = $(if ($env:BLOG_DB_PASSWORD) { $env:BLOG_DB_PASSWORD } else { '123456' }),
    [string]$DbName = $(if ($env:BLOG_DB_NAME) { $env:BLOG_DB_NAME } else { 'blog' }),
    [string]$MysqlDump = 'mysqldump',
    [string]$MinioEndpoint = $(if ($env:BLOG_MINIO_ENDPOINT) { $env:BLOG_MINIO_ENDPOINT } else { 'http://127.0.0.1:9005' }),
    [string]$MinioAccessKey = $(if ($env:BLOG_MINIO_ACCESS_KEY) { $env:BLOG_MINIO_ACCESS_KEY } else { 'zengwenqi' }),
    [string]$MinioSecretKey = $(if ($env:BLOG_MINIO_SECRET_KEY) { $env:BLOG_MINIO_SECRET_KEY } else { 'zengwenqi' }),
    [string]$Bucket = $(if ($env:BLOG_MINIO_BUCKET) { $env:BLOG_MINIO_BUCKET } else { 'blog-media' }),
    [string]$Region = 'us-east-1',
    [switch]$SkipMysql,
    [switch]$SkipMinio,
    [switch]$Zip
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'

if ($Out) {
    $outDir = [System.IO.Path]::GetFullPath($Out)
    if (Test-Path $outDir) {
        $outDir = Join-Path (Split-Path -Parent $outDir) ((Split-Path -Leaf $outDir) + "-$stamp")
    }
} else {
    $outDir = Join-Path $projectRoot "backup\blog-backup-$stamp"
}
New-Item -ItemType Directory -Path $outDir -Force | Out-Null

function Write-Step([string]$Message) {
    Write-Host $Message
}

function Get-Sha256Hex([string]$Text) {
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try {
        $bytes = [System.Text.Encoding]::UTF8.GetBytes($Text)
        return ([BitConverter]::ToString($sha.ComputeHash($bytes)) -replace '-', '').ToLowerInvariant()
    } finally {
        $sha.Dispose()
    }
}

function Get-HmacSha256([byte[]]$Key, [string]$Text) {
    $hmac = [System.Security.Cryptography.HMACSHA256]::new($Key)
    try {
        return $hmac.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($Text))
    } finally {
        $hmac.Dispose()
    }
}

# MinIO 走 S3 协议，用 SigV4 手写签名单页 ListObjectsV2
function Invoke-ListObjectsV2([string]$ContinuationToken) {
    $endpoint = $MinioEndpoint.TrimEnd('/')
    $uri = [Uri]$endpoint
    $amzDate = (Get-Date).ToUniversalTime().ToString('yyyyMMddTHHmmssZ')
    $dateStamp = $amzDate.Substring(0, 8)
    $payloadHash = Get-Sha256Hex ''
    $hostHeader = $uri.Authority

    $queryParts = @('list-type=2')
    if ($ContinuationToken) {
        $queryParts += 'continuation-token=' + [Uri]::EscapeDataString($ContinuationToken)
    }
    $canonicalQuery = ($queryParts | Sort-Object) -join '&'
    $canonicalUri = '/' + $Bucket
    $canonicalHeaders = "host:$hostHeader`n" +
        "x-amz-content-sha256:$payloadHash`n" +
        "x-amz-date:$amzDate`n"
    $signedHeaders = 'host;x-amz-content-sha256;x-amz-date'
    # 规范请求里 CanonicalHeaders 自身以换行结尾，签名规范还要求再空一行接 SignedHeaders
    $canonicalRequest = "GET`n$canonicalUri`n$canonicalQuery`n$canonicalHeaders`n$signedHeaders`n$payloadHash"
    $scope = "$dateStamp/$Region/s3/aws4_request"
    $stringToSign = "AWS4-HMAC-SHA256`n$amzDate`n$scope`n$(Get-Sha256Hex $canonicalRequest)"

    $key = Get-HmacSha256 ([System.Text.Encoding]::UTF8.GetBytes("AWS4$MinioSecretKey")) $dateStamp
    $key = Get-HmacSha256 $key $Region
    $key = Get-HmacSha256 $key 's3'
    $key = Get-HmacSha256 $key 'aws4_request'
    $signature = ([BitConverter]::ToString((Get-HmacSha256 $key $stringToSign)) -replace '-', '').ToLowerInvariant()

    $headers = @{
        Authorization          = "AWS4-HMAC-SHA256 Credential=$MinioAccessKey/$scope, SignedHeaders=$signedHeaders, Signature=$signature"
        'x-amz-content-sha256' = $payloadHash
        'x-amz-date'           = $amzDate
    }
    $response = Invoke-WebRequest -Uri "$endpoint$canonicalUri`?$canonicalQuery" -Headers $headers -UseBasicParsing -TimeoutSec 60
    $raw = $response.Content
    if ($raw -is [byte[]]) {
        $raw = [System.Text.Encoding]::UTF8.GetString($raw)
    }
    return [xml]$raw
}

$result = [ordered]@{
    createdAt = (Get-Date).ToString('yyyy-MM-ddTHH:mm:ss')
    mysql     = $null
    minio     = $null
    errors    = @()
}

Write-Step '=' * 64
Write-Step "博客备份开始：$stamp"
Write-Step "  输出目录：$outDir"
Write-Step "  MySQL：$DbUser@$DbHost`:$DbPort/$DbName"
Write-Step "  MinIO：$MinioEndpoint/$Bucket"
Write-Step '=' * 64

if (-not $SkipMysql) {
    Write-Step '1/2 导出 MySQL …'
    $sqlPath = Join-Path $outDir "$DbName.sql"
    try {
        & $MysqlDump "--host=$DbHost" "--port=$DbPort" "--user=$DbUser" "--password=$DbPassword" `
            '--single-transaction' '--quick' '--routines' '--triggers' '--no-tablespaces' `
            '--default-character-set=utf8mb4' "--databases" $DbName "--result-file=$sqlPath"
        if ($LASTEXITCODE -ne 0) {
            throw "mysqldump 退出码 $LASTEXITCODE"
        }
        $bytes = (Get-Item $sqlPath).Length
        $result.mysql = [ordered]@{ status = 'ok'; file = "$DbName.sql"; bytes = $bytes }
        Write-Step ("  MySQL 完成：{0:N1} KB -> {1}" -f ($bytes / 1KB), $sqlPath)
    } catch {
        $message = "MySQL 导出失败: $_"
        Write-Step "  $message"
        $result.errors += $message
        $result.mysql = [ordered]@{ status = 'failed'; error = "$_" }
    }
}

if (-not $SkipMinio) {
    Write-Step '2/2 读取 MinIO 对象清单 …'
    $manifestPath = Join-Path $outDir 'minio-objects.json'
    try {
        $objects = New-Object System.Collections.Generic.List[object]
        $token = $null
        do {
            $xml = Invoke-ListObjectsV2 $token
            foreach ($item in @($xml.ListBucketResult.Contents)) {
                if ($null -eq $item) { continue }
                $objects.Add([pscustomobject]@{
                    key          = "$($item.Key)"
                    size         = [long]$item.Size
                    etag         = ("$($item.ETag)" -replace '"', '')
                    lastModified = "$($item.LastModified)"
                }) | Out-Null
            }
            $token = "$($xml.ListBucketResult.NextContinuationToken)"
        } while ("$($xml.ListBucketResult.IsTruncated)" -eq 'true')

        $totalBytes = ($objects | Measure-Object -Property size -Sum).Sum
        if (-not $totalBytes) { $totalBytes = 0 }
        $inventory = [ordered]@{
            endpoint  = $MinioEndpoint
            bucket    = $Bucket
            objectCount = $objects.Count
            totalBytes  = $totalBytes
            objects   = $objects.ToArray()
        }
        [System.IO.File]::WriteAllText($manifestPath, ($inventory | ConvertTo-Json -Depth 5), (New-Object System.Text.UTF8Encoding($false)))
        $result.minio = [ordered]@{ status = 'ok'; file = 'minio-objects.json'; objects = $objects.Count; bytes = $totalBytes }
        Write-Step "  MinIO 完成：$($objects.Count) 个对象，$([math]::Round($totalBytes / 1MB, 1)) MB（仅清单）"
    } catch {
        $message = "MinIO 清单失败: $_"
        Write-Step "  $message"
        $result.errors += $message
        $result.minio = [ordered]@{ status = 'failed'; error = "$_" }
    }
}

$manifest = Join-Path $outDir 'manifest.json'
[System.IO.File]::WriteAllText($manifest, ($result | ConvertTo-Json -Depth 6), (New-Object System.Text.UTF8Encoding($false)))

if ($Zip) {
    $archive = "$outDir.zip"
    Compress-Archive -Path (Join-Path $outDir '*') -DestinationPath $archive -Force
    Write-Step "已打包：$archive"
}

Write-Step '=' * 64
if ($result.errors.Count -gt 0) {
    Write-Step "备份完成，但有 $($result.errors.Count) 个失败项："
    foreach ($item in $result.errors) { Write-Step "  - $item" }
    Write-Step "清单：$manifest"
    exit 1
}
Write-Step "备份完成：$outDir"
Write-Step "清单：$manifest"
exit 0
