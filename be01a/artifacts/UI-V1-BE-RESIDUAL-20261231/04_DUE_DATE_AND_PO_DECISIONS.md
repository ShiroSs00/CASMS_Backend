# 04 — Finance-Selected Settlement Due Date & PO Decisions (R5 / V52)

## 1. PO-Approved Policy Implemented (No Pending Policy Questions)
- **BE-SETTLE-01:** `FINANCE_OFFICER` directly selects `dueDate` (`YYYY-MM-DD`, calendar date in `Asia/Ho_Chi_Minh`) when finalizing any settlement with `approvedAmountVnd > 0`.
  - Zero synthetic NET15/NET30 auto-computation; zero backfill on the 913 legacy HF03 settlements.
  - Zero-obligation settlements (`approvedAmountVnd == 0`) MUST omit/null `dueDate` and transition directly to `PAID` (`dueDateStatus = "NOT_APPLICABLE"`).
  - `due_date` is strictly immutable once finalized (enforced in DB trigger `casms_core.guard_supplier_settlement_immutability()`).
  - Legacy `FINALIZED` settlements with `due_date IS NULL` continue to support partial/full payment and transition to `PAID`, while reporting `dueDateStatus = "UNKNOWN"`, `isOverdue = null`, `overdueDays = null`.
- **BE-CODE-01:** Exact 4 V50 auto-code groups retained (`PRD-`, `OFF-`, `ACT-`, `TEAM-`); zero expansion.

## 2. Migration `V52__supplier_settlement_due_date.sql`
- **Flyway CRC32:** `501282928`.
- **DDL:** `ALTER TABLE casms_core.supplier_settlement ADD COLUMN IF NOT EXISTS due_date date;`
- **DB Trigger (`BEFORE INSERT OR UPDATE OR DELETE`):**
  - Rejects non-null `due_date` on `DRAFT` / `READY_FOR_REVIEW` or zero-obligation (`approved_amount_vnd = 0`).
  - Requires non-null `due_date >= (finalized_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date` on new positive `FINALIZED` rows/transitions.
  - Blocks any `UPDATE` modifying `due_date` once `OLD.status IN ('FINALIZED', 'PAID')`, while permitting `FINALIZED → PAID` on legacy `due_date IS NULL` rows.

## 3. Coordinated FE+BE Rollout Prerequisite (Intentional Write-Contract Change)
- **Breaking Write Change (PO Approved):** `POST /api/internal/finance/settlements/{id}/finalize` for `approvedAmountVnd > 0` now returns `400 SETTLEMENT_DUE_DATE_REQUIRED` (field `dueDate`) if `dueDate` is omitted/null, and `400 SETTLEMENT_DUE_DATE_INVALID` if `dueDate < todayVn` or if supplied on a zero-obligation settlement.
- **Rollout Sequence (when separately approved):**
  1. Merge BE PR & confirm post-merge CI GREEN.
  2. Align FE (`CASMS_WebAdmin`) to add required `dueDate` date picker on positive finalize modal, omit `dueDate` on zero-obligation finalize, and render `dueDateStatus` (`UNKNOWN` → *"Chưa có hạn thanh toán"*, `OVERDUE` → *"Quá hạn X ngày"*, `DUE_TODAY` → *"Đến hạn hôm nay"*, `NOT_DUE` → *"Chưa đến hạn"*).
  3. Pause Finance settlement finalization during the brief BE→FE rollout window, backup online DB, apply in-place Flyway upgrade through `V52`, deploy BE then FE.
