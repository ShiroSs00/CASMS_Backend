param(
    [string]$HostName = $(if ($env:PGHOST) { $env:PGHOST } else { 'localhost' }),
    [int]$Port = $(if ($env:PGPORT) { [int]$env:PGPORT } else { 5432 }),
    [string]$Database = $(if ($env:PGDATABASE) { $env:PGDATABASE } else { 'casms' }),
    [string]$Username = $(if ($env:PGUSER) { $env:PGUSER } else { 'postgres' }),
    [string]$OutputDirectory = $(if ($env:CASMS_BACKUP_DIR) { $env:CASMS_BACKUP_DIR } else { Join-Path $env:LOCALAPPDATA 'CASMS/backups' })
)

$ErrorActionPreference = 'Stop'
$logPath = $null
$partialPath = $null
try {
    if ($Database -notmatch '^[A-Za-z0-9_]+$') { throw 'Database name may contain only letters, digits, and underscores.' }
    if ($Port -lt 1 -or $Port -gt 65535) { throw 'Port must be between 1 and 65535.' }
    if (!$Username -or !$HostName) { throw 'Host and username are required.' }
    foreach ($tool in 'psql', 'pg_dump') {
        if (!(Get-Command ($tool + '.exe') -ErrorAction SilentlyContinue)) {
            if (!(Get-Command $tool -ErrorAction SilentlyContinue)) { throw "Required PostgreSQL client not found: $tool" }
        }
    }
    $psql = (Get-Command psql -ErrorAction Stop).Source
    $pgDump = (Get-Command pg_dump -ErrorAction Stop).Source
    $dumpVersion = (& $pgDump --version | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or $dumpVersion -notmatch '([0-9]+)\.') { throw 'Cannot read pg_dump client version.' }
    $dumpMajor = [int]$Matches[1]

    $connectionArgs = @('-h', $HostName, '-p', "$Port", '-U', $Username)
    $migrationQuery = "SELECT current_setting('server_version'), (SELECT count(*) FROM public.flyway_schema_history WHERE success), COALESCE((SELECT version FROM public.flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1), ''), (SELECT count(*) FROM public.flyway_schema_history WHERE NOT success)"
    $migrationState = (& $psql @connectionArgs -d $Database -X -A -t -v ON_ERROR_STOP=1 -c $migrationQuery | Out-String).Trim()
    if ($LASTEXITCODE -ne 0) { throw 'Could not query PostgreSQL/Flyway metadata. Confirm access and migration history.' }
    $parts = $migrationState -split '\|', 4
    if ($parts.Count -ne 4) { throw 'Unexpected PostgreSQL/Flyway metadata response.' }
    $serverVersion = $parts[0]
    if ($serverVersion -notmatch '^([0-9]+)\.') { throw 'Cannot parse PostgreSQL server version.' }
    $serverMajor = [int]$Matches[1]
    if ($dumpMajor -lt $serverMajor) { throw "pg_dump $dumpMajor is older than PostgreSQL server major $serverMajor." }
    if ([int]$parts[3] -ne 0) { throw 'Flyway history has failed migrations; backup refused for this inconsistent schema state.' }

    [void](New-Item -ItemType Directory -Path $OutputDirectory -Force)
    $stamp = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ')
    $baseName = "${Database}_${stamp}"
    $archivePath = Join-Path $OutputDirectory ($baseName + '.dump')
    $partialPath = $archivePath + '.partial'
    $manifestPath = $archivePath + '.manifest.json'
    $checksumPath = $archivePath + '.sha256'
    $logPath = $archivePath + '.log'
    @(
        "Started UTC: $stamp"
        "Host: $HostName"
        "Port: $Port"
        "Database: $Database"
        "PostgreSQL server: $serverVersion"
        "pg_dump client: $dumpVersion"
        "Flyway successful migrations: $($parts[1])"
        "Flyway latest installed version: $($parts[2])"
    ) | Set-Content -LiteralPath $logPath -Encoding UTF8

    $dumpArgs = @('--format=custom', '--no-owner', '--no-acl', '--file', $partialPath) + $connectionArgs + @('--dbname', $Database)
    & $pgDump @dumpArgs
    if ($LASTEXITCODE -ne 0 -or !(Test-Path -LiteralPath $partialPath)) { throw "pg_dump failed. See log: $logPath" }

    Move-Item -LiteralPath $partialPath -Destination $archivePath
    $hash = (Get-FileHash -LiteralPath $archivePath -Algorithm SHA256).Hash.ToLowerInvariant()
    $size = (Get-Item -LiteralPath $archivePath).Length
    @{
        createdAtUtc = [DateTime]::UtcNow.ToString('o')
        sourceHost = $HostName
        sourcePort = $Port
        sourceDatabase = $Database
        postgresServerVersion = $serverVersion
        pgDumpClientVersion = $dumpVersion
        successfulMigrationCount = [int]$parts[1]
        latestAppliedMigration = $parts[2]
        failedMigrationCount = [int]$parts[3]
        archiveFile = [IO.Path]::GetFileName($archivePath)
        archiveBytes = $size
        sha256 = $hash
    } | ConvertTo-Json -Depth 3 | Set-Content -LiteralPath $manifestPath -Encoding UTF8
    "$hash  $([IO.Path]::GetFileName($archivePath))" | Set-Content -LiteralPath $checksumPath -Encoding ASCII
    Add-Content -LiteralPath $logPath -Value "Backup completed. Bytes: $size; SHA-256: $hash"
    Write-Host "Backup complete: $archivePath"
    Write-Host "Manifest: $manifestPath"
    Write-Host "SHA-256: $hash"
} catch {
    if ($logPath) { Add-Content -LiteralPath $logPath -Value ("Backup failed: " + $_.Exception.Message) }
    if ($partialPath -and (Test-Path -LiteralPath $partialPath)) { Remove-Item -LiteralPath $partialPath -Force }
    Write-Error $_.Exception.Message
    exit 1
}
