param(
    [ValidateSet('Deploy', 'Validation', 'All')][string]$Component = 'Deploy',
    [string]$SshUser = 'ubuntu',
    [ValidateSet(4, 5)][int]$Week = 4
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
if ($SshUser -notmatch '^[a-z_][a-z0-9_-]*$') { throw 'SSH 用户名格式不正确。' }
$baseUrlLine = Get-Content -LiteralPath (Join-Path $projectRoot 'android/local.properties') |
    Where-Object { $_ -match '^server\.baseUrl\s*=' } | Select-Object -First 1
if (-not $baseUrlLine) { throw '未找到本机服务器地址配置。' }
$baseUri = [uri](($baseUrlLine -replace '^server\.baseUrl\s*=\s*', '') -replace '\\:', ':')
if ($baseUri.Scheme -notin @('http', 'https') -or -not $baseUri.Host -or $baseUri.UserInfo) { throw '服务器地址格式不正确。' }
$names = switch ($Component) {
    'Deploy' { "linli-week$Week-deploy.zip" }
    'Validation' { "linli-week$Week-validation.zip" }
    'All' { "linli-week$Week-deploy.zip"; "linli-week$Week-validation.zip" }
}
foreach ($name in $names) {
    $archive = Join-Path $projectRoot ".artifacts/$name"
    if (-not (Test-Path -LiteralPath $archive)) { throw "文件不存在：$archive" }
}
foreach ($name in $names) {
    $archive = Join-Path $projectRoot ".artifacts/$name"
    $destination = $SshUser + '@' + $baseUri.Host + ':/tmp/' + $name
    & scp $archive $destination
    if ($LASTEXITCODE -ne 0) { throw '上传失败，请检查 SSH 账号、登录方式与防火墙。' }
    Write-Host "上传完成：/tmp/$name"
}
