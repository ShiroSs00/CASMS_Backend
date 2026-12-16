# BE-FINAL-01 Future Demo Dataset Blueprint (Track L)

## Target Synthetic Demo Scenarios (All Clearly Labeled `DEMO-2027-*`)
1. **Voyage 1 — `DEMO-2027-SALE` (`APPROVED`, `sale_control = OPEN`):** Currently saleable upcoming voyage with open cabins, multiple cabin types, published service/activity packages, and public catalog visibility.
2. **Voyage 2 — `DEMO-2027-BOOKED` (`APPROVED`, `sale_control = OPEN`):** Upcoming booked voyage with confirmed + paid bookings, active entitlements, linked passenger accounts, managed child companions, and active personal QR credentials.
3. **Voyage 3 — `DEMO-2027-LIVE` (`IN_PROGRESS`):** Active operational voyage with frozen expected POS inventory (`PREPARATION_FROZEN`), checked-in passengers, active Ed25519 signed offline snapshots, live service usage events, and onboard/onshore attendance.
4. **Voyage 4 — `DEMO-2027-SYNCING` (`COMPLETED`, `sync_status = REVIEW_REQUIRED`):** Completed voyage awaiting post-voyage POS manifest acknowledgment and 1 open `NEEDS_REVIEW` item — demonstrates honest `UNDER_RECONCILIATION` on Passenger Mobile and blocked Finance settlement readiness (`VOYAGE_SYNC_NOT_CLOSED`, `OPEN_OFFLINE_REVIEWS`).
5. **Voyage 5 — `DEMO-2027-CLOSED` (`COMPLETED`, `sync_status = CLOSED`):** Completed & fully reconciled voyage with verified actual costs (all 4 mandatory categories), finalized & paid Commercial + Crew supplier settlements, and exact realized profit on Finance & Supplier dashboards.

## Strict Hygiene Rules
- Seed ONLY through canonical Clean Core APIs or deterministic SQL respecting all 170 triggers and 309 FKs.
- Zero real personal information (synthetic `@casms.demo` emails and `+8490000xxxx` phone numbers only).
- Never fabricate closure evidence for incomplete voyages; never run destructive cleanup scripts on shared databases.
