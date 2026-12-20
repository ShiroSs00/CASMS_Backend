# IAM-R01 — PASSENGER Role Immutability FE Handoff (`WebAdmin`)

## 1. Backend Contract (`PATCH /api/admin/users/{id}/role`)
- **Rule:** `PASSENGER` is strictly separated from internal/partner `HumanRole`s and is immutable at both API (`AccountService.changeRole`) and PostgreSQL (`V44__iam_r01_passenger_role_immutability.sql`) layers.
- **Rejected transitions:**
  - `PASSENGER` (`ACTIVE`, `PENDING`, or `DISABLED`) → any of the other 8 `HumanRole`s.
  - Any internal/partner role (`ADMIN`, `CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER`, `SUPPLIER`) → `PASSENGER`.
- **Error response:** `HTTP 409 Conflict`
  ```json
  {
    "code": "PASSENGER_ROLE_IMMUTABLE",
    "message": "PASSENGER role is immutable and strictly separated from internal/partner roles",
    "blockers": []
  }
  ```
- **Preserved behavior:**
  - Role transitions among the 8 non-`PASSENGER` roles remain supported.
  - Last-`ADMIN` protection and operational blocker checks remain unchanged.
  - Allowed account status actions (`DISABLE`, `ENABLE`, `RESET`, etc.) on `PASSENGER` accounts remain unchanged.

## 2. Required Frontend (`CASMS_WebAdmin`) Updates
1. **Hide "Change Role" action for `PASSENGER` accounts** in the Admin Users table row actions and user detail view.
2. **Exclude `PASSENGER` from the target role dropdown** in the Change Role modal for internal/partner accounts (only show the 8 non-`PASSENGER` roles).
3. **Handle `HTTP 409` with `code === "PASSENGER_ROLE_IMMUTABLE"`** with a clear localized message (e.g., *"Tài khoản hành khách (PASSENGER) không thể đổi vai trò và không thể chuyển tài khoản nội bộ/đối tác sang PASSENGER."*).
4. **Keep `PASSENGER` in the user list role filter** so `ADMIN` can still search, inspect, and manage `PASSENGER` accounts.
5. **Do not hide allowed status/lifecycle actions** (such as viewing details or disabling/enabling when permitted).

## 3. Read-Only Database Consistency Audit Query (Run on Target DB if Direct SQL Access Available)
```sql
SELECT u.id, u.username, u.role, u.status,
       (pp.user_id IS NOT NULL) AS has_passenger_profile,
       (SELECT count(*) FROM casms_core.booking b WHERE b.booker_user_id = u.id) AS booking_ownership_count,
       (SELECT count(*) FROM casms_core.booking_passenger_account_link l WHERE l.linked_user_id = u.id) AS passenger_link_count
FROM casms_core.app_user u
LEFT JOIN casms_core.passenger_profile pp ON pp.user_id = u.id
WHERE u.role <> 'PASSENGER'
  AND (
    pp.user_id IS NOT NULL
    OR EXISTS (SELECT 1 FROM casms_core.booking b WHERE b.booker_user_id = u.id)
    OR EXISTS (SELECT 1 FROM casms_core.booking_passenger_account_link l WHERE l.linked_user_id = u.id)
  );
```
