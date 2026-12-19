# DEPLOY-01E — Custom AWS SSM Document Configuration

To eliminate arbitrary remote command execution (`AWS-RunShellScript`), all EC2 operations triggered by GitHub Actions are bound to three schema-2.2 Custom SSM Command Documents stored under `infra/aws-ssm/`.

---

## 1. Document Inventory

| SSM Document Name | Template File | Allowed Script on EC2 | Mutating? | Used By Workflow |
|---|---|---|---|---|
| `CASMS-ProvisionCleanCoreDemo` | `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json` | `/home/ubuntu/casms/scripts/provision-clean-core.sh` | Only when `mode` in `{init, resume}` + exact confirmation | `provision-clean-core-demo.yml` |
| `CASMS-VerifyCleanCoreOnline` | `infra/aws-ssm/CASMS-VerifyCleanCoreOnline.json` | `/home/ubuntu/casms/scripts/provision-clean-core.sh --mode=verify` + localhost curl checks | **No (Strictly Read-Only)** | `verify-clean-core-online.yml` |
| `CASMS-ResetDemoData` | `infra/aws-ssm/CASMS-ResetDemoData.json` | `/home/ubuntu/casms/scripts/reset-demo-data.sh` | Yes (requires `RESET_DEMO_DATA`) | `reset-demo-data.yml` |

---

## 2. Parameter Constraints & Input Sanitization

### `CASMS-ProvisionCleanCoreDemo`
- `mode`: `allowedValues = ["preflight", "init", "resume", "verify"]` (default: `preflight`).
- `confirmation`: `allowedValues = ["", "PROVISION_CLEAN_CORE_DEMO"]` (default: `""`).
- `dumpPath`: `allowedPattern = "^/var/lib/casms/baselines/[A-Za-z0-9._-]+\\.dump$"` (default: `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump`).
- `dbName`: `allowedPattern = "^(|casms_core_demo(_[a-z0-9_]+)?)$"` (default: `""`).
- Hardcoded on-host invariants:
  - `CASMS_APP_DIR=/home/ubuntu/casms`
  - `CASMS_PROVISION_TARGET_ENV=demo`
  - Refuses `init`/`resume` unless `confirmation == PROVISION_CLEAN_CORE_DEMO`.

### `CASMS-VerifyCleanCoreOnline`
- `dumpPath`: `allowedPattern = "^/var/lib/casms/baselines/[A-Za-z0-9._-]+\\.dump$"`.
- Executes strictly read-only verification (`provision-clean-core.sh --mode=verify`) plus localhost HTTP status checks against `127.0.0.1:8080/api/public/cruises` (`200`) and `/api/auth/me` (`401`).

### `CASMS-ResetDemoData`
- `confirmation`: `allowedValues = ["RESET_DEMO_DATA"]`.
- `dumpPath`: `allowedPattern = "^/var/lib/casms/baselines/[A-Za-z0-9._-]+\\.dump$"`.
- Hardcoded `CASMS_RESET_TARGET_ENV=demo` and `CASMS_APP_DIR=/home/ubuntu/casms`.

---

## 3. AWS CLI Registration Commands (For AWS Owner)

```bash
aws ssm create-document \
  --region ap-southeast-1 \
  --name CASMS-ProvisionCleanCoreDemo \
  --document-type Command \
  --document-format JSON \
  --content file://infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json

aws ssm create-document \
  --region ap-southeast-1 \
  --name CASMS-VerifyCleanCoreOnline \
  --document-type Command \
  --document-format JSON \
  --content file://infra/aws-ssm/CASMS-VerifyCleanCoreOnline.json

aws ssm create-document \
  --region ap-southeast-1 \
  --name CASMS-ResetDemoData \
  --document-type Command \
  --document-format JSON \
  --content file://infra/aws-ssm/CASMS-ResetDemoData.json
```

To update an existing document version later, use `aws ssm update-document --document-version '$LATEST'` followed by `aws ssm update-document-default-version`.
