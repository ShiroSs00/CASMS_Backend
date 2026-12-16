# P04.1-01 — Passenger Phone Identity, Post-Payment Account Provisioning, Claim Verification & Password Recovery

```mermaid
sequenceDiagram
    actor Booker as Booker (A)
    actor PaxB as New Passenger (B)
    actor PaxC as Returning Passenger (C)
    actor Ops as Operations Manager
    participant API as BookingApi / PassengerIdentityApi / TripOperationsApi
    participant Pay as BookingPaymentService
    participant IdSvc as PassengerIdentityService
    participant DB as PostgreSQL (casms_core V33)
    participant Mail as PassengerNotificationTransport

    Booker->>API: POST /api/auth/register-phone
    Booker->>API: POST /api/bookings (4 pax: A, B, C, Child D + bookerContactEmail)
    API->>Pay: createBooking(...) -> PENDING_PAYMENT (zero auto-provisioned accounts)
    Note over Pay,DB: SePay Webhook arrives -> CONFIRMED + PAID + entitlements + durable passenger_provisioning_task
    Pay->>IdSvc: afterCommit -> processProvisioningTaskSafe(bookingId)
    IdSvc->>DB: A -> BOOKER_SELF (ACTIVE); B -> PENDING app_user + user_invite + ACTIVATION_VERIFY OTP; C -> EXISTING_ACCOUNT (PENDING_VERIFICATION) + BOOKING_CLAIM OTP; D -> MANAGED_COMPANION (no app_user)
    IdSvc->>DB: INSERT email_notification_outbox (dedupe_key = BOOKING_ACCOUNT_SUMMARY:bookingId)
    IdSvc->>Mail: sendEmail(sanitized summary, zero secrets)

    Booker->>API: GET /api/bookings/{id}/provisioning-status
    Ops->>API: POST /api/internal/bookings/{id}/provisioning/retry

    PaxB->>API: POST /api/auth/activate-passenger
    API->>IdSvc: Verify OTP -> ACTIVE + phone_verified + link ACTIVE
    PaxB->>API: POST /api/auth/login
    PaxB->>API: GET /api/passenger/me/trips
    PaxB->>API: GET /api/passenger/me/profile
    PaxB->>API: PATCH /api/passenger/me/profile

    PaxC->>API: POST /api/passenger/me/claims/request
    PaxC->>API: POST /api/passenger/me/claims/verify
    API->>IdSvc: Verify OTP -> link ACTIVE
    PaxC->>API: GET /api/passenger/me/trips

    PaxB->>API: POST /api/auth/change-password
    PaxB->>API: POST /api/auth/forgot-password
    PaxB->>API: POST /api/auth/reset-password
    IdSvc->>DB: UPDATE app_user.password_hash -> bump_account_version() invalidates old JWTs
```
