param(
    [string]$OutDir = "backups\edge"
)
$ErrorActionPreference = "Stop"
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
Set-Location $RepoRoot

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$ts = Get-Date -Format "yyyyMMdd_HHmmss"
$outFile = Join-Path $OutDir "casms_edge_$ts.dump"
Write-Host "Backing up casms-edge-postgres to $outFile ..."
docker exec casms-edge-postgres sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > $outFile
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Write-Host "Backup complete: $outFile"
