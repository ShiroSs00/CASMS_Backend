# Approved Dump Stage Transfer Procedure (`HF03-PRE-03`)

## Target Artifact
- **Filename:** `CASMS_DATA03_V47_HF03_FINAL.dump`
- **Size:** `60,486,333` bytes
- **Official SHA-256:** `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`
- **Release Manifest in Git:** `scripts/DATA03_V47_HF03_RELEASE_MANIFEST.sha256`
- **NEVER commit the `.dump` file or private test account passwords to Git.**

## Destination on EC2 (`i-06e21e7a9772eabe5`, `ap-southeast-1`)
- **Directory:** `/var/lib/casms/baselines` (owner `root:ubuntu`, mode `0750`)
- **Target Path:** `/var/lib/casms/baselines/CASMS_DATA03_V47_HF03_FINAL.dump` (owner `root:ubuntu`, mode `0440`)
- **Preserve Existing DATA-02 Dump:** Do NOT delete `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` (retain strictly as legacy rollback fallback until post-cutover sign-off).

## Verification Commands (Run on EC2 by AWS Owner)
```bash
sudo install -d -o root -g ubuntu -m 0750 /var/lib/casms/baselines
sudo install -o root -g ubuntu -m 0440 /tmp/CASMS_DATA03_V47_HF03_FINAL.dump /var/lib/casms/baselines/CASMS_DATA03_V47_HF03_FINAL.dump
rm -f /tmp/CASMS_DATA03_V47_HF03_FINAL.dump
stat -c '%U:%G %a %s %n' /var/lib/casms/baselines /var/lib/casms/baselines/CASMS_DATA03_V47_HF03_FINAL.dump
sudo -u ubuntu sha256sum /var/lib/casms/baselines/CASMS_DATA03_V47_HF03_FINAL.dump
```
Expected output:
- `/var/lib/casms/baselines`: `root:ubuntu 750`
- `/var/lib/casms/baselines/CASMS_DATA03_V47_HF03_FINAL.dump`: `root:ubuntu 440 60486333`
- SHA-256: `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`
