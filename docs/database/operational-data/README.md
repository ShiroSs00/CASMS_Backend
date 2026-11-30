# CASMS operational master data

Baseline repository commit: `a45bde849d532915fc00b81b099354011553fe52`.

**Internal demo proposals, not certified commercial production data.** The roster is synthetic. Prices, durations, capacities, products, service definitions and POS inventory are proposed internal values. Supplier, port access, licenses, contracts and commercial approvals have not been independently verified. No ship, ship type, voyage, booking, contract or payment transaction is seeded here.

## Data and migration files

- `hr_roster.csv`, `services.csv`, `products.csv`, `activity_new.csv`, `activity_existing_enrichment.csv`, `shore_tour_enrichment.csv`, `packages.csv`, `package_benefits.csv`, `policies.csv`, and `pos_inventory.csv` preserve the supplied source records.
- The consolidated fresh-install track is `src/main/resources/db/migration/V1` through `V7`. V4 seeds the operational master catalogue; V5 adds separate POS inventory and schedule-template tables; V6 activates eligible internal services and priced products while keeping all service sale flags off; V7 separates shore-tour definition metadata/lifecycle from occurrence lifecycle without moving legacy rows. `validate_fresh_install.sql` checks counts, activation guards, tour links and definition defaults.
- The legacy upgrade track is `src/main/resources/db/legacy-migration`. V154–V158 carry the corresponding master data, catalog activation and the additive shore-tour definition lifecycle to the legacy history. Never place both locations in one Flyway location list because versions overlap.
- `activate_internal_catalog.sql` remains an explicit idempotent action for databases that already applied V1–V5/V154–V156 before the forward activation migration. It does not approve real sales, supplier verification or commercial pricing.
- `provision_hr_internal_demo.sql` is a separate optional internal-demo action. It requires an existing active administrator and creates synthetic active accounts with random inaccessible passwords. It bypasses standard activation/outbox flow and is not run automatically by Flyway. Do not use it for real staff or production.
- `validate_data.sql` and `validate_fresh_install.sql` are count/integrity checks; inspect their SQL before running against any shared database.

## Current verified state

- Local development PostgreSQL was last verified on legacy V157; Backend dev starts on port 8080 and validates Hibernate. Shore definition V158 is authored in this change but has not been applied to any database.
- Isolated QA PostgreSQL was last verified on consolidated V1–V6. The V1–V5 count baseline had 75 services, 120 products, 36 catalog activities, 35 tours, 25 packages, 120 staged roster rows and 40 ready/unassigned POS devices. `validate_fresh_install.sql` passed after V6; V7 is authored but has not been executed against PostgreSQL in this change.
- QA launcher was started in profile `test` on port 18080; Flyway validated V1–V5 and applied V6, Hibernate validated the schema, public catalog endpoints returned 200 and protected HR/POS endpoints returned the expected 403 without a token. A separate temporary PostgreSQL database ran the packaged JAR twice; after each full JVM stop, the migration/data validator still passed. The temporary DB was removed.
- Earlier QA container restart and custom-format backup/restore drills passed before V6; the temporary restore database and archive were removed.
- Source-row reconciliation: activity enrichment/new CSVs contain 20+16=36 rows; shore tours 35; services 75; products 120; packages 24 plus the baseline package; policies 10; POS 40; HR roster 120. Both dev and QA passed the count/link validator; neither has missing tour port/destination access or package components.
- All 36 onboard definitions and 35 shore-tour definitions are present with matching schedule templates. Shore rows remain operational `PLANNED` while their independent `definition_status` is `ACTIVE`, making them selectable reusable definitions. A live `OPEN` occurrence requires an actual cruise stop, times, meeting point/capacity and, for shore tours, an active verified supplier. No ship, voyage or partner was fabricated to force `OPEN`.
- All 75 imported services and 120 priced products are `ACTIVE`; service sale flags remain disabled. The 25 packages and 10 policies remain `DRAFT` because supplied prices/terms are internal proposals pending approval. Those states are not eligible for automatic activation under the no-simulated-commercial-approval requirement.
- The local dev DB has 120 active synthetic employees and 120 active ONBOARD_STAFF accounts from the optional provisioning action. This is local runtime state and is not automatically reproduced by a clean Flyway install.
- The QA API process could not be restarted in the latest session because its separate database password is not configured locally. Full API/itinerary regression has not been verified.

## Operating constraints

1. Runtime data (accounts, employees actually onboarded, ships, voyages, assignments, bookings, payments and audit history) lives in PostgreSQL, not Git. Redeploy the Backend against the same persistent database or restore a verified backup; a code clone does not copy runtime data.
2. The current CSVs and SQL migrations are overlapping representations. There is no deterministic generator or consistency manifest yet; avoid editing one representation without reconciling the others.
3. Preserve supplier verification and commercial approval states. Keep tours/activities in valid planned/catalog states until a real schedule and its required relationships exist.
4. POS managers can read the inventory through `GET /pos/inventory`. Unassigned POS devices remain inventory only; this read route does not create terminals. Do not create ships, areas, accounts, passwords or credentials to satisfy a foreign key.
5. HR roster rows are staging records. Admin/HR can read them through the read-only, permission-protected `GET /employees/roster` API; the response omits the synthetic `example.invalid` email. A clean install does not yet create assignable `User`/`Employee` accounts from these rows; standard account creation requires a real contact email and creates a disabled account with pending activation. The optional internal-demo provisioning script requires explicit admin approval and is not part of Flyway. Do not turn the synthetic roster into default login accounts during fresh installation.
6. For backup/restore instructions, see [`database/README.md`](../../../database/README.md). For blockers and per-phase evidence, see [`IMPLEMENTATION_STATUS.md`](IMPLEMENTATION_STATUS.md).

## Items still open

- Resolve and independently test the V147 checksum history before committing the current legacy changes; see the implementation checkpoint.
- Decide how the demo environment should make the 120 staged roster rows assignable without provisioning production login accounts.
- Commit V154–V156 so legacy database upgrades and clones receive the data.
- Establish one maintained source-of-truth workflow for CSV and migration data.
- Verify production's actual Flyway history and persistent PostgreSQL provider before deployment.
- Configure a separate QA password locally, then verify HR/catalog APIs and targeted/full regression.
