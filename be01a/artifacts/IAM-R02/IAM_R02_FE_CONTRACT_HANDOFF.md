# CASMS — IAM-R02 Frontend & Mobile Contract Handoff (Docs Only)

> **Scope Notice:** No Frontend (`CASMS_WebAdmin`, `CASMS_WebBooking`), Mobile, or POS code was modified in IAM-R02. This document describes the finalized Backend API contract for future UI integration.

## 1. WebBooking & Passenger Mobile (Self-Service Activation & Recovery)

### 1.1 Request / Resend Activation OTP (First Request & Resend — Same Endpoint)
- **Endpoint:** `POST /api/auth/activate-passenger/resend` (Public, no JWT required)
- **Request:**
  ```json
  { "phone": "0901234567" }
  ```
- **Responses:**
  - `200 OK`: `{"accepted": true, "message": "Nếu số điện thoại đủ điều kiện, hệ thống sẽ xử lý yêu cầu gửi mã xác minh."}`
    - *Note:* `accepted: true` means the request was accepted for processing — NEVER indicates whether the phone exists or whether an SMS was delivered. No OTP or temporary password is ever returned.
  - `400 Bad Request`: Invalid/malformed phone format.
  - `429 Too Many Requests`: Cooldown (`60s`), window limit (`3 / 15m`), or active `LOCKED` challenge. UI should display a generic cooldown prompt.

### 1.2 Complete Passenger Activation
- **Endpoint:** `POST /api/auth/activate-passenger` (Public)
- **Request:**
  ```json
  { "phone": "0901234567", "otpCode": "123456", "password": "StrongPassword!2027" }
  ```
- **Responses:**
  - `204 No Content`: Account activated (`ACTIVE`), phone verified, eligible `AUTO_PROVISIONED` trips linked. Redirect user to normal login (`POST /api/auth/login`).
  - `400 Bad Request`: Invalid/expired/consumed/ineligible OTP or password < 12 chars.
  - `429 Too Many Requests`: Too many failed attempts (5th failure locks the challenge).

### 1.3 Forgot Password & Reset Password (`ACTIVE` Passengers Only)
- `POST /api/auth/forgot-password` `{ "phone": "0901234567" }` → `200 OK` generic `{accepted: true, message}` / `400` / `429`.
- `POST /api/auth/reset-password` `{ "phone": "0901234567", "code": "123456", "newPassword": "NewStrongPassword!2027" }` → `204 No Content` (invalidates all old JWTs immediately) / `400` / `429`.

## 2. WebAdmin (`CASMS_WebAdmin`) Adjustments Needed Later
- **Create User (`POST /api/admin/users`):** Hide `PASSENGER` from the Admin Create/Invite role dropdown. If called with `role: "PASSENGER"`, BE returns `409 Conflict`:
  ```json
  { "status": 409, "error": "Conflict", "code": "PASSENGER_SELF_SERVICE_REQUIRED", "message": "PASSENGER accounts cannot be created via Admin invite; passengers must register or activate via self-service." }
  ```
- **Reset User (`POST /api/admin/users/{id}/reset`):** Hide the "Reset / Resend Invite" button for `PASSENGER` rows (all statuses). If called, BE returns `409 Conflict` with `code: "PASSENGER_SELF_SERVICE_REQUIRED"`.
- **Enable User (`POST /api/admin/users/{id}/enable`):** For `PENDING` passengers, BE returns `409 Conflict` with `code: "ACCOUNT_PENDING_ACTIVATION"` and message directing the passenger to self-service phone OTP activation.
- **Generic Activation (`POST /api/auth/activate`):** Strictly for the 8 internal/partner roles; any `PASSENGER` token returns `403 Forbidden`.
- **Internal/Partner Roles (8 roles):** Invite, reset, email delivery (IAM-04/05), role change, disable, and enable remain 100% unchanged.
