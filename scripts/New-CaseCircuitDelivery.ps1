[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$delivery = Join-Path $root 'delivery/CaseCircuit-0.2.0-local'
$required = @(
    'README.md','README.en.md','backend/target/casecircuit-api-0.2.0.jar','frontend/dist/index.html',
    'deploy/windows/casecircuit.mjs','docs/implementation/phase-7-acceptance.md',
    'docs/implementation/windows-native-deployment.md','docs/implementation/deployment-guide.md',
    'docs/implementation/production-configuration.md','docs/implementation/mysql-backup-restore-guide.md',
    'docs/implementation/phase-7-final-security-audit.md','docs/implementation/phase-7-reliability-verification.md',
    'docs/implementation/final-release-checklist.md','docs/implementation/known-limitations.md',
    'docs/implementation/phase-7-developer-notes.md','docs/implementation/current-architecture.md',
    'docs/implementation/user-guide.md','docs/implementation/administrator-guide.md',
    'docs/portfolio/resume-project-cn.md','docs/portfolio/resume-project-en.md',
    'docs/portfolio/project-interview-guide.md','docs/portfolio/source-code-learning-roadmap.md',
    'docs/portfolio/product-demonstration-guide.md','docs/screenshots/notification-dark.png',
    'docs/screenshots/ticket-mobile.png','docs/screenshots/analytics-light.png'
)
$assets = Join-Path $root 'frontend/dist/assets'
$extensions = '.js','.css','.svg','.png','.woff2','.webp'
$assetFiles = @(Get-ChildItem -LiteralPath $assets -File | Where-Object { $_.Extension -in $extensions } |
    ForEach-Object { 'frontend/dist/assets/'+$_.Name })
if (!$assetFiles.Count) { throw 'Build frontend assets first.' }
$optionalTemplates = @(
    '.dockerignore','deploy/Dockerfile','deploy/docker/Dockerfile','deploy/docker-compose.yml',
    'deploy/compose.yml','deploy/compose.yaml','deploy/nginx/default.conf.template','deploy/nginx/nginx.conf.template',
    'deploy/config/my.cnf.example','deploy/config/production.env.example','deploy/config/application-production.yml.example',
    'Dockerfile','compose.yaml','deploy/nginx/casecircuit.conf.template','deploy/config/runtime.env.example',
    'deploy/config/production.env.example','deploy/config/require-secrets.sh',
    'deploy/config/.env.example','deploy/config/application-production.example.yml',
    'deploy/docker/backend-health.sh','deploy/docker/backend.Dockerfile','deploy/docker/frontend.Dockerfile',
    'deploy/docker/compose.yaml','deploy/docker/nginx.conf','.github/workflows/ci.yml'
)
$templates = $optionalTemplates | Where-Object { Test-Path -LiteralPath (Join-Path $root $_) -PathType Leaf }
$inputs = @($required + $assetFiles + $templates | Sort-Object -Unique)
foreach ($file in $inputs) {
    $source = Get-Item -LiteralPath (Join-Path $root $file) -ErrorAction Stop
    if ($source.PSIsContainer -or ($source.Attributes -band [IO.FileAttributes]::ReparsePoint) -or
        !$source.FullName.StartsWith($root + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw "Unsafe build input: $file"
    }
}
if (Test-Path -LiteralPath $delivery) { throw 'A delivery directory already exists. Choose a fresh release directory.' }
New-Item -ItemType Directory -Path $delivery | Out-Null
foreach ($file in $inputs) {
    $destination = Join-Path $delivery $file
    New-Item -ItemType Directory -Path (Split-Path -Parent $destination) -Force | Out-Null
    Copy-Item -LiteralPath (Join-Path $root $file) -Destination $destination
}
$start = @'
# CaseCircuit 本机交付

运行包采用 0.2.0 候选版本。Windows 同源 HTTPS 健康模式可以在本机运行。MySQL 模式由已授权的操作人通过本机安全方式注入项目运行账号及 TLS 配置。

- [Windows 启停](docs/implementation/windows-native-deployment.md)
- [最终验收](docs/implementation/phase-7-acceptance.md)
- [用户指南](docs/implementation/user-guide.md) · [管理员指南](docs/implementation/administrator-guide.md)
- [备份恢复](docs/implementation/mysql-backup-restore-guide.md)
- [源码学习路线](docs/portfolio/source-code-learning-roadmap.md)

项目历史、源码和本机原始回执位于开发工作区。交付目录包含运行产物、文档及配置模板。
'@
Set-Content -LiteralPath (Join-Path $delivery 'START-HERE.md') -Value $start -Encoding utf8NoBOM
$inputs = @($inputs) + 'START-HERE.md'
$manifest = @($inputs | ForEach-Object {
    $digest = Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path $delivery $_)
    [pscustomobject]@{ path = $_; sha256 = $digest.Hash.ToLowerInvariant() }
})
$manifest | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $delivery 'SHA256-manifest.json') -Encoding utf8NoBOM
[pscustomobject]@{ path = $delivery; files = $manifest.Count }
