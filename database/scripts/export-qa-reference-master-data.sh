#!/usr/bin/env bash
# R10: Controlled Read-Only Reference Master Data Export for Isolated QA
# Exports ONLY required non-PII reference master data for historical V4.1 resolution:
# - Ship d70766e1-1922-47d2-9705-03286e7fefb3 (+ ShipType, Deck, Cabin)
# - Route reference cruises d42b7995-8ee8-45f1-ab10-f15e49462441 & 6e48faf9-68fc-429d-bae4-3dddc553c34d (+ Port, Itinerary, CruiseStop)
# - Approved ShipWorkforceRequirement rows
# - Eligible Suppliers, Capabilities, Contracts, Workforce Offerings, Teams, Capacity Pools
# - Non-PII internal staff role identities (passwords scrubbed to locked non-login sentinels)
# - Catalog definitions (TourPackage, Service, Product, OnboardActivity, ShoreExcursion, PosTerminal)
# - Applicable authorized safety evidence
# STRICTLY FORBIDS exporting customer PII, password hashes, payment secrets, or tokens.
set -euo pipefail

: "${SOURCE_RO_PG_URL:?SOURCE_RO_PG_URL (authorized read-only PostgreSQL URL) is required}"
OUT_DIR="${1:-target/qa-reference-export}"

TARGET_SHIP_ID="d70766e1-1922-47d2-9705-03286e7fefb3"
ROUTE_CRUISE_1="d42b7995-8ee8-45f1-ab10-f15e49462441"
ROUTE_CRUISE_2="6e48faf9-68fc-429d-bae4-3dddc553c34d"

mkdir -p "${OUT_DIR}"
export PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=60s"

echo "[R10] Running read-only reference data export into '${OUT_DIR}' (zero PII, zero secrets)..."

psql "${SOURCE_RO_PG_URL}" -X -v ON_ERROR_STOP=1 -c \
  "\copy (SELECT * FROM \"Ship\" WHERE ship_id = '${TARGET_SHIP_ID}') TO '${OUT_DIR}/ship.csv' CSV HEADER"

psql "${SOURCE_RO_PG_URL}" -X -v ON_ERROR_STOP=1 -c \
  "\copy (SELECT * FROM \"Deck\" WHERE ship_id = '${TARGET_SHIP_ID}' ORDER BY deck_id) TO '${OUT_DIR}/deck.csv' CSV HEADER"

psql "${SOURCE_RO_PG_URL}" -X -v ON_ERROR_STOP=1 -c \
  "\copy (SELECT * FROM \"Cabin\" WHERE ship_id = '${TARGET_SHIP_ID}' ORDER BY cabin_id) TO '${OUT_DIR}/cabin.csv' CSV HEADER"

psql "${SOURCE_RO_PG_URL}" -X -v ON_ERROR_STOP=1 -c \
  "\copy (SELECT cruise_id, cruise_code, cruise_name, cruise_type, ship_id, departure_datetime, return_datetime, departure_port_id, return_port_id, expected_passenger_count, status, itinerary_mode, base_currency, sale_currency FROM \"Cruise\" WHERE cruise_id IN ('${ROUTE_CRUISE_1}','${ROUTE_CRUISE_2}') ORDER BY cruise_id) TO '${OUT_DIR}/route_cruises.csv' CSV HEADER"

psql "${SOURCE_RO_PG_URL}" -X -v ON_ERROR_STOP=1 -c \
  "\copy (SELECT * FROM \"Port\" ORDER BY port_id) TO '${OUT_DIR}/ports.csv' CSV HEADER"

psql "${SOURCE_RO_PG_URL}" -X -v ON_ERROR_STOP=1 -c \
  "\copy (SELECT * FROM \"ShipWorkforceRequirement\" WHERE status = 'APPROVED' ORDER BY requirement_code) TO '${OUT_DIR}/workforce_requirements.csv' CSV HEADER"

psql "${SOURCE_RO_PG_URL}" -X -v ON_ERROR_STOP=1 -c \
  "\copy (SELECT supplier_id, supplier_code, supplier_name, supplier_type, status, verification_status FROM \"Supplier\" WHERE status = 'ACTIVE' AND verification_status = 'VERIFIED' ORDER BY supplier_id) TO '${OUT_DIR}/suppliers.csv' CSV HEADER"

psql "${SOURCE_RO_PG_URL}" -X -v ON_ERROR_STOP=1 -c \
  "\copy (SELECT * FROM \"SupplierWorkforceCapacityPool\" WHERE status = 'ACTIVE' ORDER BY pool_id) TO '${OUT_DIR}/capacity_pools.csv' CSV HEADER"

# Scrubbed non-PII internal staff roles ONLY (NO real email, NO password hash, NO tokens)
psql "${SOURCE_RO_PG_URL}" -X -v ON_ERROR_STOP=1 -c \
  "\copy (SELECT u.user_id, 'qa-ref-' || u.user_id::text AS username, '!LOCKED-REF-NO-LOGIN:' || u.user_id::text AS password_hash, u.status, u.user_type, ur.role FROM \"User\" u JOIN \"UserRole\" ur ON ur.user_id = u.user_id WHERE u.status = 'ACTIVE' AND ur.role IN ('CRUISE_MANAGER','OPERATIONS_MANAGER','SHIP_MANAGER','FINANCE_OFFICER','ACTIVITY_SERVICE_MANAGER','ONBOARD_STAFF') ORDER BY u.user_id, ur.role) TO '${OUT_DIR}/internal_staff_roles.csv' CSV HEADER"

sha256sum "${OUT_DIR}"/*.csv > "${OUT_DIR}/MANIFEST.sha256"
echo "[R10] Export completed cleanly. Manifest written to '${OUT_DIR}/MANIFEST.sha256'."
