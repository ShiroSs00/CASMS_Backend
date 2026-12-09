$ErrorActionPreference = "Stop"
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
Set-Location $RepoRoot
Write-Host "Stopping CASMS Edge Backend and PostgreSQL (preserving persistent volume)..."
docker compose -f docker-compose.edge.yml down
