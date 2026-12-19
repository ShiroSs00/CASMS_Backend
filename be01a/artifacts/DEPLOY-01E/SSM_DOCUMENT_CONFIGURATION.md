# DEPLOY-01E — Custom AWS SSM Document Configuration

All EC2 operations triggered by GitHub Actions are bound to three schema-2.2 Custom SSM Command Documents under `infra/aws-ssm/`. Generic `AWS-RunShellScript` is strictly forbidden in both workflow validation and IAM policies.

---

## 1. Document Inventory & Security Controls

| SSM Document Name | Template File | Execution Timeout | Allowed Host Script(s) | Mutating? |
|---|---|---|---|---|
| `CASMS-ProvisionCleanCoreDemo` | `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json` | `1200s` | `preserve-legacy-checkpoint.sh`, `provision-clean-core.sh`, `deploy.sh` | Only when `Mode` in `{init, resume}` |
| `CASMS-VerifyCleanCoreOnline` | `infra/aws-ssm/CASMS-VerifyCleanCoreOnline.json` | `300s` | `provision-clean-core.sh --mode=verify`, `docker ps`, `BUILD_PROVENANCE.txt`, loopback curl | **No (Strictly Read-Only)** |
| `CASMS-ResetDemoData` | `infra/aws-ssm/CASMS-ResetDemoData.json` | `1200s` | `reset-demo-data.sh` | Yes |

### Hardened Shell & Sanitization Guarantees (All 3 Documents)
1. **Explicit Bash Execution:** Every document begins with:
   ```bash
   #!/usr/bin/env bash
   if [ -z "${BASH_VERSION:-}" ]; then exec /usr/bin/env bash "$0" "$@"; fi
   set -euo pipefail
   ```
   This guarantees Bash (`pipefail`, strict error handling) even if SSM Agent invokes the temp script via `/bin/sh` (`dash`) on Ubuntu.
2. **Zero Parameter Injection:**
   - `CASMS-ProvisionCleanCoreDemo` accepts ONLY `Mode` (`allowedValues: ["preflight", "init", "resume", "verify"]`).
   - `CASMS-VerifyCleanCoreOnline` and `CASMS-ResetDemoData` accept **zero** parameters (`parameters: {}`), and contain **zero** `{{...}}` template tokens.
3. **Dump Permission Enforcement:** Both `CASMS-ProvisionCleanCoreDemo` and `CASMS-ResetDemoData` verify `/var/lib/casms/baselines` is `0750` and `CASMS_DATA02_V43_2_1_FINAL.dump` is `0440` before running.
4. **Sanitized Output:** None of the documents `cat`, `printenv`, or echo `.env`, DB passwords, JWT secrets, or signing keys.
5. **Pre-Execution Bundle Check:** Documents verify `/home/ubuntu/casms/scripts/*.sh` exist before execution and fail closed with a clear message if the latest bundle has not been synced.
