# DB-FINAL Entity Relationship Diagrams (`casms_core`, V40 / B40)

```mermaid
erDiagram
    app_user ||--o{ supplier_account : binds
    supplier ||--o{ supplier_contract : signs
    supplier ||--o{ supplier_offering : offers
    supplier_contract ||--o{ contract_offering : rates
    supplier_contract ||--o{ supplier_team : workforce_packages
    ship_model ||--o{ ship_model_version : versions
    ship_model_version ||--o{ ship : instantiates
    ship ||--o{ ship_cabin : physical_cabins
    ship ||--o{ ship_area : physical_areas
    ship ||--o{ offering_placement : onboard_availability
    port ||--o{ destination : shore_locations
    port ||--o{ route_leg_version : directional_legs
    cruise_template ||--o{ cruise_template_version : versions
    ship ||--o{ cruise : operates
    cruise ||--o{ cruise_port : stops
    cruise ||--o{ cruise_leg : legs
    cruise ||--o{ cruise_offering : commercial_and_internal
    cruise_offering ||--o{ offering_window : scheduled_windows
    cruise ||--o{ weather_reference : forecasts
    cruise ||--o{ weather_review : human_reviews
    cruise ||--o{ weather_alert : ops_alerts
    weather_bulletin ||--o{ weather_alert : official_impacts
    cruise ||--o{ booking : reservations
    booking ||--o{ booking_passenger : travelers
    booking ||--o{ passenger_entitlement : benefits
    cruise ||--o{ cruise_sync_state : offline_closure
    cruise ||--o{ supplier_settlement : financial_settlement
```
