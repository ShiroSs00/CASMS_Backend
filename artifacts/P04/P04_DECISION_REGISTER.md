# CASMS P04 — Product Owner Decision Register & Scope Freeze

## 1. Pending Decisions (NOT Decided by Engineering)
| Decision ID | Topic | Status | Question for Product Owner | Preserved Modules & Tables |
|---|---|---|---|---|
| **CF-10** | Mobile App Retention | **UNDECIDED** | Keep or retire `CASMS_MobileApp`? | All Mobile API contracts, auth flows, and passenger/staff endpoints preserved 100% untouched. |
| **CF-11** | In-Cruise Service Booking | **UNDECIDED** | Will passengers book individual services during a voyage, or remain entitlement/usage-only? | Existing `passenger_entitlement` and `service_usage_log` preserved; no in-cruise service checkout added. |
| **CF-12** | Offline Support Scope | **UNDECIDED** | Retain offline POS/attendance sync or require online-only operations? | `offline_session`, `offline_event_inbox`, `POST /api/offline/sessions`, `POST /api/offline/sync-batch`, and all offline regression tests preserved 100% untouched. |
| **CF-13** | Service Timeslot Reservation | **UNDECIDED** | Do passengers reserve specific service/activity timeslots, or view published program windows only? | Public `offering_window` rendered read-only in `PublicBenefitItem.scheduledWindows`; no slot booking table/endpoint added. |
| **C06-F12** | Overpayment / Late-Payment Refund & Paid Cancellation | **DECISION_REQUIRED** | Approve outbound refund disbursement ledger / paid-booking cancellation / paid reschedule policy? | `payment_reconciliation` manual resolution workflow preserved; paid booking cancellation blocked `409`; zero automated payouts or fake refunds. |

## 2. Next Phase Decision Gate (`NEXT_PHASE_DECISION_GATE`)
- Independent WebBooking scope (`P04`) is complete and merged without pre-empting any PO decision above.
- **CLEAN-07** (and any Mobile removal, POS redesign, offline redesign, or refund disbursement work) is **BLOCKED** pending explicit Product Owner sign-off on `CF-10`–`CF-13` and `C06-F12`.
