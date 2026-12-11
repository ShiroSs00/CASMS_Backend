# WF-SIMPLIFY baseline and residual audit

Date: 2026-12-11 (Asia/Saigon).

## Baseline and Git safety

Fetched origin/main in both repositories. Backend `0a4a4df805f0ff30981f139cb10014343bedd030`; frontend `9661052578a4225422bda31a345e1a51875d61e2`. Existing checkouts were ancestors; inspected incoming diffs and fast-forwarded only. Created `codex/wf-simplify` in the existing workspaces. No new worktrees, reset, clean, stash or overwritten local work. C: had 10.87 GB free. Existing worktrees and pending changes were inventoried; unrelated booking edits, demo scripts, reports and tests remain outside the change set. Backend has no applicable AGENTS.md; frontend root and WebAdmin instructions apply. No Mobile changes.

## Confirmed residuals

| Batch | Current evidence | Delta |
|---|---|---|
| S01 | Requirement create/update always DRAFT; approve uses common blockers | Add explicit atomic save intent, retain approve |
| S02 | Approved/retired rows immutable; revision is concurrency counter; no lineage | Add predecessor/business version and date-aware lifecycle |
| S03 | One resolver, ship before type, exact scope before ALL, tightest sufficient capacity | Preserve hierarchy and conservative no capacity fallback; expose distinct failure reasons |
| S04 | V3 requests never enter SENT_TO_HR; HR inbox redirects to employee administration; duty APIs lack V3 freeze gate | Open bounded SHIP_REVIEWED stage, restore existing HR workspace, expose canonical internal windows |
| S05 | Staffing already approved in plan transaction, but absent service can bypass it | Fail closed for unified dossier; retain atomic approval and return policy |
| S06-S08 | Separate catalog save/approve; status APPROVED always labeled effective | Consume intent/lineage/lifecycle; align reasons and current HR actions |

## Workflow inventory

StaffingRequest workflow_version=V3: PENDING_ASM → PENDING_FINANCE → PENDING_SHIP_REVIEW → SHIP_REVIEWED → PLANNER_CONFIRMED → OPS_APPROVED. The last two transitions occur inside whole-plan submission/approval. They are not extra HR approval steps. SENT_TO_HR, HR_SUBMITTED, HR_APPROVED and SHIP_CONFIRMED belong to historical/retired workflows; they must remain readable. CruisePlanReview is a separate whole-plan state machine (DRAFT/SUBMITTED/REVISION_REQUESTED/APPROVED etc.). CruiseWorkHandoff tracks actual departmental handover separately.

## Preserved dependencies

ECO-R2 V68/V218 and both economics engines remain untouched. Supplier assignment IDs, snapshots, ALL_IN costing, safety evidence and internal guidance ownership stay canonical. New read projections do not rewrite legacy work windows or history. No source re-resolution writes approved snapshots.

## Final remote reconciliation

Backend main advanced to 712fda8acc0040c0af59c1ddc4d3729bdbe88303 with overlapping BE-WF-00..09 work and V69/V219. Frontend main advanced to 9c7cf810522dea21b35dd8510c0eb300b563f2e9. No blind merge; see final report. Checkpoint migrations renumbered V70/V220 before application.
