# Online Deployment Provenance

- **Online API Endpoint:** `https://fcraft.io.vn`
- **Last Verified Deployed Commit:** `5112df06c380e0bd82d2001b7f451c7612d1cee8` (pre-P02, pre-P02-C01, pre-IAM-R01 V44, pre-OPS/Supplier R2)
- **CodeCommit Sync Triggered in R2:** NO (strictly prohibited without owner approval)
- **AWS Deploy / DB Reset Triggered in R2:** NO
- **Gate Status:**
  - `BE_ONLINE_GO = PENDING` (awaits owner merge of PR #130 + stacked R2 PR, followed by approved CodeCommit sync / AWS deployment and online verification).
