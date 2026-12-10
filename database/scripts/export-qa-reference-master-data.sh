#!/usr/bin/env bash
# A01 / A02 / A03: Cross-Lineage (V63/V64 & V213/V214) Read-Only Reference Master Data Export
# - Single consistent REPEATABLE READ READ ONLY transaction snapshot
# - Explicit source lineage detection (V63/V213 vs V64/V214); does NOT query nonexistent tables/columns on V213
# - Complete FK dependency closure (Destination, ShipType, Ship, Deck, Cabin, ShipModelObject, Port, Cruise,
#   Itinerary, ItineraryDay, CruiseStop, ServiceCategory, Service, Product, OnboardActivity, TourPackage,
#   TourPackageService, Supplier, SupplierCapability, ShoreExcursion, SupplierContract, CapacityPool,
#   SupplierContractOffering, SupplierWorkforceTeam, ShipWorkforceRequirement, scrubbed Users/Roles/Employees,
#   PosTerminal, SafetyEvidence, MasterDataSourceEvidence)
# - Redacts free-text notes/terms/document_ref/verification_notes and personal PII; locks all exported credentials
# - Uses Python csv.reader (never wc -l) and emits EXPORT_MANIFEST.json + MANIFEST.sha256.
set -euo pipefail

: "${SOURCE_RO_PG_URL:?SOURCE_RO_PG_URL (authorized read-only PostgreSQL URL) is required}"
OUT_DIR="${1:-target/qa-reference-export}"

TARGET_SHIP_ID="d70766e1-1922-47d2-9705-03286e7fefb3"
ROUTE_CRUISE_1="d42b7995-8ee8-45f1-ab10-f15e49462441"
ROUTE_CRUISE_2="6e48faf9-68fc-429d-bae4-3dddc553c34d"

mkdir -p "${OUT_DIR}"
export PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=120s"

# A01: Detect actual source schema lineage & optional V64/V214 table availability before export
HAS_V64="$(psql "${SOURCE_RO_PG_URL}" -X -tAc "SELECT EXISTS(SELECT 1 FROM public.flyway_schema_history WHERE success AND version='64' AND script='V64__supplier_workforce_service_packages.sql');")"
HAS_V214="$(psql "${SOURCE_RO_PG_URL}" -X -tAc "SELECT EXISTS(SELECT 1 FROM public.flyway_schema_history WHERE success AND version='214' AND script='V214__supplier_workforce_service_packages.sql');")"
HAS_V213="$(psql "${SOURCE_RO_PG_URL}" -X -tAc "SELECT EXISTS(SELECT 1 FROM public.flyway_schema_history WHERE success AND version='213');")"
HAS_POOL_TBL="$(psql "${SOURCE_RO_PG_URL}" -X -tAc "SELECT to_regclass('public.\"SupplierWorkforceCapacityPool\"') IS NOT NULL;")"
HAS_SAFETY_TBL="$(psql "${SOURCE_RO_PG_URL}" -X -tAc "SELECT to_regclass('public.\"CruiseWorkforceSafetyEvidence\"') IS NOT NULL;")"
HAS_V214_OFF_COLS="$(psql "${SOURCE_RO_PG_URL}" -X -tAc "SELECT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='SupplierContractOffering' AND column_name='package_status');")"
HAS_V214_TEAM_COLS="$(psql "${SOURCE_RO_PG_URL}" -X -tAc "SELECT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='SupplierWorkforceTeam' AND column_name='shared_pool_id');")"

if [[ "${HAS_V214}" == "t" ]]; then
  SOURCE_LINEAGE="LEGACY_V214"
elif [[ "${HAS_V213}" == "t" ]]; then
  SOURCE_LINEAGE="LEGACY_V213"
elif [[ "${HAS_V64}" == "t" ]]; then
  SOURCE_LINEAGE="NATIVE_V64"
else
  SOURCE_LINEAGE="NATIVE_V63_OR_EARLIER"
fi

echo "[A01] Detected source lineage=${SOURCE_LINEAGE} (poolTable=${HAS_POOL_TBL}, safetyTable=${HAS_SAFETY_TBL}, v214OffCols=${HAS_V214_OFF_COLS})"

OFFERING_SELECT="o.offering_id, o.contract_id, o.offering_code, o.service_id, o.activity_id, o.excursion_id, o.workforce_position, o.ship_id, o.area_id, o.unit, o.unit_cost, o.currency, o.max_quantity, '' AS terms, o.cost_component, o.fulfillment_mode, o.menu_goods_included_in_contract, o.retired_at, '' AS retired_reason"
if [[ "${HAS_V214_OFF_COLS}" == "t" ]]; then
  OFFERING_SELECT="${OFFERING_SELECT}, o.workforce_group, o.workforce_package_name, o.headcount_per_package, o.role_counts, o.shared_pool_id, o.max_concurrent_personnel, o.package_revision, o.package_status"
fi

TEAM_SELECT="t.team_id, t.supplier_id, t.team_code, t.team_name, t.team_type, t.offering_id, t.ship_type_id, t.ship_id, t.traffic_scope, t.min_passengers, t.max_passengers, t.max_cabins, t.min_trip_days, t.max_trip_days, t.planned_headcount, t.role_counts, t.pricing_unit, t.reference_unit_cost_vnd, t.cost_component, t.status, '' AS evidence, '' AS source_url, t.revision, t.created_at"
if [[ "${HAS_V214_TEAM_COLS}" == "t" ]]; then
  TEAM_SELECT="${TEAM_SELECT}, t.shared_pool_id, t.max_concurrent_packages, t.max_concurrent_personnel"
fi

SQL_SCRIPT="$(mktemp)"
trap 'rm -f "${SQL_SCRIPT}"' EXIT

cat <<SQL > "${SQL_SCRIPT}"
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;

\copy (SELECT destination_id, destination_name, country_code, '' AS description, status, created_at, updated_at, domestic_region FROM "Destination" ORDER BY destination_id) TO '${OUT_DIR}/01_destination.csv' CSV HEADER
\copy (SELECT asset_id, model_key, asset_version, asset_path, 0::oid AS blob_oid, byte_size, sha256, created_at FROM "ShipModelAssetBlob" WHERE (model_key, asset_version, asset_path) IN (SELECT model_key, asset_version, manifest_path FROM "ShipType" WHERE ship_type_id IN (SELECT ship_type_id FROM "Ship" WHERE ship_id = '${TARGET_SHIP_ID}')) ORDER BY asset_id) TO '${OUT_DIR}/01b_ship_model_manifest.csv' CSV HEADER
\copy (SELECT ship_type_id, type_code, type_name, active, model_key, asset_version, manifest_path, manufacturer_name, engine_type, total_capacity, total_decks, length_meters, beam_meters FROM "ShipType" WHERE ship_type_id IN (SELECT ship_type_id FROM "Ship" WHERE ship_id = '${TARGET_SHIP_ID}') ORDER BY ship_type_id) TO '${OUT_DIR}/02_ship_type.csv' CSV HEADER
\copy (SELECT ship_id, ship_code, ship_name, status, total_capacity, total_decks, commission_date, created_at, updated_at, length_meters, beam_meters, deck_number_limit, manufacturer_name, origin, production_year, engine_type, ship_type_id, operational_profile, design_model_key, design_asset_version, design_manifest_path FROM "Ship" WHERE ship_id = '${TARGET_SHIP_ID}' AND archived_at IS NULL) TO '${OUT_DIR}/03_ship.csv' CSV HEADER
\copy (SELECT deck_id, ship_id, deck_number, deck_name, created_at, updated_at, price_multiplier, service_level FROM "Deck" WHERE ship_id = '${TARGET_SHIP_ID}' ORDER BY deck_number, deck_id) TO '${OUT_DIR}/04_deck.csv' CSV HEADER
\copy (SELECT cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity, status, is_accessible, created_at, updated_at, minimum_occupancy, bed_count, bed_configuration, area_square_meters, balcony_area_square_meters, location_code, has_balcony, has_connecting_door, is_family_cabin, has_bathtub, has_separate_living_area, room_name FROM "Cabin" WHERE ship_id = '${TARGET_SHIP_ID}' ORDER BY cabin_id) TO '${OUT_DIR}/05_cabin.csv' CSV HEADER
\copy (SELECT ship_model_id, ship_id, version, file_uri, file_format, checksum_sha256, coordinate_system, coordinate_unit, model_units_per_meter, status, created_at, updated_at, model_key, asset_revision, asset_version, ship_manufacturer_name, model_provider FROM "ShipModel" WHERE ship_id = '${TARGET_SHIP_ID}' ORDER BY ship_model_id) TO '${OUT_DIR}/05b_ship_model.csv' CSV HEADER
\copy (SELECT o.ship_model_object_id, o.ship_model_id, o.node_key, o.display_name, o.object_type, o.deck_id, o.cabin_id, o.position_x, o.position_y, o.position_z, o.rotation_x, o.rotation_y, o.rotation_z, o.scale_x, o.scale_y, o.scale_z, o.created_at, o.area_usage, o.public_visibility, o.public_label FROM "ShipModelObject" o JOIN "ShipModel" m ON m.ship_model_id = o.ship_model_id WHERE m.ship_id = '${TARGET_SHIP_ID}' ORDER BY o.ship_model_object_id) TO '${OUT_DIR}/05c_ship_model_object.csv' CSV HEADER
\copy (SELECT port_id, port_code, port_name, country_code, time_zone_id, latitude, longitude, status, created_at, updated_at, destination_id, '' AS description, location_type, domestic_region, coordinate_source FROM "Port" ORDER BY port_id) TO '${OUT_DIR}/06_port.csv' CSV HEADER
\copy (SELECT cruise_id, cruise_code, cruise_name, cruise_type, ship_id, departure_datetime, return_datetime, departure_port_id, return_port_id, expected_passenger_count, status, created_at, updated_at, revision, itinerary_mode, base_currency, sale_currency, private_regulation_revision FROM "Cruise" WHERE cruise_id IN ('${ROUTE_CRUISE_1}','${ROUTE_CRUISE_2}') ORDER BY cruise_id) TO '${OUT_DIR}/07_route_cruises.csv' CSV HEADER
\copy (SELECT itinerary_id, cruise_id, itinerary_name, start_date, end_date, itinerary_type, status, approved_at, created_at, updated_at, approval_inherited, content_modified_after_materialization, source_duration_nights, source_content_hash FROM "Itinerary" WHERE cruise_id IN ('${ROUTE_CRUISE_1}','${ROUTE_CRUISE_2}') ORDER BY itinerary_id) TO '${OUT_DIR}/08_itinerary.csv' CSV HEADER
\copy (SELECT itinerary_day_id, itinerary_id, day_number, date, day_type, ship_time_zone_id, '' AS description, day_role, '' AS source_day_description FROM "ItineraryDay" WHERE itinerary_id IN (SELECT itinerary_id FROM "Itinerary" WHERE cruise_id IN ('${ROUTE_CRUISE_1}','${ROUTE_CRUISE_2}')) ORDER BY itinerary_id, day_number) TO '${OUT_DIR}/09_itinerary_day.csv' CSV HEADER
\copy (SELECT cruise_stop_id, itinerary_id, arrival_itinerary_day_id, departure_itinerary_day_id, port_id, destination_id, stop_order, planned_arrival, planned_departure, call_type, arrival_method, all_aboard_time, tender_transfer_minutes, status, '' AS notes, coordination_status FROM "CruiseStop" WHERE itinerary_id IN (SELECT itinerary_id FROM "Itinerary" WHERE cruise_id IN ('${ROUTE_CRUISE_1}','${ROUTE_CRUISE_2}')) ORDER BY itinerary_id, stop_order) TO '${OUT_DIR}/10_cruise_stop.csv' CSV HEADER
\copy (WITH RECURSIVE cat_tree AS (SELECT service_category_id, category_code, category_name, parent_category_id, created_at, updated_at, 0 AS depth FROM "ServiceCategory" WHERE parent_category_id IS NULL UNION ALL SELECT c.service_category_id, c.category_code, c.category_name, c.parent_category_id, c.created_at, c.updated_at, ct.depth + 1 FROM "ServiceCategory" c JOIN cat_tree ct ON c.parent_category_id = ct.service_category_id) SELECT service_category_id, category_code, category_name, parent_category_id, created_at, updated_at FROM cat_tree ORDER BY depth, service_category_id) TO '${OUT_DIR}/11_service_category.csv' CSV HEADER
\copy (SELECT service_id, service_code, service_name, '' AS description, service_type, price, currency_code, capacity, status, created_at, updated_at, service_category_id, unit_code, can_sell_independently, can_buy_pre_cruise, can_buy_onboard, requires_schedule, has_allowance, applicability_scope, requires_staff FROM "Service" ORDER BY service_id) TO '${OUT_DIR}/12_service.csv' CSV HEADER
\copy (SELECT product_id, product_code, product_name, '' AS description, product_type, unit_price, currency_code, status, created_at, updated_at FROM "Product" ORDER BY product_id) TO '${OUT_DIR}/13_product.csv' CSV HEADER
\copy (SELECT onboard_activity_id, activity_code, activity_name, '' AS description, start_time, end_time, location, capacity, price, currency_code, status, created_at, updated_at, cruise_id, deck_id, category, meeting_point, catalog_entry, required_staff_count FROM "OnboardActivity" WHERE catalog_entry = true OR cruise_id IN ('${ROUTE_CRUISE_1}','${ROUTE_CRUISE_2}') ORDER BY onboard_activity_id) TO '${OUT_DIR}/14_onboard_activity.csv' CSV HEADER
\copy (SELECT tour_package_id, package_code, package_name, '' AS description, package_type, price, currency_code, status, start_date, end_date, created_at, updated_at, commercial_model, max_sale_quantity, commercial_revision FROM "TourPackage" ORDER BY tour_package_id) TO '${OUT_DIR}/15_tour_package.csv' CSV HEADER
\copy (SELECT tour_package_id, service_id, benefit_type, quantity_limit, unit_code, discount_percent, owner_scope, usage_period, overage_policy FROM "TourPackageService" ORDER BY tour_package_id, service_id) TO '${OUT_DIR}/16_tour_package_service.csv' CSV HEADER
\copy (SELECT supplier_id, supplier_name, supplier_type, status, '' AS notes, created_at, updated_at, verification_status, verified_at, '' AS verification_notes, engagement_type FROM "Supplier" WHERE status = 'ACTIVE' AND verification_status = 'VERIFIED' ORDER BY supplier_id) TO '${OUT_DIR}/17_supplier.csv' CSV HEADER
\copy (SELECT sc.supplier_id, sc.capability FROM "SupplierCapability" sc JOIN "Supplier" s ON s.supplier_id = sc.supplier_id WHERE s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED' ORDER BY sc.supplier_id, sc.capability) TO '${OUT_DIR}/18_supplier_capability.csv' CSV HEADER
\copy (SELECT shore_excursion_id, excursion_code, excursion_name, supplier_id, start_time, planned_return_time, meeting_point, minimum_participants, maximum_capacity, price, currency_code, status, created_at, updated_at, port_id, is_mandatory, location_text, '' AS notes, destination_id, required_staff_count, '' AS description, estimated_duration_minutes, definition_status FROM "ShoreExcursion" WHERE supplier_id IN (SELECT supplier_id FROM "Supplier" WHERE status = 'ACTIVE' AND verification_status = 'VERIFIED') ORDER BY shore_excursion_id) TO '${OUT_DIR}/19_shore_excursion.csv' CSV HEADER
\copy (SELECT c.contract_id, c.supplier_id, c.contract_code, c.version, c.previous_contract_id, c.status, c.valid_from, c.valid_to, c.signed_on, '' AS document_ref, '' AS terms, c.created_at, c.engagement_type FROM "SupplierContract" c JOIN "Supplier" s ON s.supplier_id = c.supplier_id WHERE c.status = 'ACTIVE' AND s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED' ORDER BY c.version ASC, c.contract_id ASC) TO '${OUT_DIR}/20_supplier_contract.csv' CSV HEADER
\copy (SELECT ${OFFERING_SELECT} FROM "SupplierContractOffering" o JOIN "SupplierContract" c ON c.contract_id = o.contract_id JOIN "Supplier" s ON s.supplier_id = c.supplier_id WHERE o.retired_at IS NULL AND c.status = 'ACTIVE' AND s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED' ORDER BY o.offering_id) TO '${OUT_DIR}/22_contract_offering.csv' CSV HEADER
\copy (SELECT ${TEAM_SELECT} FROM "SupplierWorkforceTeam" t JOIN "Supplier" s ON s.supplier_id = t.supplier_id WHERE t.status = 'ACTIVE' AND s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED' ORDER BY t.team_id) TO '${OUT_DIR}/23_workforce_team.csv' CSV HEADER
\copy (SELECT requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope, max_service_passengers, min_crew, min_housekeeping, minimum_role_counts, credential_requirements, '' AS evidence, effective_from, effective_to, status, approved_at FROM "ShipWorkforceRequirement" WHERE status = 'APPROVED' ORDER BY requirement_code, revision) TO '${OUT_DIR}/24_workforce_requirement.csv' CSV HEADER
\copy (SELECT DISTINCT u.user_id, 'qa-ref-' || u.user_id::text AS username, '!LOCKED-REF-NO-LOGIN:' || u.user_id::text AS password_hash, 'qa-ref-' || u.user_id::text || '@ref-qa.casms.local' AS email, u.status, u.user_type, u.created_at, u.updated_at FROM "User" u JOIN "UserRole" ur ON ur.user_id = u.user_id WHERE u.status = 'ACTIVE' AND ur.role IN ('CRUISE_MANAGER','OPERATIONS_MANAGER','SHIP_MANAGER','FINANCE_OFFICER','ACTIVITY_SERVICE_MANAGER','ONBOARD_STAFF','POS','ADMIN') ORDER BY u.user_id) TO '${OUT_DIR}/25_internal_users.csv' CSV HEADER
\copy (SELECT ur.user_id, ur.role FROM "UserRole" ur JOIN "User" u ON u.user_id = ur.user_id WHERE u.status = 'ACTIVE' AND ur.role IN ('CRUISE_MANAGER','OPERATIONS_MANAGER','SHIP_MANAGER','FINANCE_OFFICER','ACTIVITY_SERVICE_MANAGER','ONBOARD_STAFF','POS','ADMIN') ORDER BY ur.user_id, ur.role) TO '${OUT_DIR}/26_internal_user_roles.csv' CSV HEADER
\copy (SELECT e.employee_id, e.user_id, e.employee_code, 'Ref Staff ' || e.employee_code AS full_name, e.department, e.position, e.status, e.created_at, e.updated_at, e.captain_profile_verified FROM "Employee" e JOIN "User" u ON u.user_id = e.user_id WHERE u.status = 'ACTIVE' ORDER BY e.employee_id) TO '${OUT_DIR}/27_employees.csv' CSV HEADER
\copy (SELECT terminal_id, ship_id, area_object_id, terminal_code, terminal_name, '!LOCKED-POS-NO-AUTH:' || terminal_id::text AS secret_hash, permissions, enabled FROM "PosTerminal" WHERE ship_id = '${TARGET_SHIP_ID}' ORDER BY terminal_id) TO '${OUT_DIR}/28_pos_terminal.csv' CSV HEADER
\copy (SELECT entity_kind, entity_code, source_kind, source_ref, assumption, captured_on FROM "MasterDataSourceEvidence" WHERE entity_kind = 'QA_SAFETY_EVIDENCE' ORDER BY entity_kind, entity_code) TO '${OUT_DIR}/30_master_data_evidence.csv' CSV HEADER
SQL

if [[ "${HAS_POOL_TBL}" == "t" ]]; then
  sed -i '$i \copy (SELECT p.pool_id, p.supplier_id, p.pool_code, p.pool_name, p.workforce_group, p.max_concurrent_personnel, p.max_concurrent_packages, p.status, p.revision, p.created_at FROM "SupplierWorkforceCapacityPool" p JOIN "Supplier" s ON s.supplier_id = p.supplier_id WHERE p.status = '\''ACTIVE'\'' AND s.status = '\''ACTIVE'\'' AND s.verification_status = '\''VERIFIED'\'' ORDER BY p.pool_id) TO '\''${OUT_DIR}/21_capacity_pool.csv'\'' CSV HEADER' "${SQL_SCRIPT}"
fi
if [[ "${HAS_SAFETY_TBL}" == "t" ]]; then
  sed -i '$i \copy (SELECT evidence_id, cruise_id, assignment_id, workforce_group, handover_status, captain_confirmed, safety_certificates_verified, certificate_evidence, verified_by, verified_at, '\'''\'' AS notes, revision, created_at, updated_at FROM "CruiseWorkforceSafetyEvidence" WHERE handover_status = '\''VERIFIED'\'' ORDER BY evidence_id) TO '\''${OUT_DIR}/29_safety_evidence.csv'\'' CSV HEADER' "${SQL_SCRIPT}"
fi
echo "COMMIT;" >> "${SQL_SCRIPT}"

psql "${SOURCE_RO_PG_URL}" -X -v ON_ERROR_STOP=1 -f "${SQL_SCRIPT}"

# A03: Use Python csv.reader (NEVER wc -l) to count rows & emit EXPORT_MANIFEST.json
python3 - "${OUT_DIR}" "${SOURCE_LINEAGE}" "${HAS_POOL_TBL}" "${HAS_SAFETY_TBL}" "${HAS_V214_OFF_COLS}" <<'PY'
import csv, glob, hashlib, json, os, sys

out_dir, lineage, has_pool, has_safety, has_v214_off = sys.argv[1:6]
mandatory = {
    "02_ship_type.csv", "03_ship.csv", "04_deck.csv", "05_cabin.csv",
    "06_port.csv", "07_route_cruises.csv", "12_service.csv", "13_product.csv",
    "14_onboard_activity.csv", "17_supplier.csv", "25_internal_users.csv", "26_internal_user_roles.csv"
}
counts = {}
checksums = {}
blockers = []
for path in sorted(glob.glob(os.path.join(out_dir, "*.csv"))):
    name = os.path.basename(path)
    with open(path, "r", encoding="utf-8", newline="") as f:
        reader = csv.reader(f)
        header = next(reader, None)
        n = sum(1 for _ in reader)
    counts[name] = n
    with open(path, "rb") as bf:
        checksums[name] = hashlib.sha256(bf.read()).hexdigest()
    print(f"  {name}: {n} rows")
    if name in mandatory and n <= 0:
        blockers.append(f"EMPTY_MANDATORY_DATASET:{name}")

unavailable = []
if has_pool != "t":
    unavailable.append("SupplierWorkforceCapacityPool")
if has_safety != "t":
    unavailable.append("CruiseWorkforceSafetyEvidence")
if has_v214_off != "t":
    unavailable.append("SupplierContractOffering.V214_package_columns")

manifest = {
    "sourceLineage": lineage,
    "v214OfferingColumnsPresent": has_v214_off == "t",
    "unavailableInSourceLineage": unavailable,
    "rowCounts": counts,
    "sha256": checksums,
    "blockers": blockers,
}
with open(os.path.join(out_dir, "EXPORT_MANIFEST.json"), "w", encoding="utf-8") as mf:
    json.dump(manifest, mf, indent=2, sort_keys=True)
with open(os.path.join(out_dir, "MANIFEST.sha256"), "w", encoding="utf-8") as sf:
    for name, sha in sorted(checksums.items()):
        sf.write(f"{sha}  {name}\n")

if blockers:
    print("EXPORT_FAILED:", blockers, file=sys.stderr)
    sys.exit(1)
print(f"[A01-A03] Export verified: lineage={lineage}, files={len(counts)}, unavailable={unavailable}")
PY
