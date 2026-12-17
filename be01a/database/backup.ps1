param(
    [Parameter(Mandatory=$true)][string]$SourceDb,
    [Parameter(Mandatory=$true)][string]$OutDir,
    [string]$Environment = "local",
    [string]$DockerContainer = "",
    [string]$PgHost = "127.0.0.1",
    [int]$PgPort = 5432,
    [string]$PgUser = "postgres"
)
$ErrorActionPreference = "Stop"

if ($SourceDb -notmatch '^casms_be01a_[a-z0-9_]{1,48}$') {
    throw "FAIL: SourceDb must match ^casms_be01a_[a-z0-9_]{1,48}$ (got: $SourceDb)"
}
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

function Invoke-Psql($db, $sql) {
    if ($DockerContainer) {
        $res = & docker exec $DockerContainer psql -U $PgUser -d $db -tAc $sql
    } else {
        $res = & psql -h $PgHost -p $PgPort -U $PgUser -d $db -tAc $sql
    }
    if ($LASTEXITCODE -ne 0) { throw "psql failed on $db" }
    return ($res | Out-String).Trim()
}

$pgMajor = [int](Invoke-Psql $SourceDb "SELECT current_setting('server_version_num')::int / 10000;")
if ($pgMajor -ne 17) { throw "FAIL: Expected PostgreSQL 17, got $pgMajor" }

$ts = (Get-Date).ToUniversalTime().ToString("yyyyMMdd_HHmmss")
$createdUtc = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ")
$baseName = "CASMS_CORE_$ts"
$tmpDump = Join-Path $OutDir ".$baseName.dump.tmp"
$finalDump = Join-Path $OutDir "$baseName.dump"
$finalSha = Join-Path $OutDir "$baseName.sha256"
$finalManifest = Join-Path $OutDir "$baseName.manifest.json"

$sw = [System.Diagnostics.Stopwatch]::StartNew()
if ($DockerContainer) {
    & docker exec $DockerContainer pg_dump -U $PgUser -d $SourceDb --format=custom --compress=6 --blobs --no-owner -f "/tmp/$baseName.dump"
    if ($LASTEXITCODE -ne 0) { throw "pg_dump failed" }
    & docker exec $DockerContainer pg_restore --list "/tmp/$baseName.dump" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "pg_restore TOC check failed" }
    & docker cp "${DockerContainer}:/tmp/$baseName.dump" $tmpDump
    & docker exec $DockerContainer rm -f "/tmp/$baseName.dump" | Out-Null
} else {
    & pg_dump -h $PgHost -p $PgPort -U $PgUser -d $SourceDb --format=custom --compress=6 --blobs --no-owner -f $tmpDump
    if ($LASTEXITCODE -ne 0) { throw "pg_dump failed" }
    & pg_restore --list $tmpDump | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "pg_restore TOC check failed" }
}
Move-Item -Force $tmpDump $finalDump
$sw.Stop()

$sha256 = (Get-FileHash -Path $finalDump -Algorithm SHA256).Hash.ToLowerInvariant()
$bytes = (Get-Item $finalDump).Length
"$sha256  $baseName.dump" | Set-Content -Path $finalSha -Encoding ASCII

$pgVer = Invoke-Psql $SourceDb "SHOW server_version;"
$pgDumpVer = if ($DockerContainer) { (& docker exec $DockerContainer pg_dump --version | Select-Object -First 1).Trim() } else { (& pg_dump --version | Select-Object -First 1).Trim() }
$latestVer = Invoke-Psql $SourceDb "SELECT COALESCE(max(version::int)::text, '0') FROM public.flyway_schema_history WHERE success AND version ~ '^[0-9]+$';"
$lineage = Invoke-Psql $SourceDb "SELECT CASE WHEN EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE success AND type='SQL_BASELINE') THEN 'BASELINE' ELSE 'VERSIONED' END;"
$tblCnt = [int](Invoke-Psql $SourceDb "SELECT count(*) FROM information_schema.tables WHERE table_schema='casms_core' AND table_type='BASE TABLE';")
$fwRaw = Invoke-Psql $SourceDb "SELECT COALESCE(string_agg(version||':'||COALESCE(checksum::text,''), ',' ORDER BY installed_rank), '') FROM public.flyway_schema_history WHERE success;"
$schemaRaw = Invoke-Psql $SourceDb "SELECT string_agg(table_name||':'||column_name||':'||udt_name, '|' ORDER BY table_name, ordinal_position) FROM information_schema.columns WHERE table_schema='casms_core';"

$shaObj = [System.Security.Cryptography.SHA256]::Create()
$fwHash = -join ($shaObj.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($fwRaw)) | ForEach-Object { $_.ToString("x2") })
$schemaFp = -join ($shaObj.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($schemaRaw)) | ForEach-Object { $_.ToString("x2") })

$manifest = [ordered]@{
    manifestVersion = "1.0"
    format = "pg_dump-custom"
    sourceDatabase = $SourceDb
    environment = $Environment
    postgresVersion = $pgVer
    pgDumpVersion = $pgDumpVer
    createdAtUtc = $createdUtc
    flywayLineage = $lineage
    latestFlywayVersion = $latestVer
    flywayChecksumHash = $fwHash
    archiveFileName = "$baseName.dump"
    archiveBytes = $bytes
    archiveSha256 = $sha256
    schemaFingerprintSha256 = $schemaFp
    baseTableCount = $tblCnt
    extensions = @("plpgsql")
    nonSecretRecoveryRefs = [ordered]@{
        ddlRole = "casms_be01a_ddl"
        runtimeRole = "casms_be01a_runtime"
        ed25519KeyringNote = "Restore active & retired Ed25519 keys from external secret store; never stored in backup."
        secretStoreNote = "Restore DB passwords, JWT secret, SePay and SMTP credentials separately from secret store."
    }
}
$manifest | ConvertTo-Json -Depth 4 | Set-Content -Path $finalManifest -Encoding UTF8
Write-Output "BACKUP_OK|$finalDump|$bytes|$sha256|$($sw.ElapsedMilliseconds)ms|$lineage"
