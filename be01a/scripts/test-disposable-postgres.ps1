param([string] $CheckpointPom, [string] $EvidenceDirectory, [string] $SchemaVerificationSql)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$nonce = [Guid]::NewGuid().ToString('N').Substring(0, 12)
$container = "casms-be01a-$nonce"
$names = @('POSTGRES_PASSWORD', 'COREIAM_DATABASE_NAME', 'COREIAM_JDBC_URL',
    'COREIAM_DDL_USER', 'COREIAM_DDL_PASSWORD', 'COREIAM_RUNTIME_USER',
    'COREIAM_RUNTIME_PASSWORD', 'COREIAM_TOKEN_SECRET')
$saved = @{}
foreach ($name in $names) { $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process') }
function Invoke-Checked {
    param([string] $Program, [string[]] $Arguments)
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed with exit $LASTEXITCODE." }
}
$created = $false
try {
    $env:POSTGRES_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    $env:COREIAM_DATABASE_NAME = "casms_be01a_$nonce"
    $env:COREIAM_DDL_USER = 'casms_be01a_ddl'
    $env:COREIAM_RUNTIME_USER = 'casms_be01a_runtime'
    $env:COREIAM_DDL_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    $env:COREIAM_RUNTIME_PASSWORD = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    $env:COREIAM_TOKEN_SECRET = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    $null = Invoke-Checked docker @('run', '--detach', '--rm', '--name', $container, '--publish',
        '127.0.0.1::5432', '--env', 'POSTGRES_PASSWORD', 'postgres:17-alpine')
    $created = $true
    $deadline = (Get-Date).AddSeconds(60)
    do {
        docker exec $container pg_isready -h 127.0.0.1 -U postgres -q
        $ready = $LASTEXITCODE -eq 0
        if (-not $ready) { Start-Sleep -Milliseconds 500 }
    } until ($ready -or (Get-Date) -gt $deadline)
    if (-not $ready) { throw 'Disposable PostgreSQL did not become ready.' }
    $binding = Invoke-Checked docker @('port', $container, '5432/tcp')
    if ($binding -notmatch '^127\.0\.0\.1:(\d+)$') { throw 'Expected a loopback-only Docker binding.' }
    $env:COREIAM_JDBC_URL = "jdbc:postgresql://127.0.0.1:$($Matches[1])/$env:COREIAM_DATABASE_NAME"
    @"
CREATE ROLE $env:COREIAM_DDL_USER LOGIN PASSWORD '$env:COREIAM_DDL_PASSWORD';
CREATE ROLE $env:COREIAM_RUNTIME_USER LOGIN PASSWORD '$env:COREIAM_RUNTIME_PASSWORD';
CREATE DATABASE $env:COREIAM_DATABASE_NAME OWNER $env:COREIAM_DDL_USER;
\connect $env:COREIAM_DATABASE_NAME
REVOKE ALL ON DATABASE $env:COREIAM_DATABASE_NAME FROM PUBLIC;
GRANT CONNECT ON DATABASE $env:COREIAM_DATABASE_NAME TO $env:COREIAM_RUNTIME_USER;
SELECT current_database(), current_setting('server_version');
"@ | docker exec -i $container psql -X -q -v ON_ERROR_STOP=1 -U postgres -d postgres
    if ($LASTEXITCODE -ne 0) { throw 'Disposable database provisioning failed.' }
    if ($CheckpointPom) {
        $checkpoint = (Resolve-Path -LiteralPath $CheckpointPom).Path
        Invoke-Checked mvn @('-B', '-ntp', '-f', $checkpoint, 'test')
    }
    Invoke-Checked mvn @('-B', '-ntp', '-f', "$root/pom.xml", 'verify')
    if ($EvidenceDirectory) {
        $evidence = (New-Item -ItemType Directory -Force $EvidenceDirectory).FullName
        $db = $env:COREIAM_DATABASE_NAME
        Invoke-Checked docker @('exec', $container, 'pg_dump', '-U', 'postgres', '-d', $db,
            '--schema=casms_core', '--schema-only', '--no-owner', '--no-privileges', '--no-comments') |
            Set-Content -LiteralPath (Join-Path $evidence 'BE03_DISPOSABLE_SCHEMA.sql') -Encoding utf8NoBOM
        $columns = @"
COPY (SELECT t.table_name, c.column_name, c.data_type, c.udt_name, c.is_nullable,
 c.column_default, c.character_maximum_length, c.numeric_precision, c.numeric_scale,
 COALESCE((SELECT string_agg(k.constraint_name, '; ' ORDER BY k.constraint_name)
  FROM information_schema.key_column_usage k
  WHERE k.table_schema=c.table_schema AND k.table_name=c.table_name AND k.column_name=c.column_name),'') AS key_constraints
 FROM information_schema.columns c JOIN information_schema.tables t USING (table_catalog,table_schema,table_name)
 WHERE c.table_schema='casms_core' ORDER BY c.table_name,c.ordinal_position) TO STDOUT CSV HEADER
"@
        Invoke-Checked docker @('exec', $container, 'psql', '-X', '-q', '-v', 'ON_ERROR_STOP=1',
            '-U', 'postgres', '-d', $db, '-c', $columns) |
            Set-Content -LiteralPath (Join-Path $evidence 'BE03_DISPOSABLE_COLUMNS.csv') -Encoding utf8NoBOM
    }
    if ($SchemaVerificationSql) {
        $sqlPath = (Resolve-Path -LiteralPath $SchemaVerificationSql).Path
        Get-Content -Raw -LiteralPath $sqlPath |
            docker exec -i $container psql -X -q -v ON_ERROR_STOP=1 -U postgres -d $env:COREIAM_DATABASE_NAME
        if ($LASTEXITCODE -ne 0) { throw 'Disposable schema verification failed.' }
    }
} finally {
    try {
        if ($created) { $null = Invoke-Checked docker @('stop', $container) }
    } finally {
        foreach ($name in $names) { [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process') }
    }
}




