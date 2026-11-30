param(
    [Parameter(Mandatory = $true)][string]$Archive,
    [Parameter(Mandatory = $true)][ValidatePattern('^casms_restore_[A-Za-z0-9_]+$')][string]$TargetDatabase,
    [string]$HostName = $(if ($env:PGHOST) { $env:PGHOST } else { 'localhost' }),
    [int]$Port = $(if ($env:PGPORT) { [int]$env:PGPORT } else { 5432 }),
    [string]$Username = $(if ($env:PGUSER) { $env:PGUSER } else { 'postgres' })
)

$ErrorActionPreference = 'Stop'
$restoreLog = $null
try {
    $archivePath = (Resolve-Path -LiteralPath $Archive -ErrorAction Stop).Path
    $manifestPath = $archivePath + '.manifest.json'
    if (!(Test-Path -LiteralPath $manifestPath)) { throw 'Backup manifest not found beside archive.' }
    $manifest = Get-Content -LiteralPath $manifestPath -Raw -Encoding UTF8 | ConvertFrom-Json
    if ($manifest.sourceDatabase -eq $TargetDatabase) { throw 'Restore target must differ from the source database.' }
    if ($HostName -notin @('localhost', '127.0.0.1')) { throw 'Restore is restricted to a local PostgreSQL instance; remote/production restore is refused.' }
    $actualHash = (Get-FileHash -LiteralPath $archivePath -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actualHash -ne $manifest.sha256) { throw 'Archive SHA-256 does not match its manifest; restore refused.' }

    foreach ($tool in 'psql', 'pg_restore', 'createdb') {
        if (!(Get-Command ($tool + '.exe') -ErrorAction SilentlyContinue)) {
            if (!(Get-Command $tool -ErrorAction SilentlyContinue)) { throw "Required PostgreSQL client not found: $tool" }
        }
    }
    $psql = (Get-Command psql -ErrorAction Stop).Source
    $pgRestore = (Get-Command pg_restore -ErrorAction Stop).Source
    $createDb = (Get-Command createdb -ErrorAction Stop).Source
    $restoreVersion = (& $pgRestore --version | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or $restoreVersion -notmatch '([0-9]+)\.') { throw 'Cannot read pg_restore client version.' }
    if ([int]$Matches[1] -lt [int]($manifest.postgresServerVersion -split '\.')[0]) {
        throw 'pg_restore major version is older than the PostgreSQL server used to create the archive.'
    }
    if ($Port -lt 1 -or $Port -gt 65535) { throw 'Port must be between 1 and 65535.' }

    $connectionArgs = @('-h', $HostName, '-p', "$Port", '-U', $Username)
    $exists = (& $psql @connectionArgs -d postgres -X -A -t -v ON_ERROR_STOP=1 -c "SELECT count(*) FROM pg_database WHERE datname='$TargetDatabase'" | Out-String).Trim()
    if ($LASTEXITCODE -ne 0) { throw 'Could not check whether the restore target already exists.' }
    if ($exists -ne '0') { throw 'Restore target already exists; no database was modified.' }

    $targetVersion = (& $psql @connectionArgs -d postgres -X -A -t -v ON_ERROR_STOP=1 -c "SELECT current_setting('server_version')" | Out-String).Trim()
    if ($LASTEXITCODE -ne 0) { throw 'Could not read target PostgreSQL version.' }
    if ([int]($targetVersion -split '\.')[0] -lt [int]($manifest.postgresServerVersion -split '\.')[0]) {
        throw 'Target PostgreSQL major version is older than the backup source.'
    }

    $restoreLog = Join-Path (Split-Path -Parent $archivePath) ($TargetDatabase + '.restore.log')
    @(
        "Restore started UTC: $([DateTime]::UtcNow.ToString('o'))"
        "Target database: $TargetDatabase"
        "Target PostgreSQL: $targetVersion"
        "Source archive SHA-256: $actualHash"
    ) | Set-Content -LiteralPath $restoreLog -Encoding UTF8

    & $createDb @connectionArgs "--owner=$Username" --encoding=UTF8 --template=template0 $TargetDatabase
    if ($LASTEXITCODE -ne 0) { throw 'Could not create the new restore database.' }
    $restoreArgs = @('--exit-on-error', '--no-owner', '--no-acl', '--dbname', $TargetDatabase, $archivePath)
    & $pgRestore @connectionArgs @restoreArgs
    if ($LASTEXITCODE -ne 0) { throw "pg_restore failed. The new target may be partial; inspect it before removing it. Log: $restoreLog" }

    $migrationQuery = "SELECT (SELECT count(*) FROM public.flyway_schema_history WHERE success), COALESCE((SELECT version FROM public.flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1), ''), (SELECT count(*) FROM public.flyway_schema_history WHERE NOT success)"
    $state = (& $psql @connectionArgs -d $TargetDatabase -X -A -t -v ON_ERROR_STOP=1 -c $migrationQuery | Out-String).Trim()
    if ($LASTEXITCODE -ne 0) { throw 'Restore completed but Flyway history could not be validated.' }
    $parts = $state -split '\|', 3
    if ($parts.Count -ne 3 -or [int]$parts[2] -ne 0) { throw 'Restored Flyway history is incomplete or contains failed migrations.' }
    if ([int]$parts[0] -ne [int]$manifest.successfulMigrationCount -or $parts[1] -ne [string]$manifest.latestAppliedMigration) {
        throw 'Restored Flyway history does not match the backup manifest.'
    }

    Write-Host "Restore verified in new database: $TargetDatabase"
    Write-Host "Target PostgreSQL: $targetVersion"
    Write-Host "Flyway migrations: $($parts[0]); latest: $($parts[1]); failed: $($parts[2])"
    Write-Host "Archive SHA-256: $actualHash"
    Write-Host 'The restore target was not deleted. Remove it manually only after review.'
    Add-Content -LiteralPath $restoreLog -Value "Restore verified UTC: $([DateTime]::UtcNow.ToString('o')); migrations=$($parts[0]); latest=$($parts[1]); failed=$($parts[2])"
} catch {
    if ($restoreLog) { Add-Content -LiteralPath $restoreLog -Value ("Restore failed: " + $_.Exception.Message) }
    Write-Error $_.Exception.Message
    exit 1
}
