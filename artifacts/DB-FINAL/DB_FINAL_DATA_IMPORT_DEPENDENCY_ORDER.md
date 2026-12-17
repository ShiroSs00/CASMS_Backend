# DB-FINAL DATA-01 Topological Import Dependency Order

Computed directly from live PostgreSQL 17.12 FK graph (`DB_FINAL_RELATIONSHIP_MATRIX.csv`, 98 base tables in `casms_core`).
Import strictly in Wave order (Wave 0 -> Wave N) inside controlled transactions; always take a pre-import backup via `be01a/database/backup.*`.

## Wave 0 (2 tables)
- `casms_core.app_user`
- `casms_core.identity_write_lock`

## Wave 1 (14 tables)
- `casms_core.cabin_type`
- `casms_core.catalog_event`
- `casms_core.cruise_template`
- `casms_core.fleet_capability`
- `casms_core.identity_verification_challenge`
- `casms_core.inspection_checklist_template`
- `casms_core.passenger_profile`
- `casms_core.port`
- `casms_core.regulation`
- `casms_core.ship_model`
- `casms_core.ship_model_asset_blob`
- `casms_core.supplier`
- `casms_core.user_invite`
- `casms_core.weather_bulletin`

## Wave 2 (9 tables)
- `casms_core.cruise_template_version`
- `casms_core.destination`
- `casms_core.inspection_checklist_template_item`
- `casms_core.offering`
- `casms_core.product`
- `casms_core.ship_model_version`
- `casms_core.supplier_account`
- `casms_core.supplier_capability`
- `casms_core.supplier_contract`

## Wave 3 (7 tables)
- `casms_core.contract_offering`
- `casms_core.ship`
- `casms_core.ship_model_deck`
- `casms_core.ship_model_version_asset`
- `casms_core.shore_offering_terms`
- `casms_core.supplier_menu`
- `casms_core.supplier_team`

## Wave 4 (7 tables)
- `casms_core.cruise`
- `casms_core.pos_device`
- `casms_core.route_leg_version`
- `casms_core.ship_manager_assignment`
- `casms_core.ship_model_area`
- `casms_core.ship_model_cabin`
- `casms_core.supplier_menu_item`

## Wave 5 (17 tables)
- `casms_core.cruise_cabin_price`
- `casms_core.cruise_cost`
- `casms_core.cruise_lifecycle_event`
- `casms_core.cruise_manager`
- `casms_core.cruise_port`
- `casms_core.cruise_regulation`
- `casms_core.cruise_review_event`
- `casms_core.cruise_sync_state`
- `casms_core.cruise_team`
- `casms_core.itinerary_change_audit`
- `casms_core.pos_device_credential`
- `casms_core.pos_device_offering_scope`
- `casms_core.service_package`
- `casms_core.ship_area`
- `casms_core.ship_cabin`
- `casms_core.ship_inspection`
- `casms_core.supplier_settlement`

## Wave 6 (12 tables)
- `casms_core.actual_stop_event`
- `casms_core.booking`
- `casms_core.cruise_cabin`
- `casms_core.cruise_cost_history`
- `casms_core.cruise_leg`
- `casms_core.fleet_maintenance_block`
- `casms_core.offering_placement`
- `casms_core.pos_placement`
- `casms_core.ship_inspection_item`
- `casms_core.shore_trip_confirmation`
- `casms_core.supplier_settlement_line`
- `casms_core.supplier_settlement_payment`

## Wave 7 (10 tables)
- `casms_core.booking_audit_log`
- `casms_core.booking_package_snapshot`
- `casms_core.booking_room`
- `casms_core.cruise_offering`
- `casms_core.email_notification_outbox`
- `casms_core.offline_operational_snapshot`
- `casms_core.passenger_provisioning_task`
- `casms_core.payment_instruction`
- `casms_core.payment_provider_event`
- `casms_core.weather_reference`

## Wave 8 (7 tables)
- `casms_core.booking_offering_snapshot`
- `casms_core.booking_passenger`
- `casms_core.offering_window`
- `casms_core.offline_session`
- `casms_core.payment_reconciliation`
- `casms_core.service_package_offering`
- `casms_core.verified_bank_transaction`

## Wave 9 (7 tables)
- `casms_core.booking_passenger_account_link`
- `casms_core.cruise_sync_source`
- `casms_core.offline_event_inbox`
- `casms_core.passenger_checkin_event`
- `casms_core.passenger_entitlement`
- `casms_core.passenger_qr_credential`
- `casms_core.weather_review`

## Wave 10 (4 tables)
- `casms_core.activity_attendance`
- `casms_core.cruise_sync_audit_event`
- `casms_core.service_usage_event`
- `casms_core.weather_alert`

## Wave 11 (2 tables)
- `casms_core.service_usage_item`
- `casms_core.service_usage_reversal`
