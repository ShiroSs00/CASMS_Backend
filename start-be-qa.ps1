param([switch]$Check)

$ErrorActionPreference = 'Stop'
try {
    $repositoryRoot = $PSScriptRoot
    Set-Location -LiteralPath $repositoryRoot

    $config = Join-Path $repositoryRoot '.env.local'
    if (Test-Path -LiteralPath $config) {
        foreach ($line in Get-Content -LiteralPath $config -Encoding UTF8) {
            if ($line -match '^\s*(CASMS_TEST_DB_URL|CASMS_TEST_DB_USERNAME|CASMS_TEST_DB_PASSWORD|CASMS_TEST_SERVER_PORT)\s*=\s*(.*)$') {
                $name = $matches[1]
                $value = $matches[2].Trim()
                if ($value.Length -ge 2 -and (($value.StartsWith('"') -and $value.EndsWith('"')) -or ($value.StartsWith("'") -and $value.EndsWith("'")))) {
                    $value = $value.Substring(1, $value.Length - 2)
                }
                [Environment]::SetEnvironmentVariable($name, $value, 'Process')
            }
        }
    }

    if (!$env:CASMS_TEST_DB_URL -or !$env:CASMS_TEST_DB_USERNAME -or !$env:CASMS_TEST_DB_PASSWORD) {
        throw 'Set CASMS_TEST_DB_URL, CASMS_TEST_DB_USERNAME, and CASMS_TEST_DB_PASSWORD in .env.local. QA never reuses development DB credentials.'
    }
    if (!$env:CASMS_TEST_DB_URL.StartsWith('jdbc:postgresql://')) { throw 'CASMS_TEST_DB_URL must be a PostgreSQL JDBC URL.' }
    $databaseUri = [Uri]$env:CASMS_TEST_DB_URL.Substring(5)
    $databasePort = if ($databaseUri.Port -gt 0) { $databaseUri.Port } else { 5432 }
    if ($databaseUri.Host -notin @('localhost', '127.0.0.1') -or $databasePort -ne 55433 -or $databaseUri.AbsolutePath.Trim('/') -ne 'casms_test') {
        throw 'QA launcher only connects to localhost:55433/casms_test.'
    }
    if ($env:CASMS_TEST_SERVER_PORT -and $env:CASMS_TEST_SERVER_PORT -ne '18080') {
        throw 'CASMS_TEST_SERVER_PORT must be 18080.'
    }

    $java = if ($env:JAVA_HOME -and (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin/java.exe'))) {
        Join-Path $env:JAVA_HOME 'bin/java.exe'
    } else { (Get-Command java.exe -ErrorAction Stop).Source }
    $versionProcess = New-Object Diagnostics.Process
    $versionProcess.StartInfo.FileName = $java
    $versionProcess.StartInfo.Arguments = '-version'
    $versionProcess.StartInfo.UseShellExecute = $false
    $versionProcess.StartInfo.CreateNoWindow = $true
    $versionProcess.StartInfo.RedirectStandardError = $true
    [void]$versionProcess.Start()
    $javaVersion = $versionProcess.StandardError.ReadToEnd()
    $versionProcess.WaitForExit()
    $versionProcess.Dispose()
    if ($javaVersion -notmatch 'version "21\.') { throw 'Backend requires Java 21.' }

    $jar = Join-Path $repositoryRoot 'target/casms-0.0.1-SNAPSHOT.jar'
    if (!(Test-Path -LiteralPath $jar)) { throw 'Backend JAR not found; build before starting QA.' }
    $listener = New-Object Net.Sockets.TcpClient
    try {
        $probe = $listener.BeginConnect('127.0.0.1', 18080, $null, $null)
        $occupied = $probe.AsyncWaitHandle.WaitOne(1000) -and $listener.Connected
    } finally { $listener.Dispose() }
    if ($occupied) { throw 'QA port 18080 is occupied; no other process was stopped.' }

    $socket = New-Object Net.Sockets.TcpClient
    try {
        $connection = $socket.BeginConnect($databaseUri.Host, $databasePort, $null, $null)
        if (!$connection.AsyncWaitHandle.WaitOne(3000)) { throw 'timeout' }
        $socket.EndConnect($connection)
    } catch { throw 'Cannot connect to QA PostgreSQL at localhost:55433.' }
    finally { $socket.Dispose() }

    Write-Host 'Profile: test'
    Write-Host 'Database: localhost:55433/casms_test'
    Write-Host 'Backend QA: http://localhost:18080/api'
    if ($Check) {
        Write-Host 'QA preflight OK; Flyway has not run and the database is unchanged.' -ForegroundColor Green
        exit 0
    }

    Write-Host 'Flyway validates/migrates QA; clean is disabled and Hibernate only validates schema.' -ForegroundColor Cyan
    & $java -jar $jar '--spring.profiles.active=test' '--server.port=18080' '--spring.flyway.locations=classpath:db/migration' '--spring.flyway.validate-on-migrate=true' '--spring.flyway.clean-disabled=true' '--spring.jpa.hibernate.ddl-auto=validate'
    exit $LASTEXITCODE
} catch {
    Write-Host ('Error: ' + $_.Exception.Message) -ForegroundColor Red
    exit 1
}
