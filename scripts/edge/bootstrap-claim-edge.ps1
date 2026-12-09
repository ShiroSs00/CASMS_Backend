param(
    [Parameter(Mandatory=$true)][string]$CruiseId,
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
$cloudUrl = $envMap["CASMS_CLOUD_BASE_URL"].TrimEnd("/")
$nodeId = $envMap["CASMS_EDGE_NODE_ID"]
$token = $envMap["CASMS_EDGE_SYNC_TOKEN"]
$headers = @{ "X-Edge-Node-Id" = $nodeId; "X-Edge-Sync-Token" = $token }

Write-Host "1. Claiming handover lock on Cloud for cruise $CruiseId (node=$nodeId)..."
$claimBody = @{ cruiseId = $CruiseId; nodeId = $nodeId; confirmReady = $false } | ConvertTo-Json
$claim1 = (Invoke-RestMethod -Method Post -Uri "$cloudUrl/edge/claim" -Headers $headers -ContentType "application/json" -Body $claimBody).data
Write-Host ("   Claimed epoch=" + $claim1.ownershipEpoch + " status=" + $claim1.status)

Write-Host "2. Downloading cruise-scoped bootstrap bundle from Cloud..."
$bundle = (Invoke-RestMethod -Method Get -Uri "$cloudUrl/edge/bootstrap/$CruiseId" -Headers $headers).data
Write-Host ("   Manifest checksum=" + $bundle.manifest.checksum + " watermark=" + $bundle.manifest.snapshotWatermark)

Write-Host "3. Confirming Edge readiness on Cloud (HANDED_OVER -> EDGE_ACTIVE)..."
$confirmBody = @{ cruiseId = $CruiseId; nodeId = $nodeId; expectedEpoch = $claim1.ownershipEpoch; manifestChecksum = $bundle.manifest.checksum; confirmReady = $true } | ConvertTo-Json
$claim2 = (Invoke-RestMethod -Method Post -Uri "$cloudUrl/edge/claim" -Headers $headers -ContentType "application/json" -Body $confirmBody).data
Write-Host ("   Cloud confirmed status=" + $claim2.status + " epoch=" + $claim2.ownershipEpoch)
