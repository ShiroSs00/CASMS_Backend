param(
    [string]$CruiseId = "",
    [string]$LocalBaseUrl = "http://127.0.0.1:8080/api",
    [string]$EnvFile = ".env.edge"
)
$ErrorActionPreference = "Stop"
$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
Set-Location $RepoRoot

$envMap = @{}
Get-Content $EnvFile | ForEach-Object {
    $line = $_.Trim()
    if ($line -and -not $line.StartsWith("#") -and $line.Contains("=")) {
        $kv = $line.Split("=", 2)
        $envMap[$kv[0].Trim()] = $kv[1].Trim().Trim("'").Trim('"')
    }
}
$headers = @{ "X-Edge-Node-Id" = $envMap["CASMS_EDGE_NODE_ID"]; "X-Edge-Sync-Token" = $envMap["CASMS_EDGE_SYNC_TOKEN"] }
$uri = if ($CruiseId) { "$LocalBaseUrl/edge/sync/status?cruiseId=$CruiseId" } else { "$LocalBaseUrl/edge/sync/status" }
$resp = Invoke-RestMethod -Method Get -Uri $uri -Headers $headers -TimeoutSec 10
$resp.data | ConvertTo-Json -Depth 6
