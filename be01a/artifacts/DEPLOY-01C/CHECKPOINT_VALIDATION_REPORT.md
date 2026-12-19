# CASMS — Checkpoint Validation Report

- **Storage Location:** `/var/backups/casms/cutover-checkpoint/legacy-cutover/` (`chmod 700` dir, `chmod 600` files, strictly outside `/home/ubuntu/casms`).
- **Validated Fields:** `LEGACY_IMAGE_ID` (immutable `sha256:...`), `LEGACY_COMPOSE_SHA256`, `LEGACY_ENV_SHA256`, `CHECKPOINT_STAGE=BeforeInstall`, non-Clean-Core markers (`!COREIAM_DATABASE_NAME` / `!casms_be01a_`).
- **Empirical Verification:**
  - **T11 (Reuse):** After overwriting `/home/ubuntu/casms/docker-compose.yml` with Clean Core Compose, re-running `scripts/preserve-legacy-checkpoint.sh` verified both SHA-256 hashes and reused the intact checkpoint (`exit 0`).
  - **T12 (Tamper Rejection):** Appending `# tampered` to `legacy-docker-compose.yml` caused `preserve-legacy-checkpoint.sh` to abort immediately (`tampered or contaminated`, `exit 1`).
  - **T13 (Missing Checkpoint Block):** Running `deploy.sh` without `BeforeInstall` after Compose overwrite aborted (`Missing authentic Legacy Compose checkpoint`, `exit 1`) leaving the Legacy container running untouched.
