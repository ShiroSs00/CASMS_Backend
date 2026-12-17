param(
    [Parameter(Mandatory=$true)][string]$DumpFile,
    [Parameter(Mandatory=$true)][string]$TargetDb,
    [string]$DockerContainer = "",
    [string]$PgHost = "127.0.0.1",
    [int]$PgPort = 5432,
    [string]$PgUser = "postgres"
)
$ErrorActionPreference = "Stop"

if (-not (Test-Path $DumpFile)) { throw "FAIL: Missing dump file: $DumpFile" }
$base = $DumpFile -replace '\.dump$', ''
$shaFile = "$base.sha256"
$manifestFile = "$base.manifest.json"
if (-not (Test-Path $shaFile)) { throw "FAIL: Missing sha256 file: $shaFile" }
if (-not (Test-Path $manifestFile)) { throw "FAIL: Missing manifest file: $manifestFile" }

$expectedSha = ((Get-Content $shaFile -Raw).Trim() -split '\s+')[0].ToLowerInvariant()
$actualSha = (Get-FileHash -Path $DumpFile -Algorithm SHA256).Hash.ToLowerInvariant()
if ($expectedSha -ne $actualSha) { throw "FAIL: SHA-256 mismatch (expected=$expectedSha, actual=$actualSha)" }

$manifest = Get-Content $manifestFile -Raw | ConvertFrom-Json
if ($manifest.archiveSha256 -ne $actualSha) { throw "FAIL: Manifest archiveSha256 mismatch" }
if ($TargetDb -notmatch '^casms_be01a_[a-z0-9_]{1,48}$') { throw "FAIL: TargetDb must match ^casms_be01a_[a-z0-9_]{1,48}$" }
if ($TargetDb -eq $manifest.sourceDatabase) { throw "FAIL: Refusing to restore into source database ($TargetDb)" }

function Invoke-Psql($db, $sql) {
    if ($DockerContainer) {
        $res = & docker exec $DockerContainer psql -U $PgUser -d $db -tAc $sql
    } else {
        $res = & psql -h $PgHost -p $PgPort -U $PgUser -d $db -tAc $sql
    }
    if ($LASTEXITCODE -ne 0) { throw "psql failed on $db" }
    return ($res | Out-String).Trim()
}

$pgMajor = [int](Invoke-Psql "postgres" "SELECT current_setting('server_version_num')::int / 10000;")
if ($pgMajor -ne 17) { throw "FAIL: Expected PostgreSQL 17 target, got $pgMajor" }

$rolesOk = Invoke-Psql "postgres" "SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='casms_be01a_ddl') AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname='casms_be01a_runtime');"
if ($rolesOk -ne "t") { throw "FAIL: Required roles casms_be01a_ddl and casms_be01a_runtime missing" }

$dbExists = Invoke-Psql "postgres" "SELECT 1 FROM pg_database WHERE datname='$TargetDb';"
if ($dbExists -eq "1") {
    $objCnt = [int](Invoke-Psql $TargetDb "SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname IN ('public','casms_core') AND c.relkind IN ('r','p','v','m','S');")
    if ($objCnt -ne 0) { throw "FAIL: Refusing to restore into non-empty target database $TargetDb (objects=$objCnt)" }
} else {
    Invoke-Psql "postgres" "CREATE DATABASE $TargetDb OWNER casms_be01a_ddl;" | Out-Null
}

$sw = [System.Diagnostics.Stopwatch]::StartNew()
if ($DockerContainer) {
    $tmpName = [System.IO.Path]::GetFileName($DumpFile)
    & docker cp $DumpFile "${DockerContainer}:/tmp/$tmpName"
    & docker exec $DockerContainer pg_restore -U $PgUser -d $TargetDb --single-transaction --exit-on-error --no-owner --role=casms_be01a_ddl "/tmp/$tmpName"
    $rc = $LASTEXITCODE
    & docker exec $DockerContainer rm -f "/tmp/$tmpName" | Out-Null
    if ($rc -ne 0) { throw "FAIL: pg_restore exited with $rc" }
} else {
    & pg_restore -h $PgHost -p $PgPort -U $PgUser -d $TargetDb --single-transaction --exit-on-error --no-owner --role=casms_be01a_ddl $DumpFile
    if ($LASTEXITCODE -ne 0) { throw "FAIL: pg_restore exited with $LASTEXITCODE" }
}
Invoke-Psql $TargetDb "GRANT SELECT ON public.flyway_schema_history TO casms_be01a_runtime;" | Out-Null
$sw.Stop()
Write-Output "RESTORE_OK|$TargetDb|$($sw.ElapsedMilliseconds)ms"
