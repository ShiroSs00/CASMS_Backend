# CASMS — Regression Report (LEG-07)

- **Clean Core Java Source Delta:** `0` changes to `be01a/src/main/java/`, `be01a/src/main/resources/`, or `be01a/src/test/`.
- **Flyway Migrations:** `B40` + `V1..V43` untouched (`0` checksum edits, `0` V44 migrations).
- **Backend Regression Baseline:** `123/123` PG17 integration & unit tests PASS (re-verified by GitHub Actions `BE01A Clean Core CI` on this PR across Fresh `B40+V41..V43`, Upgrade `V40`, `V37`, `V36`, `V35`, `V34`, plus root single-backend build guard).
- **OpenAPI / Route Parity:** `313/313` HTTP operations (`257` unique normalized paths) intact.
- **Containerized Rehearsal Regression:** `55/55` logins, `240/240` readiness, `8/8` departure gate, `46/46` HTTP smoke, exact VND Finance Dashboard totals, and `102/102` table restore parity PASS.
