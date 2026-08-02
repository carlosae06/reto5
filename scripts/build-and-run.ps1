param(
    [switch]$SkipTests
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$mavenArgs = @('clean', 'package')
if ($SkipTests) { $mavenArgs += '-DskipTests' }

Push-Location $repoRoot
try {
    foreach ($project in @('.', 'notifications-service', 'transfers-service', 'gateway')) {
        Push-Location $project
        try {
            Write-Host "Compilando $project..." -ForegroundColor Cyan
            & mvn @mavenArgs
            if ($LASTEXITCODE -ne 0) { throw "Falló Maven en $project" }
        } finally {
            Pop-Location
        }
    }
    docker-compose -f docker-compose.yml up -d --build
    if ($LASTEXITCODE -ne 0) { throw 'No se pudo levantar Docker Compose' }
    docker-compose -f docker-compose.yml ps
} finally {
    Pop-Location
}
