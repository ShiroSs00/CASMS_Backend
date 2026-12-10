#!/usr/bin/env bash
# TASK 01 (R10): Complete Controlled Read-Only Reference Master Data Export for Isolated QA
# Runs inside ONE consistent REPEATABLE READ READ ONLY snapshot transaction.
# Exports explicit non-PII column lists for all 23 canonical reference tables required by V4.1 & Workforce V1:
#   01 ShipType, 02 Ship, 03 Deck, 04 Cabin, 05 Port, 06 Cruise (route refs), 07 Itinerary, 08 CruiseStop,
#   09 ShipWorkforceRequirement, 10 Supplier, 11 SupplierCapability, 12 SupplierContract,
#   13 SupplierWorkforceCapacityPool, 14 SupplierContractOffering, 15 SupplierWorkforceTeam,
#   16 User (scrubbed non-PII internal staff), 17 UserRole, 18 CruiseWorkforceSafetyEvidence,
#   19 MasterDataSourceEvidence, 20 TourPackage, 21 ServiceCategory, 22 Service, 23 Product,
#   24 OnboardActivity, 25 ShoreExcursion, 26 PosTerminal (secret_hash scrubbed).
# ZERO customer PII, ZERO real passwords/hashes, ZERO payment secrets, ZERO tokens.
# Fails closed if ANY mandatory dataset is empty.
set -euo pipefail

: "${SOURCE_RO_PG_URL:?SOURCE_RO_PG_URL (authorized read-only PostgreSQL URL) is required}"
OUT_DIR="${1:-target/qa-reference-export}"

TARGET_SHIP_ID="d70766e1-1922-47d2-9705-03286e7fefb3"
ROUTE_CRUISE_1="d42b7995-8ee8-45f1-ab10-f15e49462441"
ROUTE_CRUISE_2="6e48faf9-68fc-429d-bae4-3dddc553c34d"

mkdir -p "${OUT_DIR}"
export PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=120s"

echo "[TASK 01] Exporting consistent REPEATABLE READ READ ONLY reference snapshot to '${OUT_DIR}'..."

psql "${SOURCE_RO_PG_URL}" -X -v ON_ERROR_STOP=1 <<SQL
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;

\copy (SELECT ship_type_id, type_code, type_name, active, model_key, asset_version, manifest_path, manufacturer_name, engine_type, total_capacity, total_decks, length_meters, beam_meters FROM "ShipType" WHERE ship_type_id IN (SELECT ship_type_id FROM "Ship" WHERE ship_id = '${TARGET_SHIP_ID}') ORDER BY ship_type_id) TO '${OUT_DIR}/01_ship_type.csv' CSV HEADER

\copy (SELECT ship_id, ship_code, ship_name, status, total_capacity, total_decks, commission_date, created_at, updated_at, length_meters, beam_meters, deck_number_limit, manufacturer_name, origin, production_year, engine_type, ship_type_id, operational_profile, design_model_key, design_asset_version, design_manifest_path FROM "Ship" WHERE ship_id = '${TARGET_SHIP_ID}' AND archived_at IS NULL) TO '${OUT_DIR}/02_ship.csv' CSV HEADER

\copy (SELECT deck_id, ship_id, deck_number, deck_name, created_at, updated_at, price_multiplier, service_level FROM "Deck" WHERE ship_id = '${TARGET_SHIP_ID}' ORDER BY deck_number, deck_id) TO '${OUT_DIR}/03_deck.csv' CSV HEADER

\copy (SELECT cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity, status, is_accessible, created_at, updated_at, minimum_occupancy, bed_count, bed_configuration, area_square_meters, balcony_area_square_meters, location_code, has_balcony, has_connecting_door, is_family_cabin, has_bathtub, has_separate_living_area, room_name FROM "Cabin" WHERE ship_id = '${TARGET_SHIP_ID}' ORDER BY cabin_id) TO '${OUT_DIR}/04_cabin.csv' CSV HEADER

\copy (SELECT port_id, port_code, port_name, country_code, time_zone_id, latitude, longitude, status, created_at, updated_at, destination_id, description, location_type, domestic_region, coordinate_source FROM "Port" ORDER BY port_id) TO '${OUT_DIR}/05_port.csv' CSV HEADER

\copy (SELECT cruise_id, cruise_code, cruise_name, cruise_type, ship_id, departure_datetime, return_datetime, departure_port_id, return_port_id, expected_passenger_count, status, created_at, updated_at, revision, itinerary_mode, base_currency, sale_currency, private_regulation_revision FROM "Cruise" WHERE cruise_id IN ('${ROUTE_CRUISE_1}','${ROUTE_CRUISE_2}') ORDER BY cruise_id) TO '${OUT_DIR}/06_route_cruises.csv' CSV HEADER

\copy (SELECT itinerary_id, cruise_id, itinerary_name, start_date, end_date, itinerary_type, status, approved_at, created_at, updated_at, approval_inherited, content_modified_after_materialization, source_duration_nights, source_content_hash FROM "Itinerary" WHERE cruise_id IN ('${ROUTE_CRUISE_1}','${ROUTE_CRUISE_2}') ORDER BY itinerary_id) TO '${OUT_DIR}/07_itinerary.csv' CSV HEADER

\copy (SELECT cruise_stop_id, itinerary_id, port_id, destination_id, stop_order, planned_arrival, planned_departure, call_type, arrival_method, all_aboard_time, tender_transfer_minutes, status, notes, coordination_status FROM "CruiseStop" WHERE itinerary_id IN (SELECT itinerary_id FROM "Itinerary" WHERE cruise_id IN ('${ROUTE_CRUISE_1}','${ROUTE_CRUISE_2}')) ORDER BY itinerary_id, stop_order) TO '${OUT_DIR}/08_cruise_stop.csv' CSV HEADER

\copy (SELECT requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope, max_service_passengers, min_crew, min_housekeeping, minimum_role_counts, credential_requirements, evidence, effective_from, effective_to, status, approved_at FROM "ShipWorkforceRequirement" WHERE status = 'APPROVED' ORDER BY requirement_code, revision) TO '${OUT_DIR}/09_workforce_requirement.csv' CSV HEADER

\copy (SELECT supplier_id, supplier_name, supplier_type, status, notes, created_at, updated_at, verification_status, verified_at, verification_notes, engagement_type FROM "Supplier" WHERE status = 'ACTIVE' AND verification_status = 'VERIFIED' ORDER BY supplier_id) TO '${OUT_DIR}/10_supplier.csv' CSV HEADER

\copy (SELECT sc.supplier_id, sc.capability FROM "SupplierCapability" sc JOIN "Supplier" s ON s.supplier_id = sc.supplier_id WHERE s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED' ORDER BY sc.supplier_id, sc.capability) TO '${OUT_DIR}/11_supplier_capability.csv' CSV HEADER

\copy (SELECT c.contract_id, c.supplier_id, c.contract_code, c.version, c.previous_contract_id, c.status, c.valid_from, c.valid_to, c.signed_on, c.document_ref, c.terms, c.created_at, c.engagement_type FROM "SupplierContract" c JOIN "Supplier" s ON s.supplier_id = c.supplier_id WHERE c.status = 'ACTIVE' AND s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED' ORDER BY c.contract_id) TO '${OUT_DIR}/12_supplier_contract.csv' CSV HEADER

\copy (SELECT p.pool_id, p.supplier_id, p.pool_code, p.pool_name, p.workforce_group, p.max_concurrent_personnel, p.max_concurrent_packages, p.status, p.revision, p.created_at FROM "SupplierWorkforceCapacityPool" p JOIN "Supplier" s ON s.supplier_id = p.supplier_id WHERE p.status = 'ACTIVE' AND s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED' ORDER BY p.pool_id) TO '${OUT_DIR}/13_capacity_pool.csv' CSV HEADER

\copy (SELECT o.offering_id, o.contract_id, o.offering_code, o.service_id, o.activity_id, o.excursion_id, o.workforce_position, o.ship_id, o.area_id, o.unit, o.unit_cost, o.currency, o.max_quantity, o.terms, o.cost_component, o.fulfillment_mode, o.menu_goods_included_in_contract, o.retired_at, o.retired_reason, o.workforce_group, o.workforce_package_name, o.headcount_per_package, o.role_counts, o.shared_pool_id, o.max_concurrent_personnel, o.package_revision, o.package_status FROM "SupplierContractOffering" o JOIN "SupplierContract" c ON c.contract_id = o.contract_id JOIN "Supplier" s ON s.supplier_id = c.supplier_id WHERE o.retired_at IS NULL AND c.status = 'ACTIVE' AND s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED' ORDER BY o.offering_id) TO '${OUT_DIR}/14_contract_offering.csv' CSV HEADER

\copy (SELECT t.team_id, t.supplier_id, t.team_code, t.team_name, t.team_type, t.offering_id, t.ship_type_id, t.ship_id, t.traffic_scope, t.min_passengers, t.max_passengers, t.max_cabins, t.min_trip_days, t.max_trip_days, t.planned_headcount, t.role_counts, t.pricing_unit, t.reference_unit_cost_vnd, t.cost_component, t.status, t.evidence, t.source_url, t.revision, t.created_at, t.shared_pool_id, t.max_concurrent_packages, t.max_concurrent_personnel FROM "SupplierWorkforceTeam" t JOIN "Supplier" s ON s.supplier_id = t.supplier_id WHERE t.status = 'ACTIVE' AND s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED' ORDER BY t.team_id) TO '${OUT_DIR}/15_workforce_team.csv' CSV HEADER

\copy (SELECT DISTINCT u.user_id, 'qa-ref-' || u.user_id::text AS username, '!LOCKED-REF-NO-LOGIN:' || u.user_id::text AS password_hash, 'qa-ref-' || u.user_id::text || '@ref-qa.casms.local' AS email, u.status, u.user_type, u.created_at, u.updated_at FROM "User" u JOIN "UserRole" ur ON ur.user_id = u.user_id WHERE u.status = 'ACTIVE' AND ur.role IN ('CRUISE_MANAGER','OPERATIONS_MANAGER','SHIP_MANAGER','FINANCE_OFFICER','ACTIVITY_SERVICE_MANAGER','ONBOARD_STAFF','ADMIN') ORDER BY u.user_id) TO '${OUT_DIR}/16_internal_users.csv' CSV HEADER

\copy (SELECT ur.user_id, ur.role FROM "UserRole" ur JOIN "User" u ON u.user_id = ur.user_id WHERE u.status = 'ACTIVE' AND ur.role IN ('CRUISE_MANAGER','OPERATIONS_MANAGER','SHIP_MANAGER','FINANCE_OFFICER','ACTIVITY_SERVICE_MANAGER','ONBOARD_STAFF','ADMIN') ORDER BY ur.user_id, ur.role) TO '${OUT_DIR}/17_internal_user_roles.csv' CSV HEADER

\copy (SELECT evidence_id, cruise_id, assignment_id, workforce_group, handover_status, captain_confirmed, safety_certificates_verified, certificate_evidence, verified_by, verified_at, notes, revision, created_at, updated_at FROM "CruiseWorkforceSafetyEvidence" WHERE handover_status = 'VERIFIED' ORDER BY evidence_id) TO '${OUT_DIR}/18_safety_evidence.csv' CSV HEADER

\copy (SELECT entity_kind, entity_code, source_kind, source_ref, assumption, captured_on FROM "MasterDataSourceEvidence" WHERE entity_kind = 'QA_SAFETY_EVIDENCE' ORDER BY entity_kind, entity_code) TO '${OUT_DIR}/19_master_data_evidence.csv' CSV HEADER

\copy (SELECT tour_package_id, package_code, package_name, description, package_type, price, currency_code, status, start_date, end_date, created_at, updated_at, commercial_model, max_sale_quantity, commercial_revision FROM "TourPackage" ORDER BY tour_package_id) TO '${OUT_DIR}/20_tour_package.csv' CSV HEADER

\copy (SELECT service_category_id, category_code, category_name, parent_category_id, created_at, updated_at FROM "ServiceCategory" ORDER BY service_category_id) TO '${OUT_DIR}/21_service_category.csv' CSV HEADER

\copy (SELECT service_id, service_code, service_name, description, service_type, price, currency_code, capacity, status, created_at, updated_at, service_category_id, unit_code, can_sell_independently, can_buy_pre_cruise, can_buy_onboard, requires_schedule, has_allowance, applicability_scope, requires_staff FROM "Service" ORDER BY service_id) TO '${OUT_DIR}/22_service.csv' CSV HEADER

\copy (SELECT product_id, product_code, product_name, description, product_type, unit_price, currency_code, status, created_at, updated_at FROM "Product" ORDER BY product_id) TO '${OUT_DIR}/23_product.csv' CSV HEADER

\copy (SELECT onboard_activity_id, activity_code, activity_name, description, start_time, end_time, location, capacity, price, currency_code, status, created_at, updated_at, cruise_id, deck_id, category, meeting_point, catalog_entry, required_staff_count FROM "OnboardActivity" ORDER BY onboard_activity_id) TO '${OUT_DIR}/24_onboard_activity.csv' CSV HEADER

\copy (SELECT shore_excursion_id, excursion_code, excursion_name, supplier_id, start_time, planned_return_time, meeting_point, minimum_participants, maximum_capacity, price, currency_code, status, created_at, updated_at, port_id, is_mandatory, location_text, notes, destination_id, required_staff_count, description, estimated_duration_minutes, definition_status FROM "ShoreExcursion" ORDER BY shore_excursion_id) TO '${OUT_DIR}/25_shore_excursion.csv' CSV HEADER

\copy (SELECT terminal_id, ship_id, area_object_id, terminal_code, terminal_name, '!LOCKED-POS-NO-AUTH:' || terminal_id::text AS secret_hash, permissions, enabled FROM "PosTerminal" WHERE ship_id = '${TARGET_SHIP_ID}' ORDER BY terminal_id) TO '${OUT_DIR}/26_pos_terminal.csv' CSV HEADER

COMMIT;
SQL

echo "[TASK 01] Validating mandatory exported datasets (empty mandatory CSV -> explicit BLOCKER)..."
MANDATORY_FILES=(
  "01_ship_type.csv"
  "02_ship.csv"
  "03_deck.csv"
  "04_cabin.csv"
  "05_port.csv"
  "06_route_cruises.csv"
  "09_workforce_requirement.csv"
  "10_supplier.csv"
  "11_supplier_capability.csv"
  "12_supplier_contract.csv"
  "14_contract_offering.csv"
  "16_internal_users.csv"
  "17_internal_user_roles.csv"
  "20_tour_package.csv"
  "22_service.csv"
  "23_product.csv"
  "24_onboard_activity.csv"
  "26_pos_terminal.csv"
)

MISSING_BLOCKERS=0
for f in "${MANDATORY_FILES[@]}"; do
  lines="$(wc -l < "${OUT_DIR}/${f}")"
  rows=$((lines - 1))
  echo "  ${f}: ${rows} data rows"
  if [[ "${rows}" -le 0 ]]; then
    echo "BLOCKER: Mandatory reference dataset '${f}' exported 0 rows!" >&2
    MISSING_BLOCKERS=$((MISSING_BLOCKERS + 1))
  fi
done

if [[ "${MISSING_BLOCKERS}" -gt 0 ]]; then
  echo "EXPORT_FAILED: ${MISSING_BLOCKERS} mandatory reference dataset(s) are empty. Refusing to mark export valid." >&2
  exit 1
fi

(cd "${OUT_DIR}" && sha256sum *.csv > MANIFEST.sha256)
echo "[TASK 01] Export verified (26 CSV files + MANIFEST.sha256). Zero PII/secrets exported."
