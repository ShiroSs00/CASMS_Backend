# FLEET-STANDARD-01.2 — Reset Baseline Transition Plan (FS-R16)

## 1. Current Baseline (Preserved Unchanged Until Approved Live Cutover)

- **Active Demo Reset Baseline:** `CASMS_DATA02_V43_2_1_FINAL.dump`
- **SHA-256:** `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`
- **Schema:** Flyway `B40 + V41..V43` (`102` tables, `186/186` ACL parity, `170,571` pristine rows pre-boot).
- **Important:** Do **NOT** generate a new baseline dump from an unapproved or unverified database.

## 2. Post-Cutover Baseline Transition Procedure (Only After PO Approval & Verified 8-Ship Cutover)

Once all prerequisites are satisfied (PR #139 merged, deployed to demo EC2, PO occupancy & area mapping approved, 2 standard models imported & promoted to `STANDARD_APPROVED`, `strict_standard_provisioning = true` enabled, and all 8 ships cleanly cut over & verified):

1. **Archive Previous Baseline (Never Overwrite):**
   - Move/copy `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` to `/var/lib/casms/baselines/archive/CASMS_DATA02_V43_2_1_FINAL.dump` (permissions `0440 root:ubuntu`, preserve `DATA02_V43_2_1_RELEASE_MANIFEST.sha256`).
2. **Capture New Standardized Baseline Dump:**
   - Pause write traffic / stop `casms-backend` cleanly so no scheduler mutations occur mid-dump.
   - Run `pg_dump -Fc --no-owner --no-privileges`? **NO** — keep exact ownership & ACLs using the official `pg_dump -Fc` invocation from `scripts/reset-demo-data.sh` into `/var/lib/casms/baselines/CASMS_DATA03_V47_FLEET_STANDARD.dump` (`0440 root:ubuntu`).
3. **Generate Official SHA-256 Release Manifest:**
   - Compute `sha256sum` and commit `scripts/DATA03_V47_FLEET_STANDARD_MANIFEST.sha256` via PR.
4. **Verify Restore & Exact V47 ACL Parity on Disposable PG17:**
   - Restore `CASMS_DATA03_V47_FLEET_STANDARD.dump` into a fresh empty disposable PG17 database (`casms_be01a_verify_v47`).
   - Run `bash scripts/verify-clean-core-db.sh --mode=initial --require-version=47 <container>`:
     - Confirm `107` tables, exact `B40 + V41..V47` checksums, `197/197` ACL parity, `0` superuser `SECURITY DEFINER`, `2` `STANDARD_APPROVED` models (`BHAYA_SOUL`, `CAPELLA_CRUISE`), `49` `APPROVED` cabin profiles, `12` canonical cabin types, and `8` standardized ships with preserved historical bindings/cruises.
5. **Update `Reset Demo Data` Workflow & `scripts/reset-demo-data.sh` (Gated PR):**
   - Point `CASMS_BASELINE_DUMP_PATH` and `MANIFEST_FILE` to `CASMS_DATA03_V47_FLEET_STANDARD.dump` + `DATA03_V47_FLEET_STANDARD_MANIFEST.sha256`.
   - Update pre-boot static verification in `reset-demo-data.sh` to check `107` tables, `verify-clean-core-db.sh --require-version=47`, and presence of both standard models + 49 profiles + 12 cabin types + 8 standardized ships.
   - Re-verify end-to-end reset on disposable PG17 before enabling on demo EC2.
