$ErrorActionPreference = "Stop"
$mvn = "C:\Program Files\JetBrains\IntelliJ IDEA Community Edition 2025.2.2\plugins\maven\lib\maven3\bin\mvn.cmd"
if (-not (Test-Path $mvn)) {
    $mvn = "mvn"
}
Write-Host "Starting Campus Activity System on http://localhost:8080 ..." -ForegroundColor Cyan
& $mvn spring-boot:run
