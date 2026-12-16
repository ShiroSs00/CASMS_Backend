# P04.1 — Phone Normalization Contract (`PhoneNormalizer`)

## 1. Rules
- Strips whitespace, hyphens, dots, and parentheses (`[\s().-]+`).
- Converts `00`-prefixed international dialing format to `+`.
- **Vietnam local normalization**:
  - `0[35789][0-9]{8}` (e.g., `0901234567`) -> `+84901234567`.
  - `84[35789][0-9]{8}` (e.g., `84901234567`) -> `+84901234567`.
- **International E.164**:
  - Must explicitly start with `+` and match `^\+[1-9][0-9]{7,14}$`.
  - Non-VN local numbers lacking country prefix `+` are rejected (`400 BAD_REQUEST`); country is NEVER guessed.
- Applied uniformly across:
  - `POST /api/auth/register-phone`
  - `POST /api/auth/login`
  - `POST /api/auth/activate-passenger`
  - `POST /api/auth/forgot-password` & `POST /api/auth/reset-password`
  - Post-payment auto-provisioning & booking-passenger claim lookup.
