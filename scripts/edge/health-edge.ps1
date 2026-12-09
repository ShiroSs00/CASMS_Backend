param(
    [string]$BaseUrl = "http://127.0.0.1:8080/api"
)
$ErrorActionPreference = "Stop"
$resp = Invoke-RestMethod -Uri "$BaseUrl/edge/health" -Method Get -TimeoutSec 5
$resp.data | ConvertTo-Json -Depth 4
