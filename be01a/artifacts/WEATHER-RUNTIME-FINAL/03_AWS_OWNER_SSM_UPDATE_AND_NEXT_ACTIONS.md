# CASMS — AWS Owner SSM Update & Next Actions (`03_AWS_OWNER_SSM_UPDATE_AND_NEXT_ACTIONS`)

## 1. Blocker Preventing Live Weather Container Verification Today
- `CASMS-GitHub-DemoOps-Role` (AWS Account `759262713060`, `ap-southeast-1`) is intentionally scoped to `ssm:SendCommand` on approved custom SSM documents only — it does **not** hold `ssm:UpdateDocument` / `ssm:UpdateDocumentDefaultVersion` or `AWS-RunShellScript`.
- The currently deployed version of `CASMS-FleetReadOnlyAudit` on AWS does not yet contain the read-only weather env, Open-Meteo probe, and weather DB provenance block.

## 2. Exact One-Time AWS Owner Command (After PR Merge)
After this PR is merged to `main`, AWS Owner updates only `CASMS-FleetReadOnlyAudit` to the new version and sets it as DefaultVersion:

```bash
# 1. Verify file SHA-256 matches official release:
# Expected: 81557bddd5fc4d325d95ac38a40fdcae59983815d56252a149a1cb05c10a93a2
sha256sum infra/aws-ssm/CASMS-FleetReadOnlyAudit.json

# 2. Update SSM document (creates new version)
NEW_VER=$(aws ssm update-document \
  --region ap-southeast-1 \
  --name CASMS-FleetReadOnlyAudit \
  --content file://infra/aws-ssm/CASMS-FleetReadOnlyAudit.json \
  --document-version '$LATEST' \
  --query 'DocumentDescription.DocumentVersion' \
  --output text)

# 3. Set new version as DefaultVersion
aws ssm update-document-default-version \
  --region ap-southeast-1 \
  --name CASMS-FleetReadOnlyAudit \
  --document-version "${NEW_VER}"
```

*(No IAM policy changes, no `AWS-RunShellScript`, no `.env` edits, no EC2 restart, no DB changes.)*

## 3. Immediate Next Actions Once AWS Owner Confirms DefaultVersion Update
1. Run `Fleet Demo Audit & Backup Only` (`mode=audit`) on `main` via GitHub Actions.
2. Record the actual `CASMS_WEATHER_*` values, `OPEN_METEO_MARINE_HTTP` / `OPEN_METEO_FORECAST_HTTP`, `ports_with_coords` / `ports_missing_coords`, `eligible_cruises_7d`, `SYSTEM_JOB` automated vs manual provenance, and `WEATHER_RUNTIME_STATUS`.
3. If `WEATHER_RUNTIME_STATUS=MONITOR_DISABLED` and PO approves enabling live weather, implement and execute `enable-demo-weather` per `02_CONTROLLED_ACTIVATION_PLAN.md`.
