# Live AWS Verification & Backup Evidence (`RELEASE-02B`)

## Read-Only AWS Verification (2026-12-23 ICT)
- **`Verify Clean Core Online` (`include_ssm_check=true`):** Run `51168909185` (Job `158033353039`, 25s) — **PASS**
- **`Diagnose AWS Deployment`:** Run `51168917797` (Job `158033376724`, 52s) — **PASS**
- **EC2 Host:** `i-06e21e7a9772eabe5` (`ap-southeast-1`), `disk 6591MB free`, `memory 908MB total / 314MB avail`.
- **Last Successful CodeDeploy:** `Deployment=d-UGUW1VNYM`, `Status=Succeeded` (all 7 lifecycle hooks Succeeded).
- **Running Backend:** `casms-backend` (`1e37ae751988`), `module=be01a`, `source_digest=4088909066e440b9c2c18e073def5934e8ddba90d353df8157659699f30cffdd`.
- **Running DB (`casms-db`):** `casms_be01a_demo`, PostgreSQL `17.12` (`170012`), 102 tables, Flyway `B40+V41..V43` (4/4), ACL `186/186`, live snapshot counts at audit: `users=4904, cruises=241, bookings=3029, inspections=241` (dynamic; not a fixed invariant).
- **Public/Loopback API:** `LOCAL_PUBLIC_CRUISES=200`, `LOCAL_AUTH_ME=401`, HTTPS `https://fcraft.io.vn` PASS.

## Live Backup Gate: `DB_V44_BACKUP_PASS = ACCESS_REQUIRED`
- Existing GitHub OIDC/SSM roles do NOT authorize executing `pg_dump` on EC2. Per strict security guardrails, we did NOT modify IAM/SSM roles and did NOT trigger `Sync main to AWS CodeCommit`.
- **Single Action Required from AWS Owner (run during coordinated maintenance window):**
```bash
sudo bash <<'CASMS_BACKUP'
set -euo pipefail
umask 077
docker inspect casms-db >/dev/null
docker exec casms-db psql -U postgres -d casms_be01a_demo -Atc 'SELECT current_database()'
test "$(docker exec casms-db psql -U postgres -d casms_be01a_demo -Atc 'SELECT current_database()')" = casms_be01a_demo
d="/var/backups/casms/pre-v44-$(date -u +%Y%m%dT%H%M%SZ)"
install -d -m 0700 -o root -g root "$d"
df -h "$d"
f="$d/casms_be01a_demo_pre_v44.dump"
docker exec casms-db pg_dump -U postgres -d casms_be01a_demo -Fc > "$f"
test -s "$f"
docker exec -i casms-db pg_restore --list < "$f" > "$d/restore.toc"
test -s "$d/restore.toc"
(cd "$d"; sha256sum "$(basename "$f")" > SHA256SUMS.txt; sha256sum -c SHA256SUMS.txt)
stat -c 'backup_bytes=%s' "$f"
printf 'backup_path=%s\n' "$f"
CASMS_BACKUP
```
- AWS Owner returns ONLY: `backup_path`, timestamp, `backup_bytes`, SHA-256, and TOC verification status (never dump contents or `.env`). Note: TOC + SHA-256 proves file integrity only, NOT a full restore drill (`RELEASE-02C`).
