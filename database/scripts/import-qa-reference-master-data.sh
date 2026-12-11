#!/usr/bin/env bash
# FINAL-02 (A02 / A03): Single-Transaction, FK-Ordered, Lineage-Aware, Conflict-Safe QA Reference Importer
# - Supports both V63/V213 and V64/V214 exported snapshots (including ShipModel, ShipModelObject,
#   optional CapacityPool, SupplierContractOffering, and SupplierWorkforceTeam) in ONE atomic transaction
# - NEVER mixes \copy with psql -c (builds a single SQL script and executes with psql -X -v ON_ERROR_STOP=1 -f)
# - Verifies isolated QA allowlist, live current_database(), Flyway V64/V214 lineage, EXPORT_MANIFEST.json, MANIFEST.sha256
# - Rejects PK/business-key conflicts on Ship, Cruise, and non-locked Users
# - Leaves casms_history_input and casms_workforce_input completely untouched.
set -euo pipefail

EXPORT_DIR="${1:-target/qa-reference-export}"
: "${QA_DB_URL:?QA_DB_URL (isolated QA PostgreSQL URL) is required}"

if [[ ! -d "${EXPORT_DIR}" || ! -f "${EXPORT_DIR}/MANIFEST.sha256" || ! -f "${EXPORT_DIR}/EXPORT_MANIFEST.json" ]]; then
  echo "BLOCKED: Verified export directory, EXPORT_MANIFEST.json, or MANIFEST.sha256 missing in '${EXPORT_DIR}'." >&2
  exit 1
fi

if [[ ! "${QA_DB_URL}" =~ ^postgres(ql)?://[^@]*@(localhost|127\.0\.0\.1):([0-9]+)/(casms_qa|casms_uat|casms_hist|casms_demo|postgres)[a-zA-Z0-9_-]*(\?.*)?$ ]]; then
  echo "BLOCKED: QA_DB_URL does not satisfy isolated QA host/database allowlist." >&2
  exit 1
fi

LIVE_DB="$(psql "${QA_DB_URL}" -X -tAc "SELECT current_database();")"
if [[ "${LIVE_DB}" == "postgres" ]]; then
  META_OK="$(psql "${QA_DB_URL}" -X -tAc "SELECT CASE WHEN to_regclass('public.casms_target_identity') IS NOT NULL AND (SELECT COUNT(*) FROM public.casms_target_identity)=1 AND EXISTS(SELECT 1 FROM public.casms_target_identity WHERE UPPER(TRIM(environment_classification)) IN ('QA','DEMO')) THEN 'OK' ELSE 'BLOCKED' END;" || true)"
  if [[ "${META_OK}" != "OK" ]]; then
    echo "BLOCKED: Physical database 'postgres' requires valid QA/DEMO public.casms_target_identity." >&2
    exit 1
  fi
elif [[ ! "${LIVE_DB}" =~ ^casms[_-](qa|uat|hist|demo)[a-zA-Z0-9_-]*$ ]]; then
  echo "BLOCKED: Live database '${LIVE_DB}' is not an isolated QA/demo database." >&2
  exit 1
fi
LINEAGE_OK="$(psql "${QA_DB_URL}" -X -tAc "SELECT COUNT(*) FROM public.flyway_schema_history WHERE success AND version IN ('64','214');")"
if [[ "${LINEAGE_OK}" -lt 1 ]]; then
  echo "BLOCKED: Target database '${LIVE_DB}' does not have V64 or V214 workforce schema applied." >&2
  exit 1
fi

echo "[FINAL-02] Verifying MANIFEST.sha256 checksums..."
(cd "${EXPORT_DIR}" && sha256sum -c MANIFEST.sha256)

if grep -q '"v214OfferingColumnsPresent"[[:space:]]*:[[:space:]]*true' "${EXPORT_DIR}/EXPORT_MANIFEST.json"; then
  V214_OFF="t"
else
  V214_OFF="f"
fi

OFF_COLS="offering_id, contract_id, offering_code, service_id, activity_id, excursion_id, workforce_position, ship_id, area_id, unit, unit_cost, currency, max_quantity, terms, cost_component, fulfillment_mode, menu_goods_included_in_contract, retired_at, retired_reason"
TEAM_COLS="team_id, supplier_id, team_code, team_name, team_type, offering_id, ship_type_id, ship_id, traffic_scope, min_passengers, max_passengers, max_cabins, min_trip_days, max_trip_days, planned_headcount, role_counts, pricing_unit, reference_unit_cost_vnd, cost_component, status, evidence, source_url, revision, created_at"
if [[ "${V214_OFF}" == "t" ]]; then
  OFF_COLS="${OFF_COLS}, workforce_group, workforce_package_name, headcount_per_package, role_counts, shared_pool_id, max_concurrent_personnel, package_revision, package_status"
  TEAM_COLS="${TEAM_COLS}, shared_pool_id, max_concurrent_packages, max_concurrent_personnel"
fi

IMPORT_SQL="$(mktemp)"
trap 'rm -f "${IMPORT_SQL}"' EXIT

cat <<SQL > "${IMPORT_SQL}"
BEGIN;

CREATE TEMP TABLE _ref_dest (LIKE "Destination" INCLUDING DEFAULTS);
\copy _ref_dest (destination_id, destination_name, country_code, description, status, created_at, updated_at, domestic_region) FROM '${EXPORT_DIR}/01_destination.csv' CSV HEADER
INSERT INTO "Destination" (destination_id, destination_name, country_code, description, status, created_at, updated_at, domestic_region)
SELECT destination_id, destination_name, country_code, description, status, created_at, updated_at, domestic_region FROM _ref_dest ON CONFLICT DO NOTHING;

SQL

if [[ -f "${EXPORT_DIR}/01b_ship_model_manifest.csv" ]]; then
cat <<SQL >> "${IMPORT_SQL}"
CREATE TEMP TABLE _ref_blob (LIKE "ShipModelAssetBlob" INCLUDING DEFAULTS);
\copy _ref_blob (asset_id, model_key, asset_version, asset_path, blob_oid, byte_size, sha256, created_at) FROM '${EXPORT_DIR}/01b_ship_model_manifest.csv' CSV HEADER
INSERT INTO "ShipModelAssetBlob" (asset_id, model_key, asset_version, asset_path, blob_oid, byte_size, sha256, created_at)
SELECT asset_id, model_key, asset_version, asset_path, blob_oid, byte_size, sha256, created_at FROM _ref_blob ON CONFLICT DO NOTHING;
SQL
fi

cat <<SQL >> "${IMPORT_SQL}"
CREATE TEMP TABLE _ref_st (LIKE "ShipType" INCLUDING DEFAULTS);
\copy _ref_st (ship_type_id, type_code, type_name, active, model_key, asset_version, manifest_path, manufacturer_name, engine_type, total_capacity, total_decks, length_meters, beam_meters) FROM '${EXPORT_DIR}/02_ship_type.csv' CSV HEADER
INSERT INTO "ShipType" (ship_type_id, type_code, type_name, active, model_key, asset_version, manifest_path, manufacturer_name, engine_type, total_capacity, total_decks, length_meters, beam_meters)
SELECT ship_type_id, type_code, type_name, active, model_key, asset_version, manifest_path, manufacturer_name, engine_type, total_capacity, total_decks, length_meters, beam_meters FROM _ref_st ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_ship (LIKE "Ship" INCLUDING DEFAULTS);
\copy _ref_ship (ship_id, ship_code, ship_name, status, total_capacity, total_decks, commission_date, created_at, updated_at, length_meters, beam_meters, deck_number_limit, manufacturer_name, origin, production_year, engine_type, ship_type_id, operational_profile, design_model_key, design_asset_version, design_manifest_path) FROM '${EXPORT_DIR}/03_ship.csv' CSV HEADER
DO \$\$ BEGIN
  IF EXISTS (SELECT 1 FROM _ref_ship r JOIN "Ship" s ON s.ship_id = r.ship_id WHERE s.ship_code <> r.ship_code OR s.total_capacity <> r.total_capacity) THEN
    RAISE EXCEPTION 'A03_CONFLICT: Existing Ship record conflicts with exported reference ship';
  END IF;
END \$\$;
INSERT INTO "Ship" (ship_id, ship_code, ship_name, status, total_capacity, total_decks, commission_date, created_at, updated_at, length_meters, beam_meters, deck_number_limit, manufacturer_name, origin, production_year, engine_type, ship_type_id, operational_profile, design_model_key, design_asset_version)
SELECT ship_id, ship_code, ship_name, status, total_capacity, total_decks, commission_date, created_at, updated_at, length_meters, beam_meters, deck_number_limit, manufacturer_name, origin, production_year, engine_type, ship_type_id, operational_profile, design_model_key, design_asset_version FROM _ref_ship ON CONFLICT (ship_id) DO NOTHING;

CREATE TEMP TABLE _ref_deck (LIKE "Deck" INCLUDING DEFAULTS);
\copy _ref_deck (deck_id, ship_id, deck_number, deck_name, created_at, updated_at, price_multiplier, service_level) FROM '${EXPORT_DIR}/04_deck.csv' CSV HEADER
INSERT INTO "Deck" (deck_id, ship_id, deck_number, deck_name, created_at, updated_at, price_multiplier, service_level)
SELECT deck_id, ship_id, deck_number, deck_name, created_at, updated_at, price_multiplier, service_level FROM _ref_deck ON CONFLICT (deck_id) DO NOTHING;

CREATE TEMP TABLE _ref_cabin (LIKE "Cabin" INCLUDING DEFAULTS);
\copy _ref_cabin (cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity, status, is_accessible, created_at, updated_at, minimum_occupancy, bed_count, bed_configuration, area_square_meters, balcony_area_square_meters, location_code, has_balcony, has_connecting_door, is_family_cabin, has_bathtub, has_separate_living_area, room_name) FROM '${EXPORT_DIR}/05_cabin.csv' CSV HEADER
INSERT INTO "Cabin" (cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity, status, is_accessible, created_at, updated_at, minimum_occupancy, bed_count, bed_configuration, area_square_meters, balcony_area_square_meters, location_code, has_balcony, has_connecting_door, is_family_cabin, has_bathtub, has_separate_living_area, room_name)
SELECT cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity, status, is_accessible, created_at, updated_at, minimum_occupancy, bed_count, bed_configuration, area_square_meters, balcony_area_square_meters, location_code, has_balcony, has_connecting_door, is_family_cabin, has_bathtub, has_separate_living_area, room_name FROM _ref_cabin ON CONFLICT (cabin_id) DO NOTHING;
SQL

if [[ -f "${EXPORT_DIR}/05b_ship_model.csv" ]]; then
cat <<SQL >> "${IMPORT_SQL}"
CREATE TEMP TABLE _ref_smod (LIKE "ShipModel" INCLUDING DEFAULTS);
\copy _ref_smod (ship_model_id, ship_id, version, file_uri, file_format, checksum_sha256, coordinate_system, coordinate_unit, model_units_per_meter, status, created_at, updated_at, model_key, asset_revision, asset_version, ship_manufacturer_name, model_provider) FROM '${EXPORT_DIR}/05b_ship_model.csv' CSV HEADER
INSERT INTO "ShipModel" (ship_model_id, ship_id, version, file_uri, file_format, checksum_sha256, coordinate_system, coordinate_unit, model_units_per_meter, status, created_at, updated_at, model_key, asset_revision, asset_version, ship_manufacturer_name, model_provider)
SELECT ship_model_id, ship_id, version, file_uri, file_format, checksum_sha256, coordinate_system, coordinate_unit, model_units_per_meter, status, created_at, updated_at, model_key, asset_revision, asset_version, ship_manufacturer_name, model_provider FROM _ref_smod ON CONFLICT (ship_model_id) DO NOTHING;
SQL
fi

if [[ -f "${EXPORT_DIR}/05c_ship_model_object.csv" ]]; then
cat <<SQL >> "${IMPORT_SQL}"
CREATE TEMP TABLE _ref_smo (LIKE "ShipModelObject" INCLUDING DEFAULTS);
\copy _ref_smo (ship_model_object_id, ship_model_id, node_key, display_name, object_type, deck_id, cabin_id, position_x, position_y, position_z, rotation_x, rotation_y, rotation_z, scale_x, scale_y, scale_z, created_at, area_usage, public_visibility, public_label) FROM '${EXPORT_DIR}/05c_ship_model_object.csv' CSV HEADER
INSERT INTO "ShipModelObject" (ship_model_object_id, ship_model_id, node_key, display_name, object_type, deck_id, cabin_id, position_x, position_y, position_z, rotation_x, rotation_y, rotation_z, scale_x, scale_y, scale_z, created_at, area_usage, public_visibility, public_label)
SELECT ship_model_object_id, ship_model_id, node_key, display_name, object_type, deck_id, cabin_id, position_x, position_y, position_z, rotation_x, rotation_y, rotation_z, scale_x, scale_y, scale_z, created_at, area_usage, public_visibility, public_label FROM _ref_smo ON CONFLICT (ship_model_object_id) DO NOTHING;
SQL
fi

cat <<SQL >> "${IMPORT_SQL}"
CREATE TEMP TABLE _ref_port (LIKE "Port" INCLUDING DEFAULTS);
\copy _ref_port (port_id, port_code, port_name, country_code, time_zone_id, latitude, longitude, status, created_at, updated_at, destination_id, description, location_type, domestic_region, coordinate_source) FROM '${EXPORT_DIR}/06_port.csv' CSV HEADER
INSERT INTO "Port" (port_id, port_code, port_name, country_code, time_zone_id, latitude, longitude, status, created_at, updated_at, destination_id, description, location_type, domestic_region, coordinate_source)
SELECT port_id, port_code, port_name, country_code, time_zone_id, latitude, longitude, status, created_at, updated_at, destination_id, description, location_type, domestic_region, coordinate_source FROM _ref_port ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_cruise (LIKE "Cruise" INCLUDING DEFAULTS);
\copy _ref_cruise (cruise_id, cruise_code, cruise_name, cruise_type, ship_id, departure_datetime, return_datetime, departure_port_id, return_port_id, expected_passenger_count, status, created_at, updated_at, revision, itinerary_mode, base_currency, sale_currency, private_regulation_revision) FROM '${EXPORT_DIR}/07_route_cruises.csv' CSV HEADER
DO \$\$ BEGIN
  IF EXISTS (SELECT 1 FROM _ref_cruise r JOIN "Cruise" c ON c.cruise_id = r.cruise_id WHERE c.cruise_code <> r.cruise_code) THEN
    RAISE EXCEPTION 'A03_CONFLICT: Existing Cruise record conflicts with exported route reference';
  END IF;
END \$\$;
INSERT INTO "Cruise" (cruise_id, cruise_code, cruise_name, cruise_type, ship_id, departure_datetime, return_datetime, departure_port_id, return_port_id, expected_passenger_count, status, created_at, updated_at, revision, itinerary_mode, base_currency, sale_currency, private_regulation_revision)
SELECT cruise_id, cruise_code, cruise_name, cruise_type, ship_id, departure_datetime, return_datetime, departure_port_id, return_port_id, expected_passenger_count, status, created_at, updated_at, revision, itinerary_mode, base_currency, sale_currency, private_regulation_revision FROM _ref_cruise ON CONFLICT (cruise_id) DO NOTHING;

CREATE TEMP TABLE _ref_itin (LIKE "Itinerary" INCLUDING DEFAULTS);
\copy _ref_itin (itinerary_id, cruise_id, itinerary_name, start_date, end_date, itinerary_type, status, approved_at, created_at, updated_at, approval_inherited, content_modified_after_materialization, source_duration_nights, source_content_hash) FROM '${EXPORT_DIR}/08_itinerary.csv' CSV HEADER
INSERT INTO "Itinerary" (itinerary_id, cruise_id, itinerary_name, start_date, end_date, itinerary_type, status, approved_at, created_at, updated_at, approval_inherited, content_modified_after_materialization, source_duration_nights, source_content_hash)
SELECT itinerary_id, cruise_id, itinerary_name, start_date, end_date, itinerary_type, status, approved_at, created_at, updated_at, approval_inherited, content_modified_after_materialization, source_duration_nights, source_content_hash FROM _ref_itin ON CONFLICT (itinerary_id) DO NOTHING;

CREATE TEMP TABLE _ref_iday (LIKE "ItineraryDay" INCLUDING DEFAULTS);
\copy _ref_iday (itinerary_day_id, itinerary_id, day_number, date, day_type, ship_time_zone_id, description, day_role, source_day_description) FROM '${EXPORT_DIR}/09_itinerary_day.csv' CSV HEADER
INSERT INTO "ItineraryDay" (itinerary_day_id, itinerary_id, day_number, date, day_type, ship_time_zone_id, description, day_role, source_day_description)
SELECT itinerary_day_id, itinerary_id, day_number, date, day_type, ship_time_zone_id, description, day_role, source_day_description FROM _ref_iday ON CONFLICT (itinerary_day_id) DO NOTHING;

CREATE TEMP TABLE _ref_stop (LIKE "CruiseStop" INCLUDING DEFAULTS);
\copy _ref_stop (cruise_stop_id, itinerary_id, arrival_itinerary_day_id, departure_itinerary_day_id, port_id, destination_id, stop_order, planned_arrival, planned_departure, call_type, arrival_method, all_aboard_time, tender_transfer_minutes, status, notes, coordination_status) FROM '${EXPORT_DIR}/10_cruise_stop.csv' CSV HEADER
INSERT INTO "CruiseStop" (cruise_stop_id, itinerary_id, arrival_itinerary_day_id, departure_itinerary_day_id, port_id, destination_id, stop_order, planned_arrival, planned_departure, call_type, arrival_method, all_aboard_time, tender_transfer_minutes, status, notes, coordination_status)
SELECT cruise_stop_id, itinerary_id, arrival_itinerary_day_id, departure_itinerary_day_id, port_id, destination_id, stop_order, planned_arrival, planned_departure, call_type, arrival_method, all_aboard_time, tender_transfer_minutes, status, notes, coordination_status FROM _ref_stop ON CONFLICT (cruise_stop_id) DO NOTHING;

CREATE TEMP TABLE _ref_scat (LIKE "ServiceCategory" INCLUDING DEFAULTS);
\copy _ref_scat (service_category_id, category_code, category_name, parent_category_id, created_at, updated_at) FROM '${EXPORT_DIR}/11_service_category.csv' CSV HEADER
INSERT INTO "ServiceCategory" (service_category_id, category_code, category_name, parent_category_id, created_at, updated_at)
SELECT service_category_id, category_code, category_name, parent_category_id, created_at, updated_at FROM _ref_scat ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_svc (LIKE "Service" INCLUDING DEFAULTS);
\copy _ref_svc (service_id, service_code, service_name, description, service_type, price, currency_code, capacity, status, created_at, updated_at, service_category_id, unit_code, can_sell_independently, can_buy_pre_cruise, can_buy_onboard, requires_schedule, has_allowance, applicability_scope, requires_staff) FROM '${EXPORT_DIR}/12_service.csv' CSV HEADER
INSERT INTO "Service" (service_id, service_code, service_name, description, service_type, price, currency_code, capacity, status, created_at, updated_at, service_category_id, unit_code, can_sell_independently, can_buy_pre_cruise, can_buy_onboard, requires_schedule, has_allowance, applicability_scope, requires_staff)
SELECT service_id, service_code, service_name, description, service_type, price, currency_code, capacity, status, created_at, updated_at, service_category_id, unit_code, can_sell_independently, can_buy_pre_cruise, can_buy_onboard, requires_schedule, has_allowance, applicability_scope, requires_staff FROM _ref_svc ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_prod (LIKE "Product" INCLUDING DEFAULTS);
\copy _ref_prod (product_id, product_code, product_name, description, product_type, unit_price, currency_code, status, created_at, updated_at) FROM '${EXPORT_DIR}/13_product.csv' CSV HEADER
INSERT INTO "Product" (product_id, product_code, product_name, description, product_type, unit_price, currency_code, status, created_at, updated_at)
SELECT product_id, product_code, product_name, description, product_type, unit_price, currency_code, status, created_at, updated_at FROM _ref_prod ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_act (LIKE "OnboardActivity" INCLUDING DEFAULTS);
\copy _ref_act (onboard_activity_id, activity_code, activity_name, description, start_time, end_time, location, capacity, price, currency_code, status, created_at, updated_at, cruise_id, deck_id, category, meeting_point, catalog_entry, required_staff_count) FROM '${EXPORT_DIR}/14_onboard_activity.csv' CSV HEADER
INSERT INTO "OnboardActivity" (onboard_activity_id, activity_code, activity_name, description, start_time, end_time, location, capacity, price, currency_code, status, created_at, updated_at, cruise_id, deck_id, category, meeting_point, catalog_entry, required_staff_count)
SELECT onboard_activity_id, activity_code, activity_name, description, start_time, end_time, location, capacity, price, currency_code, status, created_at, updated_at, cruise_id, deck_id, category, meeting_point, catalog_entry, required_staff_count FROM _ref_act ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_tp (LIKE "TourPackage" INCLUDING DEFAULTS);
\copy _ref_tp (tour_package_id, package_code, package_name, description, package_type, price, currency_code, status, start_date, end_date, created_at, updated_at, commercial_model, max_sale_quantity, commercial_revision) FROM '${EXPORT_DIR}/15_tour_package.csv' CSV HEADER
INSERT INTO "TourPackage" (tour_package_id, package_code, package_name, description, package_type, price, currency_code, status, start_date, end_date, created_at, updated_at, commercial_model, max_sale_quantity, commercial_revision)
SELECT tour_package_id, package_code, package_name, description, package_type, price, currency_code, status, start_date, end_date, created_at, updated_at, commercial_model, max_sale_quantity, commercial_revision FROM _ref_tp ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_tps (LIKE "TourPackageService" INCLUDING DEFAULTS);
\copy _ref_tps (tour_package_id, service_id, benefit_type, quantity_limit, unit_code, discount_percent, owner_scope, usage_period, overage_policy) FROM '${EXPORT_DIR}/16_tour_package_service.csv' CSV HEADER
INSERT INTO "TourPackageService" (tour_package_id, service_id, benefit_type, quantity_limit, unit_code, discount_percent, owner_scope, usage_period, overage_policy)
SELECT tour_package_id, service_id, benefit_type, quantity_limit, unit_code, discount_percent, owner_scope, usage_period, overage_policy FROM _ref_tps
WHERE tour_package_id IN (SELECT tour_package_id FROM "TourPackage")
  AND service_id IN (SELECT service_id FROM "Service")
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_sup (LIKE "Supplier" INCLUDING DEFAULTS);
ALTER TABLE _ref_sup ALTER COLUMN contact_name DROP NOT NULL;
\copy _ref_sup (supplier_id, supplier_name, supplier_type, status, notes, created_at, updated_at, verification_status, verified_at, verification_notes, engagement_type) FROM '${EXPORT_DIR}/17_supplier.csv' CSV HEADER
INSERT INTO "Supplier" (supplier_id, supplier_name, supplier_type, contact_name, status, notes, created_at, updated_at, verification_status, verified_at, verification_notes, engagement_type)
SELECT supplier_id, supplier_name, supplier_type, COALESCE(contact_name, 'REDACTED-QA-REF'), status, notes, created_at, updated_at, verification_status, verified_at, verification_notes, engagement_type FROM _ref_sup ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_scap (LIKE "SupplierCapability" INCLUDING DEFAULTS);
\copy _ref_scap (supplier_id, capability) FROM '${EXPORT_DIR}/18_supplier_capability.csv' CSV HEADER
INSERT INTO "SupplierCapability" (supplier_id, capability) SELECT supplier_id, capability FROM _ref_scap ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_exc (LIKE "ShoreExcursion" INCLUDING DEFAULTS);
\copy _ref_exc (shore_excursion_id, excursion_code, excursion_name, supplier_id, start_time, planned_return_time, meeting_point, minimum_participants, maximum_capacity, price, currency_code, status, created_at, updated_at, port_id, is_mandatory, location_text, notes, destination_id, required_staff_count, description, estimated_duration_minutes, definition_status) FROM '${EXPORT_DIR}/19_shore_excursion.csv' CSV HEADER
INSERT INTO "ShoreExcursion" (shore_excursion_id, excursion_code, excursion_name, supplier_id, start_time, planned_return_time, meeting_point, minimum_participants, maximum_capacity, price, currency_code, status, created_at, updated_at, port_id, is_mandatory, location_text, notes, destination_id, required_staff_count, description, estimated_duration_minutes, definition_status)
SELECT shore_excursion_id, excursion_code, excursion_name, supplier_id, start_time, planned_return_time, meeting_point, minimum_participants, maximum_capacity, price, currency_code, status, created_at, updated_at, port_id, is_mandatory, location_text, notes, destination_id, required_staff_count, description, estimated_duration_minutes, definition_status FROM _ref_exc ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_con (LIKE "SupplierContract" INCLUDING DEFAULTS);
\copy _ref_con (contract_id, supplier_id, contract_code, version, previous_contract_id, status, valid_from, valid_to, signed_on, document_ref, terms, created_at, engagement_type) FROM '${EXPORT_DIR}/20_supplier_contract.csv' CSV HEADER
INSERT INTO "SupplierContract" (contract_id, supplier_id, contract_code, version, previous_contract_id, status, valid_from, valid_to, signed_on, document_ref, terms, created_by, created_at, engagement_type)
SELECT contract_id, supplier_id, contract_code, version, previous_contract_id, status, valid_from, valid_to, signed_on, COALESCE(NULLIF(document_ref,''), 'REDACTED-QA-REF'), COALESCE(NULLIF(terms,''), 'REDACTED-QA-REF'), (SELECT user_id FROM "User" ORDER BY user_id LIMIT 1), created_at, engagement_type FROM _ref_con
WHERE supplier_id IN (SELECT supplier_id FROM "Supplier")
  AND (previous_contract_id IS NULL OR previous_contract_id IN (SELECT contract_id FROM "SupplierContract") OR previous_contract_id IN (SELECT contract_id FROM _ref_con))
ON CONFLICT DO NOTHING;
SQL

if [[ -f "${EXPORT_DIR}/21_capacity_pool.csv" ]]; then
cat <<SQL >> "${IMPORT_SQL}"
CREATE TEMP TABLE _ref_pool (LIKE "SupplierWorkforceCapacityPool" INCLUDING DEFAULTS);
\copy _ref_pool (pool_id, supplier_id, pool_code, pool_name, workforce_group, max_concurrent_personnel, max_concurrent_packages, status, revision, created_at) FROM '${EXPORT_DIR}/21_capacity_pool.csv' CSV HEADER
INSERT INTO "SupplierWorkforceCapacityPool" (pool_id, supplier_id, pool_code, pool_name, workforce_group, max_concurrent_personnel, max_concurrent_packages, status, revision, created_at)
SELECT pool_id, supplier_id, pool_code, pool_name, workforce_group, max_concurrent_personnel, max_concurrent_packages, status, revision, created_at FROM _ref_pool ON CONFLICT (pool_id) DO NOTHING;
SQL
fi

cat <<SQL >> "${IMPORT_SQL}"
CREATE TEMP TABLE _ref_off (LIKE "SupplierContractOffering" INCLUDING DEFAULTS);
\copy _ref_off (${OFF_COLS}) FROM '${EXPORT_DIR}/22_contract_offering.csv' CSV HEADER
INSERT INTO "SupplierContractOffering" (${OFF_COLS})
SELECT ${OFF_COLS} FROM _ref_off
WHERE contract_id IN (SELECT contract_id FROM "SupplierContract")
  AND (service_id IS NULL OR service_id IN (SELECT service_id FROM "Service"))
  AND (activity_id IS NULL OR activity_id IN (SELECT onboard_activity_id FROM "OnboardActivity"))
  AND (excursion_id IS NULL OR excursion_id IN (SELECT shore_excursion_id FROM "ShoreExcursion"))
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_team (LIKE "SupplierWorkforceTeam" INCLUDING DEFAULTS);
\copy _ref_team (${TEAM_COLS}) FROM '${EXPORT_DIR}/23_workforce_team.csv' CSV HEADER
UPDATE _ref_team SET evidence = 'REDACTED-QA-REF' WHERE evidence IS NULL OR btrim(evidence) = '';
INSERT INTO "SupplierWorkforceTeam" (${TEAM_COLS})
SELECT ${TEAM_COLS} FROM _ref_team
WHERE supplier_id IN (SELECT supplier_id FROM "Supplier")
  AND (offering_id IS NULL OR offering_id IN (SELECT offering_id FROM "SupplierContractOffering"))
  AND (ship_id IS NULL OR ship_id IN (SELECT ship_id FROM "Ship"))
  AND (ship_type_id IS NULL OR ship_type_id IN (SELECT ship_type_id FROM "ShipType"))
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_wfreq (LIKE "ShipWorkforceRequirement" INCLUDING DEFAULTS);
\copy _ref_wfreq (requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope, max_service_passengers, min_crew, min_housekeeping, minimum_role_counts, credential_requirements, evidence, effective_from, effective_to, status, approved_at) FROM '${EXPORT_DIR}/24_workforce_requirement.csv' CSV HEADER
INSERT INTO "ShipWorkforceRequirement" (requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope, max_service_passengers, min_crew, min_housekeeping, minimum_role_counts, credential_requirements, evidence, effective_from, effective_to, status, approved_at)
SELECT requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope, max_service_passengers, min_crew, min_housekeeping, minimum_role_counts, credential_requirements, COALESCE(NULLIF(evidence,''), 'REDACTED-QA-REF'), effective_from, effective_to, status, approved_at FROM _ref_wfreq
WHERE (ship_id IS NULL OR ship_id IN (SELECT ship_id FROM "Ship"))
  AND (ship_type_id IS NULL OR ship_type_id IN (SELECT ship_type_id FROM "ShipType"))
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_user (LIKE "User" INCLUDING DEFAULTS);
\copy _ref_user (user_id, username, password_hash, email, status, user_type, created_at, updated_at) FROM '${EXPORT_DIR}/25_internal_users.csv' CSV HEADER
DO \$\$ BEGIN
  IF EXISTS (SELECT 1 FROM _ref_user WHERE password_hash NOT LIKE '!LOCKED-REF-NO-LOGIN:%') THEN
    RAISE EXCEPTION 'A03_SECURITY: Imported reference users must use locked non-login password sentinels';
  END IF;
  IF EXISTS (SELECT 1 FROM _ref_user r JOIN "User" u ON u.username = r.username WHERE u.user_id <> r.user_id) THEN
    RAISE EXCEPTION 'A03_CONFLICT: Imported reference username collides with an unrelated existing User';
  END IF;
END \$\$;
INSERT INTO "User" (user_id, username, password_hash, email, status, user_type, created_at, updated_at)
SELECT user_id, username, password_hash, email, status, user_type, created_at, updated_at FROM _ref_user ON CONFLICT (user_id) DO NOTHING;

CREATE TEMP TABLE _ref_urole (LIKE "UserRole" INCLUDING DEFAULTS);
\copy _ref_urole (user_id, role) FROM '${EXPORT_DIR}/26_internal_user_roles.csv' CSV HEADER
INSERT INTO "UserRole" (user_id, role) SELECT user_id, role FROM _ref_urole ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_emp (LIKE "Employee" INCLUDING DEFAULTS);
ALTER TABLE _ref_emp ALTER COLUMN created_by DROP NOT NULL;
\copy _ref_emp (employee_id, user_id, employee_code, full_name, department, position, status, created_at, updated_at, captain_profile_verified) FROM '${EXPORT_DIR}/27_employees.csv' CSV HEADER
INSERT INTO "Employee" (employee_id, user_id, employee_code, full_name, department, position, status, created_by, created_at, updated_at, captain_profile_verified)
SELECT employee_id, user_id, employee_code, full_name, department, position, status, COALESCE(created_by, user_id), created_at, updated_at, captain_profile_verified FROM _ref_emp
WHERE user_id IN (SELECT user_id FROM "User")
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_pos (LIKE "PosTerminal" INCLUDING DEFAULTS);
\copy _ref_pos (terminal_id, ship_id, area_object_id, terminal_code, terminal_name, secret_hash, permissions, enabled) FROM '${EXPORT_DIR}/28_pos_terminal.csv' CSV HEADER
INSERT INTO "PosTerminal" (terminal_id, ship_id, area_object_id, terminal_code, terminal_name, secret_hash, permissions, enabled)
SELECT terminal_id, ship_id, area_object_id, terminal_code, terminal_name, secret_hash, permissions, enabled FROM _ref_pos ON CONFLICT (terminal_id) DO NOTHING;

CREATE TEMP TABLE _ref_mdev (LIKE "MasterDataSourceEvidence" INCLUDING DEFAULTS);
\copy _ref_mdev (entity_kind, entity_code, source_kind, source_ref, assumption, captured_on) FROM '${EXPORT_DIR}/30_master_data_evidence.csv' CSV HEADER
INSERT INTO "MasterDataSourceEvidence" (entity_kind, entity_code, source_kind, source_ref, assumption, captured_on)
SELECT entity_kind, entity_code, source_kind, source_ref, assumption, captured_on FROM _ref_mdev ON CONFLICT DO NOTHING;

COMMIT;
SQL

echo "[FINAL-02] Executing single atomic reference import transaction into isolated QA '${LIVE_DB}'..."
PGOPTIONS="-c lock_timeout=5s -c statement_timeout=120s" \
  psql "${QA_DB_URL}" -X -v ON_ERROR_STOP=1 -f "${IMPORT_SQL}"

echo "[FINAL-02] Single-transaction atomic reference import committed cleanly into '${LIVE_DB}'."
