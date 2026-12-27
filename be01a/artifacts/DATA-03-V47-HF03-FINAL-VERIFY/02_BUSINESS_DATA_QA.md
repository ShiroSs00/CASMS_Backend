# FINAL-02 — Business, Content & Finance SQL QA Report (HF03)

- **Verified Actual PG17 Metrics:** `30` ports, `26` destinations (`26` distinct descriptions), `CD-BC` & `CD-HC` `RETIRED` (`0` refs), `S20-BAYCANH` & `S20-HONCAU` `DRAFT`, `26` suppliers, `26` contracts, `55` distinct offering descriptions, `51` distinct product descriptions, `44` distinct menu item portions, `1,130` frozen offering snapshots, `702` packages, `8,450` settlement lines (`0` mismatches), `0` UI bad markers.
- **204 Completed Voyages (Simulated History):** Gross `39,822,357,000 VND`, Room `33,700,432,000 VND`, Package `6,121,925,000 VND`, `913` settlements (`844` PAID + `69` FINALIZED, `9,772,904,500 VND`).
- **Post-Boot Hold Expiry Delta:** `196,105 -> 196,107` (+2 `booking_status_event` rows on real wall clock; pristine dump unaffected).
