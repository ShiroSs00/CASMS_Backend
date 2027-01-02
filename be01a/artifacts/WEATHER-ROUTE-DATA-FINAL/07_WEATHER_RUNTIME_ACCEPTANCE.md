# 07 — Weather Runtime Acceptance

- **Weather Online Runtime Status:** **`RUNTIME_NOT_VERIFIED`** (PR #167 has not yet been merged or deployed to AWS).
- **Fixed-Clock Offline Proof (already verified in PR #167 CI Run `53302985858`):**
  - Clock `2027-01-02 19:00 +07:00` → `2027-01-09` slots `00:00, 12:00, 13:00, 14:00, 15:00` resolved `AVAILABLE / FULL` with `past_days=1&forecast_days=8&timezone=Asia%2FHo_Chi_Minh` using 1 HTTP call per source.
  - `WeatherMonitoringFinalUnitTest` (9/9 PASS) + `PostgresSc01AndDbFinalTest` (4/4 PASS).
- **Post-Deploy Live Acceptance Plan (after PO approves merge & deploy):**
  - Inspect `OV-2701-0211`..`OV-2701-0214` (if still within active horizon) or current eligible cruises, run authorized OPS sweep, verify `values_json->>'coverageState'` (`FULL` vs `PARTIAL`), verify false `forecast_days=7` gaps naturally resolve, and verify automatic `SYSTEM_JOB` (`triggered_by_actor_id IS NULL`) scheduler tick after 1 interval.
