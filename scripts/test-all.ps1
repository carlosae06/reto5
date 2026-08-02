$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot

Push-Location $repoRoot
try {
    foreach ($project in @('.', 'notifications-service', 'transfers-service', 'gateway')) {
        Push-Location $project
        try {
            Write-Host "Pruebas de $project..." -ForegroundColor Cyan
            & mvn test
            if ($LASTEXITCODE -ne 0) { throw "Fallaron las pruebas en $project" }
        } finally {
            Pop-Location
        }
    }
} finally {
    Pop-Location
}
