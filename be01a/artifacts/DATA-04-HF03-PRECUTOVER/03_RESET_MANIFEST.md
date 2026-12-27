# DATA-04 HF03 Pre-Cutover — Reset Baseline Manifest

- **Active Official Manifest:** `scripts/DATA03_V47_HF03_RELEASE_MANIFEST.sha256`
- **Exact Entry:** `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae  CASMS_DATA03_V47_HF03_FINAL.dump`
- **Expected Pristine Pre-Boot Rows:** `196,105` (`107` tables, `95` populated, `12` empty, `197/197` ACL, `8/8` Flyway `B40+V41..V47`).
- **Non-Active Rollback Fallbacks Retained:** `scripts/DATA02_V43_2_1_RELEASE_MANIFEST.sha256` & `scripts/DATA03_V47_HF02_RELEASE_MANIFEST.sha256` (zero active references in `reset-demo-data.sh`, `restore-clean-core-db.sh`, `provision-clean-core.sh`, or SSM docs).
