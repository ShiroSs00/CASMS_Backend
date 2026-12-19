# CASMS — Database Provisioning Runbook

Reuses `scripts/init-clean-core-db.sh`, `scripts/restore-clean-core-db.sh`, and `scripts/verify-clean-core-db.sh` via `scripts/provision-clean-core.sh`.

1. **Preflight (read-only):**
   ```bash
   bash scripts/provision-clean-core.sh --mode=preflight
   ```
2. **Initial Demo Provisioning (explicitly confirmed):**
   ```bash
   CASMS_PROVISION_TARGET_ENV=demo \
   CASMS_PROVISION_CONFIRMATION=PROVISION_CLEAN_CORE_DEMO \
   bash scripts/provision-clean-core.sh --mode=init \
     --db-name=casms_be01a_demo \
     --dump-file=/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
   ```
3. **Resume after Interrupted Provisioning (preserves valid `.env` & existing valid DB):**
   ```bash
   CASMS_PROVISION_TARGET_ENV=demo \
   CASMS_PROVISION_CONFIRMATION=PROVISION_CLEAN_CORE_DEMO \
   bash scripts/provision-clean-core.sh --mode=resume \
     --dump-file=/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
   ```
4. **Verification Only (read-only):**
   ```bash
   bash scripts/provision-clean-core.sh --mode=verify
   ```
- If the target DB is already valid Clean Core, provisioning skips restore and preserves live data (`PRESERVED_EXISTING`).
- If the target DB is partially populated or contaminated, provisioning fails closed without dropping or overwriting it.
