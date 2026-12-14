param([ValidateSet(4, 5)][int]$Week = 4)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$stage = Join-Path $projectRoot ".artifacts/linli-week$Week-validation"
$deployedJar = Join-Path $projectRoot ".artifacts/linli-week$Week-deploy/app.jar"
if (-not (Test-Path -LiteralPath $deployedJar)) { throw "先生成第 $Week 周部署包，再打包匹配版本的验收脚本。" }
New-Item -ItemType Directory -Path $stage -Force | Out-Null
$files = [ordered]@{
    'verify_week3.py' = 'scripts/week3-validation/verify_week3.py'
    'verify_mysql.py' = 'scripts/week3-validation/verify_mysql.py'
    'verify_week4.py' = 'scripts/week4-validation/verify_week4.py'
    'ws_client.py' = 'scripts/week4-validation/ws_client.py'
    'README.txt' = "scripts/week$Week-validation/README.txt"
}
$files["verify_mysql_week$Week.py"] = "scripts/week$Week-validation/verify_mysql_week$Week.py"
if ($Week -eq 5) {
    $files['verify_week5.py'] = 'scripts/week5-validation/verify_week5.py'
}
foreach ($name in $files.Keys) {
    Copy-Item -LiteralPath (Join-Path $projectRoot $files[$name]) -Destination (Join-Path $stage $name) -Force
}
$expectedHash = (Get-FileHash -LiteralPath $deployedJar -Algorithm SHA256).Hash.ToLowerInvariant()
[IO.File]::WriteAllText((Join-Path $stage 'expected-jar-sha256.txt'), $expectedHash + "`n", [Text.UTF8Encoding]::new($false))
$names = @($files.Keys) + 'expected-jar-sha256.txt'
$manifest = foreach ($name in $names) {
    $hash = (Get-FileHash -LiteralPath (Join-Path $stage $name) -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $name"
}
[IO.File]::WriteAllText((Join-Path $stage 'SHA256SUMS'), ($manifest -join "`n") + "`n", [Text.UTF8Encoding]::new($false))
$archiveFiles = @($names + 'SHA256SUMS') | ForEach-Object { Join-Path $stage $_ }
$archive = Join-Path $projectRoot ".artifacts/linli-week$Week-validation.zip"
Compress-Archive -LiteralPath $archiveFiles -DestinationPath $archive -Force
Write-Host "第 $Week 周验收包：$archive"
Write-Host "对应已打包 JAR SHA256：$expectedHash"
