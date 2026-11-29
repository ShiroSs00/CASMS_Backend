"""Run regression tests in a task-owned, disposable local PostgreSQL cluster.

Never connects to casms or the Windows PostgreSQL service. The cluster has no
business data and listens on loopback only. Existing directories are never reused.
"""
import datetime as dt
import json
import os
import pathlib
import socket
import secrets
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
PG = pathlib.Path('C:/Program Files/PostgreSQL/16/bin')
REPORT = ROOT / 'reports/full-happy-path'
PORT = 55475

def run():
    REPORT.mkdir(parents=True, exist_ok=True)
    with socket.socket() as probe:
        if probe.connect_ex(('127.0.0.1', PORT)) == 0:
            raise RuntimeError('Disposable PostgreSQL port is occupied; no existing server was changed')
    cluster = ROOT / 'target' / ('happy-path-pg-' + dt.datetime.now(dt.timezone.utc).strftime('%Y%m%d%H%M%S'))
    if cluster.exists():
        raise RuntimeError('Refusing to reuse an existing cluster directory')
    subprocess.run([str(PG/'initdb.exe'), '-D', str(cluster), '-U', 'postgres', '--auth=trust', '--encoding=UTF8', '--locale=C'], check=True, stdout=subprocess.DEVNULL)
    subprocess.run([str(PG/'pg_ctl.exe'), '-D', str(cluster), '-l', str(REPORT/'postgres-runtime.log'), '-o', f'-h 127.0.0.1 -p {PORT}', '-w', 'start'], check=True, stdout=subprocess.DEVNULL)
    status = 1
    try:
        for name in ['casms75_test', 'casms_sale_terms_test', 'casms_test']:
            subprocess.run([str(PG/'createdb.exe'), '-h', '127.0.0.1', '-p', str(PORT), '-U', 'postgres', name], check=True)
        url = f'jdbc:postgresql://127.0.0.1:{PORT}/casms75_test'
        env = {**os.environ, 'DB_USERNAME': 'postgres', 'DB_PASSWORD': '', 'JWT_SECRET': secrets.token_urlsafe(64),
               'SPRING_DATASOURCE_URL': url, 'SPRING_DATASOURCE_USERNAME': 'postgres', 'SPRING_DATASOURCE_PASSWORD': '',
               'SPRING_FLYWAY_URL': url, 'SPRING_FLYWAY_USER': 'postgres', 'SPRING_FLYWAY_PASSWORD': '',
               'CASMS_TEST_POSTGRES_URL': url, 'CASMS_TEST_POSTGRES_USERNAME': 'postgres', 'CASMS_TEST_POSTGRES_PASSWORD': '',
               'CASMS_SALE_TERMS_POSTGRES_URL': f'jdbc:postgresql://127.0.0.1:{PORT}/casms_sale_terms_test',
               'CASMS_SALE_TERMS_POSTGRES_USER': 'postgres', 'CASMS_SALE_TERMS_POSTGRES_PASSWORD': '',
               'CASMS_PG_ADMIN_URL': f'jdbc:postgresql://127.0.0.1:{PORT}/postgres',
               'CASMS_BOOKING_EMAIL_ENABLED': 'false', 'CASMS_EMPLOYEE_ACTIVATION_EMAIL_ENABLED': 'false',
               'CASMS_STAFF_ASSIGNMENT_EMAIL_ENABLED': 'false', 'SEPAY_ENABLED': 'false'}
        tests = ('GlobalExceptionHandlerTest,JwtAsyncDispatchTest,CorsConfigTest,StaffingWorkflowServiceTest,'
                 'PortOperationTimingTest,SaleTermsInboxPostgresIntegrationTest,ItineraryProgramsPostgresIntegrationTest,'
                 'FlywayMigrationPostgresIntegrationTest')
        # These Flyway scenarios have no opt-in clone dependency and must execute, not skip.
        tests = tests.replace('FlywayMigrationPostgresIntegrationTest',
            'FlywayMigrationPostgresIntegrationTest#freshDatabaseMigratesToLatestAndValidates+freshDatabaseMigratesWithProductionLocations+unknownChecksumDriftStillFailsValidation+upgradesV129WhilePreservingLegacyShipColumns')
        with (REPORT/'postgres-regressions.log').open('w', encoding='utf-8') as log:
            result = subprocess.run(['mvn.cmd', '-q', '-Pjunit', '-Dtest='+tests, 'test'], cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT)
        status = result.returncode
        (REPORT/'postgres-test-run.json').write_text(json.dumps({'port': PORT, 'database': 'casms75_test', 'cluster': str(cluster), 'tests': tests, 'exitCode': status, 'applicationDatabaseTouched': False}, indent=2), encoding='utf-8')
    finally:
        subprocess.run([str(PG/'pg_ctl.exe'), '-D', str(cluster), '-m', 'fast', '-w', 'stop'], check=True, stdout=subprocess.DEVNULL)
    return status

if __name__ == '__main__':
    sys.exit(run())
