param(
    [string]$EnvFile = ".env.edge"
)
$ErrorActionPreference = "Stop"
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
Set-Location $RepoRoot

if (-not (Test-Path $EnvFile)) {
    throw "Missing $EnvFile. Copy .env.edge.example to .env.edge and fill local credentials first."
}

Write-Host "Starting CASMS Edge PostgreSQL and Backend..."
docker compose --env-file $EnvFile -f docker-compose.edge.yml up -d --build
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "Waiting for Edge Backend health at http://127.0.0.1:8080/api/edge/health ..."
for ($i = 0; $i -lt 24; $i++) {
    try {
        $h = Invoke-RestMethod -Uri "http://127.0.0.1:8080/api/edge/health" -TimeoutSec 5
        Write-Host ("Edge Backend UP: mode=" + $h.data.deploymentMode + " nodeId=" + $h.data.nodeId + " syncEnabled=" + $h.data.syncEnabled)
        exit 0
    } catch {
        Start-Sleep -Seconds 5
    }
}
throw "Edge Backend did not become healthy within 120 seconds. Check: docker logs casms-edge-backend"
