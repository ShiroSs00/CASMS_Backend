# DEPLOY-01E — Safe Dump Staging Specification

## 1. Official Baseline Dump Fingerprint & Permissions

- **Filename:** `CASMS_DATA02_V43_2_1_FINAL.dump`
- **Size:** `15,294,022` bytes
- **SHA-256:** `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`
- **Canonical Directory:** `/var/lib/casms/baselines` — Owner `root:ubuntu`, Mode **`0750`** (no world read/execute)
- **Canonical File Path:** `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` — Owner `root:ubuntu`, Mode **`0440`** (read-only for `root` and `ubuntu` group; **zero public/world read**)
- **Manifest Reference:** `be01a/artifacts/DATA-02-FINAL/CASMS_DATA02_V43_2_1_FINAL.dump.sha256`

---

## 2. Hard Security Prohibitions

- **NEVER** commit `CASMS_DATA02_V43_2_1_FINAL.dump` to Git.
- **NEVER** upload the dump to a public GitHub Release, public S3 bucket, or unauthenticated HTTP URL.
- **NEVER** set `0755`/`0644` (world-readable) permissions on the baseline directory or dump file. Both `CASMS-ProvisionCleanCoreDemo` and `CASMS-ResetDemoData` fail closed if permissions are not `0750` (dir) and `0440` (file).
- **NEVER** bypass SHA-256 checksum validation in `scripts/restore-clean-core-db.sh` or `scripts/provision-clean-core.sh`.

---

## 3. Approved Staging Commands (AWS Owner on Demo EC2 `54.254.103.81`)

### Option A — Direct Private Transfer to EC2

```bash
sudo mkdir -p /var/lib/casms/baselines
sudo chown root:ubuntu /var/lib/casms/baselines
sudo chmod 0750 /var/lib/casms/baselines

# Copy CASMS_DATA02_V43_2_1_FINAL.dump privately into /var/lib/casms/baselines/
sudo chown root:ubuntu /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
sudo chmod 0440 /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump

# Verify exact SHA-256 and permissions
echo "73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d  /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump" | sha256sum -c -
stat -c '%a %U:%G %n' /var/lib/casms/baselines /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
# Expected output:
# 750 root:ubuntu /var/lib/casms/baselines
# 440 root:ubuntu /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
```

### Option B — Private S3 Bucket Pull

1. Upload `CASMS_DATA02_V43_2_1_FINAL.dump` to a private S3 bucket (Block Public Access ON, SSE-S3/KMS ON).
2. Grant the demo EC2 instance profile `s3:GetObject` strictly on `arn:aws:s3:::<PRIVATE_BUCKET>/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump`.
3. Pull onto EC2 into `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` and apply the exact `chown`/`chmod 0750`/`chmod 0440` and `sha256sum -c` commands above.
