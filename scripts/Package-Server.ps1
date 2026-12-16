param([ValidateSet(2, 3, 4, 5)][int]$Week = 5)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$jarPath = Join-Path $projectRoot 'server/target/app.jar'
if (-not (Test-Path -LiteralPath $jarPath)) {
    throw '没有可部署的 app.jar。先运行 .\scripts\Build-Week1.ps1 -Component Server。'
}
$jar = [IO.Compression.ZipFile]::OpenRead($jarPath)
try {
    if ($jar.Entries.FullName -match '^BOOT-INF/classes/(.*/)?(application-(dev|prod|local)\.(ya?ml|properties)|server\.env|\.env)$') {
        throw 'JAR 包含本地或生产配置。请移除敏感资源并清理构建目录后重新构建。'
    }
} finally {
    $jar.Dispose()
}
$stagePath = Join-Path $projectRoot ".artifacts/linli-week$Week-deploy"
New-Item -ItemType Directory -Path $stagePath -Force | Out-Null
Copy-Item -LiteralPath $jarPath -Destination (Join-Path $stagePath 'app.jar') -Force
Copy-Item -LiteralPath (Join-Path $projectRoot 'server/src/main/resources/application-example.yml') -Destination (Join-Path $stagePath 'application-prod.yml') -Force
foreach ($name in @('deploy.sh', 'linli.service')) {
    Copy-Item -LiteralPath (Join-Path $projectRoot "server/deploy/$name") -Destination (Join-Path $stagePath $name) -Force
}
foreach ($migration in @('002_images.sql', '003_chat_attachments.sql', '004_profile_recovery_orders.sql')) {
    Copy-Item -LiteralPath (Join-Path $projectRoot "docs/migrations/$migration") -Destination (Join-Path $stagePath $migration) -Force
}
$names = @('app.jar', 'application-prod.yml', 'deploy.sh', 'linli.service', '002_images.sql', '003_chat_attachments.sql', '004_profile_recovery_orders.sql')
$manifest = foreach ($name in $names) {
    $hash = (Get-FileHash -LiteralPath (Join-Path $stagePath $name) -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $name"
}
[IO.File]::WriteAllText((Join-Path $stagePath 'SHA256SUMS'), ($manifest -join "`n") + "`n", [Text.UTF8Encoding]::new($false))
$archivePath = Join-Path $projectRoot ".artifacts/linli-week$Week-deploy.zip"
$files = @($names + 'SHA256SUMS') | ForEach-Object { Join-Path $stagePath $_ }
Compress-Archive -LiteralPath $files -DestinationPath $archivePath -Force
Write-Host "部署包已生成：$archivePath"
Write-Host '包内不含数据库密码或 JWT 密钥。部署前依次执行 002_images.sql、003_chat_attachments.sql 与 004_profile_recovery_orders.sql（均可重复执行，不清空数据）。'
