# CASMS Clean Core — Rollback Runbook (LEG-R1 Hardened)

Three strictly separated rollback procedures enforced by [rollback-clean-core.sh](../../../scripts/rollback-clean-core.sh).

## 1. Initial Cutover Rollback (`--mode=initial-cutover`)

**When to use:** First-time cutover from Legacy Backend (`V214`) to Clean Core (`be01a`) fails readiness or acceptance before live Clean Core traffic is opened.

- **Pre-cutover checkpoint automatically captured by AWS CodeDeploy `BeforeInstall` (`scripts/preserve-legacy-checkpoint.sh`) BEFORE `/home/ubuntu/casms` is overwritten (stored outside `/home/ubuntu/casms` at `/var/backups/casms/cutover-checkpoint/legacy-cutover/`):**
  - `${CASMS_CHECKPOINT_DIR}/legacy-cutover/metadata.env` (immutable `LEGACY_IMAGE_ID`, Compose project/service, host port)
  - `${CASMS_CHECKPOINT_DIR}/legacy-cutover/legacy-docker-compose.yml`
  - `${CASMS_CHECKPOINT_DIR}/legacy-cutover/legacy.env` (chmod `600`, pointing to Legacy DB)
  - Immutable Docker tag `casms-backend:legacy-cutover-checkpoint`
- **Command:**
  ```bash
  bash scripts/rollback-clean-core.sh --mode=initial-cutover
  ```
- **Guardrails:**
  - Stops and removes the Clean Core `casms-backend` container.
  - Restores the exact preserved Legacy immutable Image ID using the preserved Legacy Compose file and Legacy `.env`.
  - **NEVER** boots a Legacy image with Clean Core `.env` (fails closed if `legacy.env` or `legacy-docker-compose.yml` is missing).
  - Legacy exists ONLY as a rollback checkpoint, never as a second official runtime.

## 2. Clean Core Application Update Rollback (`--mode=app-update`)

**When to use:** A subsequent Clean Core (`be01a`) release fails after successful initial cutover.

- **Checkpoint:** `${CASMS_CHECKPOINT_DIR}/last-clean-core-image-id.txt` (immutable `sha256:...` Image ID captured only when the previous container was `running` and distinct from the new image) + tag `casms-backend:rollback`.
- **Command:**
  ```bash
  bash scripts/rollback-clean-core.sh --mode=app-update
  ```
- **Guardrails:**
  - Verifies previous immutable Image ID exists and carries Clean Core provenance (`module=be01a`).
  - Recreates ONLY `casms-backend` (`--no-deps --no-build --force-recreate`) with Clean Core `.env`.
  - Does **NOT** touch, reset, or overwrite the PostgreSQL 17 Clean Core database.
  - Verifies Spring Boot boot (`Started CoreIamApplication`) and `/api/public/cruises` readiness.

## 3. Guarded Database Backup / Restore Recovery (`--mode=db-recovery`)

**When to use:** Catastrophic database corruption requiring offline dump recovery.

- **Guardrails:**
  - `scripts/rollback-clean-core.sh --mode=db-recovery` **refuses** to run automatically or overwrite a live database that has accumulated new operational transactions.
  - Operator MUST first take a fresh `pg_dump` safety backup of the live DB, provision a **new** empty `casms_be01a_*` database, and explicitly confirm:
    ```bash
    CASMS_DB_RECOVERY_CONFIRMED=YES \
    CASMS_DB_ALLOW_DATA_LOSS=YES \
    COREIAM_DATABASE_NAME=casms_be01a_<new_target> \
    bash scripts/rollback-clean-core.sh --mode=db-recovery \
      --backup-file /path/to/verified.dump \
      --manifest /path/to/manifest.sha256
    ```
- **Git Source Checkpoint:** `pre-legacy-retirement-checkpoint` (`4fbeaf939e64c7925c4d7478e00f7bdb5cee5dd0`).
