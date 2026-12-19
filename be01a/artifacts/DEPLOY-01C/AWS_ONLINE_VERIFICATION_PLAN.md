# CASMS — AWS Online Verification Plan (Post-Operator Execution)

Once the AWS operator executes [AWS_OPERATOR_QUICK_START.md](AWS_OPERATOR_QUICK_START.md), verify:
1. `docker exec casms-backend cat /app/BUILD_PROVENANCE.txt` shows `module=be01a`.
2. `bash scripts/provision-clean-core.sh --mode=verify` exits `0` (`102` tables, `186/186` ACL parity, Flyway `B40+V41..V43` `4/4`).
3. `GET https://fcraft.io.vn/api/public/cruises` → `HTTP 200` JSON (non-empty); `GET https://fcraft.io.vn/api/auth/me` → `HTTP 401` JSON.
4. `GET https://ocevie.vercel.app/api/public/cruises` → `HTTP 200` JSON (no longer `502`).
5. Read-only Flow 1–4 smoke tests pass against `https://fcraft.io.vn`.
6. After FE team applies `FE_INTEGRATION_FIX_REQUIRED.md` (`CASMS_WebAdmin/vercel.json`), verify `GET https://adminocevie.vercel.app/api/auth/me` → `HTTP 401` JSON.
7. **Status:** `AWS_ONLINE_VERIFICATION_PENDING` (not yet executed on AWS).
