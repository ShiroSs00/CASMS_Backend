# CASMS — AWS Weather Activation Runbook (`01_AWS_ACTIVATION_RUNBOOK`)

> **DO NOT EXECUTE ONLINE BEFORE PR MERGE AND EXPLICIT PO APPROVAL.**

## Step 1 — Merge PR & Verify Post-Merge CI
1. Approve and merge the `WEATHER-ACTIVATE-01` PR into `main`.
2. Confirm post-merge `BE01A Clean Core CI` is **SUCCESS**.

## Step 2 — One-Time AWS Owner Update of `CASMS-ProvisionCleanCoreDemo`
`CASMS-GitHub-DemoOps-Role` does not hold `ssm:UpdateDocument` / `ssm:UpdateDocumentDefaultVersion`. Because `Mode=enable-demo-weather` is self-contained inside `CASMS-ProvisionCleanCoreDemo.json` (D05), **no CodeCommit sync, no Backend V52 rebuild, and no manual file upload to EC2 are needed** — AWS Owner only updates `CASMS-ProvisionCleanCoreDemo`:

```bash
# 1. Fetch main & verify exact LF SHA-256:
#    15704975f073969eaffbb1e908848d380fc553b51388d5fc8a897ff1a04c38da
git fetch origin main && git checkout origin/main -- infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json
sha256sum infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json

# 2. Publish new version
NEW_VER=$(aws ssm update-document \
  --region ap-southeast-1 \
  --name CASMS-ProvisionCleanCoreDemo \
  --content file://infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json \
  --document-version '$LATEST' \
  --query 'DocumentDescription.DocumentVersion' \
  --output text)

# 3. Promote to DefaultVersion
aws ssm update-document-default-version \
  --region ap-southeast-1 \
  --name CASMS-ProvisionCleanCoreDemo \
  --document-version "${NEW_VER}"

# 4. Verify DefaultVersion & Status
aws ssm describe-document \
  --region ap-southeast-1 \
  --name CASMS-ProvisionCleanCoreDemo \
  --query 'Document.{Name:Name,Status:Status,DefaultVersion:DefaultVersion,LatestVersion:LatestVersion,Hash:Hash}'
```

## Step 3 — Execute Controlled Activation via GitHub Actions (After PO Approval)
Dispatch workflow **`Provision Clean Core Demo`** on branch **`main`**:
- `mode`: `enable-demo-weather`
- `confirmation`: `ENABLE_DEMO_WEATHER`
- `maintenance_ack`: `true`
- `reason`: `po-approved-weather-monitoring-activation`

Verify workflow output confirms:
- `SCRIPT_PROVENANCE=SSM_SELF_CONTAINED` (or `EC2_VERIFIED_SCRIPT` if EC2 bundle was later synced)
- `WEATHER_ACTIVATION_STATUS=ENABLED_VERIFIED`
- `weather_monitor=true`, `open_meteo=true`, `alert_email=false`, unchanged `image`, `db`, `flyway=V52`, `sepay`, `notif`
- Public HTTPS `https://fcraft.io.vn/api/public/cruises` -> `HTTP 200`

## Step 4 — Verify Automatic Scheduler & Live Coverage (No Manual Sweep Substitute!)
1. Wait for the first automatic scheduler tick (Spring `@Scheduled(fixedDelayString = "${casms.weather.monitor.interval-ms:10800000}")` triggers shortly after container startup!). Do **NOT** equate a manual `POST /api/ops/weather-monitoring/run` call with automated scheduler proof.
2. Run **`Fleet Demo Audit & Backup Only`** (`ref=main`, `mode=audit`).
3. Verify live telemetry:
   - `CASMS_WEATHER_MONITOR_ENABLED=true (RUNTIME_ENV)`
   - `CASMS_WEATHER_OPEN_METEO_ENABLED=true (RUNTIME_ENV)`
   - `CASMS_WEATHER_ALERT_EMAIL_ENABLED=false (RUNTIME_ENV)`
   - `OPEN_METEO_PROBE_SOURCE=CONTAINER` (`200 VALID_DATA` for both Marine and Forecast)
   - `WEATHER_SCHEDULER_ACTIVE=true` (proven by `SYSTEM_JOB` with `triggered_by_actor_id IS NULL`)
   - `WEATHER_RUNTIME_STATUS=WEATHER_RUNTIME_PASS` (or `NO_ELIGIBLE_CRUISES` if 0 cruises fall in the 7-day horizon at verification time)
   - Record actual `WEATHER_STOP_COVERAGE` (`X/Y`) and `WEATHER_COVERAGE_STATUS` dynamically based on the active 7-day horizon at verification time (never hardcode `4/4`).
