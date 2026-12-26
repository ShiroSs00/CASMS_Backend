# 12 — Reset Baseline Transition Plan (Phase 08)

- **Active Demo Reset Baseline (UNCHANGED):** `CASMS_DATA02_V43_2_1_FINAL.dump` (`SHA-256: 73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`).
- **Transition Status:** **`GATED_POST_LIVE_CUTOVER`** (do NOT replace DATA-02 V43 until all 8 ships are cut over and accepted online).

## Post-Acceptance Transition Procedure

1. Archive `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` to `/var/lib/casms/baselines/archive/` (`0440 root:ubuntu`, keep `DATA02_V43_2_1_RELEASE_MANIFEST.sha256` for recovery).
2. Stop write traffic on demo backend -> export official `CASMS_DATA03_V47_FLEET_STANDARD.dump` (`pg_dump -Fc`, `0440 root:ubuntu`) + SHA-256 manifest `scripts/DATA03_V47_FLEET_STANDARD_MANIFEST.sha256`.
3. Restore `CASMS_DATA03_V47_FLEET_STANDARD.dump` into disposable PG17 and verify:
   - `scripts/verify-clean-core-db.sh --mode=initial --require-version=47` (`107` tables, `8/8` checksums, `197/197` ACL parity, `0` superuser `SECURITY DEFINER`).
   - `strict_standard_provisioning = true`, `2` `STANDARD_APPROVED` models (`BHAYA_SOUL`, `CAPELLA_CRUISE`), `12` canonical cabin types, `49` `APPROVED` cabin profiles, `8` standardized ships (`CURRENT` binding = standard model, `HISTORICAL` binding preserved).
4. Submit dedicated PR updating `scripts/reset-demo-data.sh` and `CASMS-ResetDemoData.json` to target `CASMS_DATA03_V47_FLEET_STANDARD.dump` so future resets never revert the demo environment to legacy models.
