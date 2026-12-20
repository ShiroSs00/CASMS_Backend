# P04-R05 — Single Consolidated AWS Owner Action Request (`ACCESS_REQUIRED`)

GitHub Actions OIDC (`CASMS-GitHub-DemoOps-Role`) intentionally does **not** have `codedeploy:*`, `codepipeline:*`, or `AWS-RunShellScript` permissions. Please provide the sanitized read-only outputs below so we can confirm the exact CodeDeploy root cause before modifying `appspec.yml` or deployment scripts.

---

## 1. Read-Only CodePipeline & CodeDeploy Diagnostics (`ap-southeast-1`)
Run in AWS CLI (sanitized — **do NOT include secrets or `.env` values**):

```bash
# 1. Latest CodePipeline executions (replace <PIPELINE_NAME> if different)
aws codepipeline list-pipeline-executions \
  --region ap-southeast-1 \
  --pipeline-name <PIPELINE_NAME> \
  --max-items 5

# 2. Latest CodeDeploy deployments (replace <APP_NAME> and <DG_NAME>)
aws deploy list-deployments \
  --region ap-southeast-1 \
  --application-name <APP_NAME> \
  --deployment-group-name <DG_NAME> \
  --max-items 5

# 3. Inspect the failed deployment ID and any auto-rollback deployment ID
aws deploy get-deployment \
  --region ap-southeast-1 \
  --deployment-id <FAILED_DEPLOYMENT_ID>

aws deploy get-deployment-instance \
  --region ap-southeast-1 \
  --deployment-id <FAILED_DEPLOYMENT_ID> \
  --instance-id i-06e21e7a9772eabe5

# 4. Check deployment group last successful revision & rollback configuration
aws deploy get-deployment-group \
  --region ap-southeast-1 \
  --application-name <APP_NAME> \
  --deployment-group-name <DG_NAME> \
  --query 'deploymentGroupInfo.{lastSuccessfulDeployment:lastSuccessfulDeployment,autoRollbackConfiguration:autoRollbackConfiguration}'
```

## 2. Read-Only EC2 Inspection (`i-06e21e7a9772eabe5`, Zero Secrets)
```bash
# 1. Confirm which docker-compose.yml is currently in /home/ubuntu/casms
head -n 30 /home/ubuntu/casms/docker-compose.yml
sha256sum /home/ubuntu/casms/docker-compose.yml

# 2. Last 120 lines of CodeDeploy agent log (sanitized)
sudo tail -n 120 /var/log/aws/codedeploy-agent/codedeploy-agent.log

# 3. Latest CodeDeploy script output log (sanitized)
sudo ls -lt /opt/codedeploy-agent/deployment-root/*/*/logs/scripts.log | head -n 3
sudo tail -n 120 "$(sudo ls -t /opt/codedeploy-agent/deployment-root/*/*/logs/scripts.log | head -n 1)"

# 4. Confirm running Clean Core container provenance (read-only)
sudo -u ubuntu docker ps --filter name=casms-
sudo -u ubuntu docker exec casms-backend cat /app/BUILD_PROVENANCE.txt
```

## 3. Separate Provider Readiness Checklist (Does NOT Block Online Recovery)
- **Isolated Staging Target (`PAYMENT_TEST_DATABASE_ISOLATED`):** Separate EC2/container + PostgreSQL 17 `casms_be01a_staging` + HTTPS subdomain.
- **SePay Test Mode (`SEPAY_TEST_MODE_CONFIGURED`):** Test Mode bank account & webhook (`Authorization: Apikey <key>`) pointing ONLY to staging `/api/payments/sepay/webhook`.
- **SMTP Staging & SMS/OTP Vendor Decision (`PASSENGER_NOTIFICATION_PROVIDER_VERIFIED`):** Staging SMTP credentials for test recipients + Product Owner approval of SMS/OTP gateway vendor.
