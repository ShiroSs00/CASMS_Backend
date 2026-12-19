# DEPLOY-01E — Safe Dump Staging Specification

## 1. Official Baseline Dump Fingerprint

- **Filename:** `CASMS_DATA02_V43_2_1_FINAL.dump`
- **Size:** `15,294,022` bytes
- **SHA-256:** `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`
- **Canonical EC2 Path:** `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump`
- **Manifest Reference:** `be01a/artifacts/DATA-02-FINAL/CASMS_DATA02_V43_2_1_FINAL.dump.sha256`

---

## 2. Hard Security Prohibitions

- **NEVER** commit `CASMS_DATA02_V43_2_1_FINAL.dump` to Git.
- **NEVER** upload the dump to a public GitHub Release, public S3 bucket, or unauthenticated HTTP URL.
- **NEVER** bypass SHA-256 checksum validation in `scripts/restore-clean-core-db.sh` or `scripts/provision-clean-core.sh`.

---

## 3. Approved Staging Methods (AWS Owner)

### Option A — Direct Private Upload to EC2 (Recommended for One-Time Demo Setup)

1. Prepare root-owned immutable baseline directory on EC2 (`54.254.103.81`):
   ```bash
   sudo mkdir -p /var/lib/casms/baselines
   sudo chmod 755 /var/lib/casms/baselines
   ```
2. Transfer `CASMS_DATA02_V43_2_1_FINAL.dump` privately (e.g., via SSM Session Manager / private S3 / operator channel) to `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump`.
3. Lock permissions and verify checksum on EC2:
   ```bash
   sudo chown root:root /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
   sudo chmod 644 /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
   echo "73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d  /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump" | sha256sum -c -
   ```

### Option B — Private S3 Bucket Pull (If Operator Prefers S3 Distribution)

1. Upload `CASMS_DATA02_V43_2_1_FINAL.dump` to a private S3 bucket with Block Public Access enabled and SSE-S3/KMS encryption.
2. Grant the demo EC2 instance profile `s3:GetObject` strictly on `arn:aws:s3:::<PRIVATE_BUCKET>/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump`.
3. Pull once onto EC2 into `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` and run `sha256sum -c` as shown above.

---

## 4. Runtime Verification

Every execution of `CASMS-ProvisionCleanCoreDemo` (`preflight`, `init`, `resume`, `verify`) and `CASMS-ResetDemoData` automatically re-verifies the file existence and exact SHA-256 against the repository release manifest before touching PostgreSQL.
