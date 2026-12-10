#!/usr/bin/env bash
# TASK 02: Controlled QA Reference Master Data Importer
# Consumes the verified export directory created by export-qa-reference-master-data.sh.
# - Strict isolated QA target allowlist + live current_database() verification
# - Verifies MANIFEST.sha256 checksums before any mutation
# - Verifies Flyway V64/V214 schema compatibility
# - Imports in exact foreign-key dependency order inside one atomic transaction
# - Preserves stable source IDs, keeps imported accounts locked (!LOCKED-REF-NO-LOGIN:*)
# - Idempotent via ON CONFLICT DO NOTHING (NO TRUNCATE, NO DROP SCHEMA CASCADE, NO overwrite of unrelated records)
# - Leaves casms_history_input and casms_workforce_input completely untouched.
set -euo pipefail

EXPORT_DIR="${1:-target/qa-reference-export}"
: "${QA_DB_URL:?QA_DB_URL (isolated QA PostgreSQL URL) is required}"

if [[ ! -d "${EXPORT_DIR}" || ! -f "${EXPORT_DIR}/MANIFEST.sha256" ]]; then
  echo "BLOCKED: Verified export directory or MANIFEST.sha256 not found in '${EXPORT_DIR}'." >&2
  exit 1
fi

# 1. Strict isolated QA host/database allowlist
if [[ ! "${QA_DB_URL}" =~ ^postgres(ql)?://[^@]*@(localhost|127\.0\.0\.1):([0-9]+)/(casms_qa|casms_uat|casms_hist|casms_demo)[a-zA-Z0-9_-]*(\?.*)?$ ]]; then
  echo "BLOCKED: QA_DB_URL does not satisfy isolated QA host/database allowlist." >&2
  exit 1
fi

# 2. Verify live target database identity & Flyway V64/V214 compatibility
LIVE_DB="$(psql "${QA_DB_URL}" -X -tAc "SELECT current_database();")"
if [[ ! "${LIVE_DB}" =~ ^casms[_-](qa|uat|hist|demo)[a-zA-Z0-9_-]*$ ]]; then
  echo "BLOCKED: Live database '${LIVE_DB}' is not an isolated QA/demo database." >&2
  exit 1
fi
LINEAGE_OK="$(psql "${QA_DB_URL}" -X -tAc "SELECT COUNT(*) FROM public.flyway_schema_history WHERE success AND version IN ('64','214');")"
if [[ "${LINEAGE_OK}" -lt 1 ]]; then
  echo "BLOCKED: Target database '${LIVE_DB}' does not have V64 or V214 workforce schema applied." >&2
  exit 1
fi

# 3. Verify MANIFEST.sha256 checksums
echo "[TASK 02] Verifying MANIFEST.sha256 checksums in '${EXPORT_DIR}'..."
(cd "${EXPORT_DIR}" && sha256sum -c MANIFEST.sha256)

# 4. Atomic FK-ordered idempotent import via temp staging tables (NO TRUNCATE, NO DROP SCHEMA CASCADE)
echo "[TASK 02] Importing verified reference master data into isolated QA '${LIVE_DB}'..."
PGOPTIONS="-c lock_timeout=5s -c statement_timeout=120s" \
psql "${QA_DB_URL}" -X -v ON_ERROR_STOP=1 <<SQL
BEGIN;

CREATE TEMP TABLE _ref_ship_type (LIKE "ShipType" INCLUDING DEFAULTS);
\copy _ref_ship_type (ship_type_id, type_code, type_name, active, model_key, asset_version, manifest_path, manufacturer_name, engine_type, total_capacity, total_decks, length_meters, beam_meters) FROM '${EXPORT_DIR}/01_ship_type.csv' CSV HEADER
INSERT INTO "ShipType" (ship_type_id, type_code, type_name, active, model_key, asset_version, manifest_path, manufacturer_name, engine_type, total_capacity, total_decks, length_meters, beam_meters)
SELECT ship_type_id, type_code, type_name, active, model_key, asset_version, manifest_path, manufacturer_name, engine_type, total_capacity, total_decks, length_meters, beam_meters FROM _ref_ship_type
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_ship (LIKE "Ship" INCLUDING DEFAULTS);
\copy _ref_ship (ship_id, ship_code, ship_name, status, total_capacity, total_decks, commission_date, created_at, updated_at, length_meters, beam_meters, deck_number_limit, manufacturer_name, origin, production_year, engine_type, ship_type_id, operational_profile, design_model_key, design_asset_version, design_manifest_path) FROM '${EXPORT_DIR}/02_ship.csv' CSV HEADER
INSERT INTO "Ship" (ship_id, ship_code, ship_name, status, total_capacity, total_decks, commission_date, created_at, updated_at, length_meters, beam_meters, deck_number_limit, manufacturer_name, origin, production_year, engine_type, ship_type_id, operational_profile, design_model_key, design_asset_version, design_manifest_path)
SELECT ship_id, ship_code, ship_name, status, total_capacity, total_decks, commission_date, created_at, updated_at, length_meters, beam_meters, deck_number_limit, manufacturer_name, origin, production_year, engine_type, ship_type_id, operational_profile, design_model_key, design_asset_version, design_manifest_path FROM _ref_ship
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_deck (LIKE "Deck" INCLUDING DEFAULTS);
\copy _ref_deck (deck_id, ship_id, deck_number, deck_name, created_at, updated_at, price_multiplier, service_level) FROM '${EXPORT_DIR}/03_deck.csv' CSV HEADER
INSERT INTO "Deck" (deck_id, ship_id, deck_number, deck_name, created_at, updated_at, price_multiplier, service_level)
SELECT deck_id, ship_id, deck_number, deck_name, created_at, updated_at, price_multiplier, service_level FROM _ref_deck
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_cabin (LIKE "Cabin" INCLUDING DEFAULTS);
\copy _ref_cabin (cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity, status, is_accessible, created_at, updated_at, minimum_occupancy, bed_count, bed_configuration, area_square_meters, balcony_area_square_meters, location_code, has_balcony, has_connecting_door, is_family_cabin, has_bathtub, has_separate_living_area, room_name) FROM '${EXPORT_DIR}/04_cabin.csv' CSV HEADER
INSERT INTO "Cabin" (cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity, status, is_accessible, created_at, updated_at, minimum_occupancy, bed_count, bed_configuration, area_square_meters, balcony_area_square_meters, location_code, has_balcony, has_connecting_door, is_family_cabin, has_bathtub, has_separate_living_area, room_name)
SELECT cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity, status, is_accessible, created_at, updated_at, minimum_occupancy, bed_count, bed_configuration, area_square_meters, balcony_area_square_meters, location_code, has_balcony, has_connecting_door, is_family_cabin, has_bathtub, has_separate_living_area, room_name FROM _ref_cabin
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_port (LIKE "Port" INCLUDING DEFAULTS);
\copy _ref_port (port_id, port_code, port_name, country_code, time_zone_id, latitude, longitude, status, created_at, updated_at, destination_id, description, location_type, domestic_region, coordinate_source) FROM '${EXPORT_DIR}/05_port.csv' CSV HEADER
INSERT INTO "Port" (port_id, port_code, port_name, country_code, time_zone_id, latitude, longitude, status, created_at, updated_at, destination_id, description, location_type, domestic_region, coordinate_source)
SELECT port_id, port_code, port_name, country_code, time_zone_id, latitude, longitude, status, created_at, updated_at, destination_id, description, location_type, domestic_region, coordinate_source FROM _ref_port
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_cruise (LIKE "Cruise" INCLUDING DEFAULTS);
\copy _ref_cruise (cruise_id, cruise_code, cruise_name, cruise_type, ship_id, departure_datetime, return_datetime, departure_port_id, return_port_id, expected_passenger_count, status, created_at, updated_at, revision, itinerary_mode, base_currency, sale_currency, private_regulation_revision) FROM '${EXPORT_DIR}/06_route_cruises.csv' CSV HEADER
INSERT INTO "Cruise" (cruise_id, cruise_code, cruise_name, cruise_type, ship_id, departure_datetime, return_datetime, departure_port_id, return_port_id, expected_passenger_count, status, created_at, updated_at, revision, itinerary_mode, base_currency, sale_currency, private_regulation_revision)
SELECT cruise_id, cruise_code, cruise_name, cruise_type, ship_id, departure_datetime, return_datetime, departure_port_id, return_port_id, expected_passenger_count, status, created_at, updated_at, revision, itinerary_mode, base_currency, sale_currency, private_regulation_revision FROM _ref_cruise
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_itinerary (LIKE "Itinerary" INCLUDING DEFAULTS);
\copy _ref_itinerary (itinerary_id, cruise_id, itinerary_name, start_date, end_date, itinerary_type, status, approved_at, created_at, updated_at, approval_inherited, content_modified_after_materialization, source_duration_nights, source_content_hash) FROM '${EXPORT_DIR}/07_itinerary.csv' CSV HEADER
INSERT INTO "Itinerary" (itinerary_id, cruise_id, itinerary_name, start_date, end_date, itinerary_type, status, approved_at, created_at, updated_at, approval_inherited, content_modified_after_materialization, source_duration_nights, source_content_hash)
SELECT itinerary_id, cruise_id, itinerary_name, start_date, end_date, itinerary_type, status, approved_at, created_at, updated_at, approval_inherited, content_modified_after_materialization, source_duration_nights, source_content_hash FROM _ref_itinerary
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_stop (LIKE "CruiseStop" INCLUDING DEFAULTS);
\copy _ref_stop (cruise_stop_id, itinerary_id, port_id, destination_id, stop_order, planned_arrival, planned_departure, call_type, arrival_method, all_aboard_time, tender_transfer_minutes, status, notes, coordination_status) FROM '${EXPORT_DIR}/08_cruise_stop.csv' CSV HEADER
INSERT INTO "CruiseStop" (cruise_stop_id, itinerary_id, port_id, destination_id, stop_order, planned_arrival, planned_departure, call_type, arrival_method, all_aboard_time, tender_transfer_minutes, status, notes, coordination_status)
SELECT cruise_stop_id, itinerary_id, port_id, destination_id, stop_order, planned_arrival, planned_departure, call_type, arrival_method, all_aboard_time, tender_transfer_minutes, status, notes, coordination_status FROM _ref_stop
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_wf_req (LIKE "ShipWorkforceRequirement" INCLUDING DEFAULTS);
\copy _ref_wf_req (requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope, max_service_passengers, min_crew, min_housekeeping, minimum_role_counts, credential_requirements, evidence, effective_from, effective_to, status, approved_at) FROM '${EXPORT_DIR}/09_workforce_requirement.csv' CSV HEADER
INSERT INTO "ShipWorkforceRequirement" (requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope, max_service_passengers, min_crew, min_housekeeping, minimum_role_counts, credential_requirements, evidence, effective_from, effective_to, status, approved_at)
SELECT requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope, max_service_passengers, min_crew, min_housekeeping, minimum_role_counts, credential_requirements, evidence, effective_from, effective_to, status, approved_at FROM _ref_wf_req
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_supplier (LIKE "Supplier" INCLUDING DEFAULTS);
\copy _ref_supplier (supplier_id, supplier_name, supplier_type, status, notes, created_at, updated_at, verification_status, verified_at, verification_notes, engagement_type) FROM '${EXPORT_DIR}/10_supplier.csv' CSV HEADER
INSERT INTO "Supplier" (supplier_id, supplier_name, supplier_type, status, notes, created_at, updated_at, verification_status, verified_at, verification_notes, engagement_type)
SELECT supplier_id, supplier_name, supplier_type, status, notes, created_at, updated_at, verification_status, verified_at, verification_notes, engagement_type FROM _ref_supplier
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_sup_cap (LIKE "SupplierCapability" INCLUDING DEFAULTS);
\copy _ref_sup_cap (supplier_id, capability) FROM '${EXPORT_DIR}/11_supplier_capability.csv' CSV HEADER
INSERT INTO "SupplierCapability" (supplier_id, capability) SELECT supplier_id, capability FROM _ref_sup_cap
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_contract (LIKE "SupplierContract" INCLUDING DEFAULTS);
\copy _ref_contract (contract_id, supplier_id, contract_code, version, previous_contract_id, status, valid_from, valid_to, signed_on, document_ref, terms, created_at, engagement_type) FROM '${EXPORT_DIR}/12_supplier_contract.csv' CSV HEADER
INSERT INTO "SupplierContract" (contract_id, supplier_id, contract_code, version, previous_contract_id, status, valid_from, valid_to, signed_on, document_ref, terms, created_at, engagement_type)
SELECT contract_id, supplier_id, contract_code, version, previous_contract_id, status, valid_from, valid_to, signed_on, document_ref, terms, created_at, engagement_type FROM _ref_contract
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_pool (LIKE "SupplierWorkforceCapacityPool" INCLUDING DEFAULTS);
\copy _ref_pool (pool_id, supplier_id, pool_code, pool_name, workforce_group, max_concurrent_personnel, max_concurrent_packages, status, revision, created_at) FROM '${EXPORT_DIR}/13_capacity_pool.csv' CSV HEADER
INSERT INTO "SupplierWorkforceCapacityPool" (pool_id, supplier_id, pool_code, pool_name, workforce_group, max_concurrent_personnel, max_concurrent_packages, status, revision, created_at)
SELECT pool_id, supplier_id, pool_code, pool_name, workforce_group, max_concurrent_personnel, max_concurrent_packages, status, revision, created_at FROM _ref_pool
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_offering (LIKE "SupplierContractOffering" INCLUDING DEFAULTS);
\copy _ref_offering (offering_id, contract_id, offering_code, service_id, activity_id, excursion_id, workforce_position, ship_id, area_id, unit, unit_cost, currency, max_quantity, terms, cost_component, fulfillment_mode, menu_goods_included_in_contract, retired_at, retired_reason, workforce_group, workforce_package_name, headcount_per_package, role_counts, shared_pool_id, max_concurrent_personnel, package_revision, package_status) FROM '${EXPORT_DIR}/14_contract_offering.csv' CSV HEADER
INSERT INTO "SupplierContractOffering" (offering_id, contract_id, offering_code, service_id, activity_id, excursion_id, workforce_position, ship_id, area_id, unit, unit_cost, currency, max_quantity, terms, cost_component, fulfillment_mode, menu_goods_included_in_contract, retired_at, retired_reason, workforce_group, workforce_package_name, headcount_per_package, role_counts, shared_pool_id, max_concurrent_personnel, package_revision, package_status)
SELECT offering_id, contract_id, offering_code, service_id, activity_id, excursion_id, workforce_position, ship_id, area_id, unit, unit_cost, currency, max_quantity, terms, cost_component, fulfillment_mode, menu_goods_included_in_contract, retired_at, retired_reason, workforce_group, workforce_package_name, headcount_per_package, role_counts, shared_pool_id, max_concurrent_personnel, package_revision, package_status FROM _ref_offering
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_team (LIKE "SupplierWorkforceTeam" INCLUDING DEFAULTS);
\copy _ref_team (team_id, supplier_id, team_code, team_name, team_type, offering_id, ship_type_id, ship_id, traffic_scope, min_passengers, max_passengers, max_cabins, min_trip_days, max_trip_days, planned_headcount, role_counts, pricing_unit, reference_unit_cost_vnd, cost_component, status, evidence, source_url, revision, created_at, shared_pool_id, max_concurrent_packages, max_concurrent_personnel) FROM '${EXPORT_DIR}/15_workforce_team.csv' CSV HEADER
INSERT INTO "SupplierWorkforceTeam" (team_id, supplier_id, team_code, team_name, team_type, offering_id, ship_type_id, ship_id, traffic_scope, min_passengers, max_passengers, max_cabins, min_trip_days, max_trip_days, planned_headcount, role_counts, pricing_unit, reference_unit_cost_vnd, cost_component, status, evidence, source_url, revision, created_at, shared_pool_id, max_concurrent_packages, max_concurrent_personnel)
SELECT team_id, supplier_id, team_code, team_name, team_type, offering_id, ship_type_id, ship_id, traffic_scope, min_passengers, max_passengers, max_cabins, min_trip_days, max_trip_days, planned_headcount, role_counts, pricing_unit, reference_unit_cost_vnd, cost_component, status, evidence, source_url, revision, created_at, shared_pool_id, max_concurrent_packages, max_concurrent_personnel FROM _ref_team
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_user (LIKE "User" INCLUDING DEFAULTS);
\copy _ref_user (user_id, username, password_hash, email, status, user_type, created_at, updated_at) FROM '${EXPORT_DIR}/16_internal_users.csv' CSV HEADER
-- Enforce non-loginable sentinel on imported reference accounts
DO \$\$ BEGIN
  IF EXISTS (SELECT 1 FROM _ref_user WHERE password_hash NOT LIKE '!LOCKED-REF-NO-LOGIN:%') THEN
    RAISE EXCEPTION 'BLOCKED: Imported reference users must use locked non-login password sentinels';
  END IF;
END \$\$;
INSERT INTO "User" (user_id, username, password_hash, email, status, user_type, created_at, updated_at)
SELECT user_id, username, password_hash, email, status, user_type, created_at, updated_at FROM _ref_user
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_user_role (LIKE "UserRole" INCLUDING DEFAULTS);
\copy _ref_user_role (user_id, role) FROM '${EXPORT_DIR}/17_internal_user_roles.csv' CSV HEADER
INSERT INTO "UserRole" (user_id, role) SELECT user_id, role FROM _ref_user_role
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_md_ev (LIKE "MasterDataSourceEvidence" INCLUDING DEFAULTS);
\copy _ref_md_ev (entity_kind, entity_code, source_kind, source_ref, assumption, captured_on) FROM '${EXPORT_DIR}/19_master_data_evidence.csv' CSV HEADER
INSERT INTO "MasterDataSourceEvidence" (entity_kind, entity_code, source_kind, source_ref, assumption, captured_on)
SELECT entity_kind, entity_code, source_kind, source_ref, assumption, captured_on FROM _ref_md_ev
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_tour_pkg (LIKE "TourPackage" INCLUDING DEFAULTS);
\copy _ref_tour_pkg (tour_package_id, package_code, package_name, description, package_type, price, currency_code, status, start_date, end_date, created_at, updated_at, commercial_model, max_sale_quantity, commercial_revision) FROM '${EXPORT_DIR}/20_tour_package.csv' CSV HEADER
INSERT INTO "TourPackage" (tour_package_id, package_code, package_name, description, package_type, price, currency_code, status, start_date, end_date, created_at, updated_at, commercial_model, max_sale_quantity, commercial_revision)
SELECT tour_package_id, package_code, package_name, description, package_type, price, currency_code, status, start_date, end_date, created_at, updated_at, commercial_model, max_sale_quantity, commercial_revision FROM _ref_tour_pkg
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_svc_cat (LIKE "ServiceCategory" INCLUDING DEFAULTS);
\copy _ref_svc_cat (service_category_id, category_code, category_name, parent_category_id, created_at, updated_at) FROM '${EXPORT_DIR}/21_service_category.csv' CSV HEADER
INSERT INTO "ServiceCategory" (service_category_id, category_code, category_name, parent_category_id, created_at, updated_at)
SELECT service_category_id, category_code, category_name, parent_category_id, created_at, updated_at FROM _ref_svc_cat
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_svc (LIKE "Service" INCLUDING DEFAULTS);
\copy _ref_svc (service_id, service_code, service_name, description, service_type, price, currency_code, capacity, status, created_at, updated_at, service_category_id, unit_code, can_sell_independently, can_buy_pre_cruise, can_buy_onboard, requires_schedule, has_allowance, applicability_scope, requires_staff) FROM '${EXPORT_DIR}/22_service.csv' CSV HEADER
INSERT INTO "Service" (service_id, service_code, service_name, description, service_type, price, currency_code, capacity, status, created_at, updated_at, service_category_id, unit_code, can_sell_independently, can_buy_pre_cruise, can_buy_onboard, requires_schedule, has_allowance, applicability_scope, requires_staff)
SELECT service_id, service_code, service_name, description, service_type, price, currency_code, capacity, status, created_at, updated_at, service_category_id, unit_code, can_sell_independently, can_buy_pre_cruise, can_buy_onboard, requires_schedule, has_allowance, applicability_scope, requires_staff FROM _ref_svc
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_prod (LIKE "Product" INCLUDING DEFAULTS);
\copy _ref_prod (product_id, product_code, product_name, description, product_type, unit_price, currency_code, status, created_at, updated_at) FROM '${EXPORT_DIR}/23_product.csv' CSV HEADER
INSERT INTO "Product" (product_id, product_code, product_name, description, product_type, unit_price, currency_code, status, created_at, updated_at)
SELECT product_id, product_code, product_name, description, product_type, unit_price, currency_code, status, created_at, updated_at FROM _ref_prod
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_act (LIKE "OnboardActivity" INCLUDING DEFAULTS);
\copy _ref_act (onboard_activity_id, activity_code, activity_name, description, start_time, end_time, location, capacity, price, currency_code, status, created_at, updated_at, cruise_id, deck_id, category, meeting_point, catalog_entry, required_staff_count) FROM '${EXPORT_DIR}/24_onboard_activity.csv' CSV HEADER
INSERT INTO "OnboardActivity" (onboard_activity_id, activity_code, activity_name, description, start_time, end_time, location, capacity, price, currency_code, status, created_at, updated_at, cruise_id, deck_id, category, meeting_point, catalog_entry, required_staff_count)
SELECT onboard_activity_id, activity_code, activity_name, description, start_time, end_time, location, capacity, price, currency_code, status, created_at, updated_at, cruise_id, deck_id, category, meeting_point, catalog_entry, required_staff_count FROM _ref_act
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_exc (LIKE "ShoreExcursion" INCLUDING DEFAULTS);
\copy _ref_exc (shore_excursion_id, excursion_code, excursion_name, supplier_id, start_time, planned_return_time, meeting_point, minimum_participants, maximum_capacity, price, currency_code, status, created_at, updated_at, port_id, is_mandatory, location_text, notes, destination_id, required_staff_count, description, estimated_duration_minutes, definition_status) FROM '${EXPORT_DIR}/25_shore_excursion.csv' CSV HEADER
INSERT INTO "ShoreExcursion" (shore_excursion_id, excursion_code, excursion_name, supplier_id, start_time, planned_return_time, meeting_point, minimum_participants, maximum_capacity, price, currency_code, status, created_at, updated_at, port_id, is_mandatory, location_text, notes, destination_id, required_staff_count, description, estimated_duration_minutes, definition_status)
SELECT shore_excursion_id, excursion_code, excursion_name, supplier_id, start_time, planned_return_time, meeting_point, minimum_participants, maximum_capacity, price, currency_code, status, created_at, updated_at, port_id, is_mandatory, location_text, notes, destination_id, required_staff_count, description, estimated_duration_minutes, definition_status FROM _ref_exc
ON CONFLICT DO NOTHING;

CREATE TEMP TABLE _ref_pos (LIKE "PosTerminal" INCLUDING DEFAULTS);
\copy _ref_pos (terminal_id, ship_id, area_object_id, terminal_code, terminal_name, secret_hash, permissions, enabled) FROM '${EXPORT_DIR}/26_pos_terminal.csv' CSV HEADER
INSERT INTO "PosTerminal" (terminal_id, ship_id, area_object_id, terminal_code, terminal_name, secret_hash, permissions, enabled)
SELECT terminal_id, ship_id, area_object_id, terminal_code, terminal_name, secret_hash, permissions, enabled FROM _ref_pos
ON CONFLICT DO NOTHING;

COMMIT;
SQL

echo "[TASK 02] Reference master data imported atomically into '${LIVE_DB}'. Historical & Workforce staging schemas untouched."
