# CASMS — SSM Update & Post-Merge Online Verification (`02_SSM_UPDATE_AND_ONLINE_VERIFICATION`)

## 1. Release Provenance
- **PR:** `ShiroSs00/CASMS_Backend#164` (`feat/weather-runtime-readonly-audit`)
- **SSM Document:** `infra/aws-ssm/CASMS-FleetReadOnlyAudit.json`
- **Official SHA-256:** `a0301f1110bf561b8cded3f10c01848661444f62cd44c15f4c4218d84af96c3e`
- **Shell Contract Regression:** `scripts/test-fleet-backup-audit.sh` — **28/28 PASS** (12 Fleet/Backup + 17 Weather Verdict, JSON Schema, Coverage & Secret-Leak checks)
- **GitHub Actions CI:** Mandatory PR #164 CI run verified after final push (see PR #164 final summary).

## 2. One-Time AWS Owner SSM Update (After PR #164 Merge)
`CASMS-GitHub-DemoOps-Role` does not hold `ssm:UpdateDocument` / `ssm:UpdateDocumentDefaultVersion`. After PR #164 is merged to `main`, AWS Owner runs:

```bash
# 1. Verify exact SHA-256 matches a0301f1110bf561b8cded3f10c01848661444f62cd44c15f4c4218d84af96c3e
sha256sum infra/aws-ssm/CASMS-FleetReadOnlyAudit.json

# 2. Publish new version of CASMS-FleetReadOnlyAudit
NEW_VER=$(aws ssm update-document \
  --region ap-southeast-1 \
  --name CASMS-FleetReadOnlyAudit \
  --content file://infra/aws-ssm/CASMS-FleetReadOnlyAudit.json \
  --document-version '$LATEST' \
  --query 'DocumentDescription.DocumentVersion' \
  --output text)

# 3. Promote new version to DefaultVersion
aws ssm update-document-default-version \
  --region ap-southeast-1 \
  --name CASMS-FleetReadOnlyAudit \
  --document-version "${NEW_VER}"
```

*(Zero IAM expansion, zero `AWS-RunShellScript`, zero `.env` edit, zero container restart, zero DB change.)*

## 3. Post-Merge Online Verification Sequence
1. Merge PR #164 into `main` after review approval.
2. AWS Owner executes the 3 commands above to promote `CASMS-FleetReadOnlyAudit` DefaultVersion.
3. Dispatch `Fleet Demo Audit & Backup Only` (`mode=audit`, `ref=main`) via GitHub Actions.
4. Inspect `=== CASMS WEATHER RUNTIME VERDICT SUMMARY ===` in the workflow log:
   - Actual `CASMS_WEATHER_MONITOR_ENABLED`, `CASMS_WEATHER_OPEN_METEO_ENABLED`, `CASMS_WEATHER_ALERT_EMAIL_ENABLED`, `CASMS_WEATHER_MONITOR_INTERVAL_MS` (with `SOURCE_DEFAULT_UNSET` vs `RUNTIME_ENV` provenance).
   - `OPEN_METEO_PROBE_SOURCE` (`CONTAINER` vs `HOST_ONLY`) + Marine/Forecast HTTP & JSON payload status.
   - `WEATHER_ELIGIBLE_CRUISES_7D`, `ELIGIBLE_STOPS_7D`, `MISSING_COORDS_STOPS`, `WEATHER_FRESH_AUTO_REFS`, `FRESH_AUTO_AVAIL_REFS`, `MANUAL_REFS`, `STALE_AUTO_REFS`.
   - Final `WEATHER_RUNTIME_STATUS`.
5. Only if PO explicitly approves activation after inspecting the live verdict, proceed with controlled `enable-demo-weather` per `be01a/artifacts/WEATHER-RUNTIME-FINAL/02_CONTROLLED_ACTIVATION_PLAN.md`.

## 4. Items Still Unverified on Live AWS (Honest Scope Boundary)
- Live `casms-backend` container values of `CASMS_WEATHER_*` and whether `casms-backend` container has `curl` installed (`CONTAINER` vs `HOST_ONLY`).
- Live EC2 container egress to `marine-api.open-meteo.com` and `api.open-meteo.com`.
- Live PostgreSQL counts of `ports_missing_coords`, `eligible_cruises_7d`, and `latest_auto_run_at` / `latest_auto_available_at`.
- All of the above remain **`RUNTIME_NOT_VERIFIED`** until Step 3 runs after AWS Owner updates `CASMS-FleetReadOnlyAudit` DefaultVersion.
