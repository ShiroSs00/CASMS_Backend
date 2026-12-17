# SC-BE08: Weather Provider Correctness & Provenance Contract

- **Repaired `WeatherProviderAdapter.java`**:
  - Selects the exact hourly array index matching `forecastValidAt` truncated to hour in `Asia/Ho_Chi_Minh` (fixes prior index-0 defect).
  - Supports both Open-Meteo Marine (`wave_height`, `wave_direction`, `wave_period`, 7-day horizon) and Open-Meteo Forecast (`precipitation`, `rain`, `showers`, `weather_code`, `wind_speed_10m`, `wind_gusts_10m`, `visibility`, with explicit `PRECEDING_HOUR_SUM` semantics).
  - Never substitutes `0.0` for missing/null elements; returns `UNAVAILABLE` if no valid values exist for the target hour.
  - `forecastIssuedAt` reflects actual provider-reported model run/issue time or `null` (NEVER stamped with `fetchedAt`).
  - Live HTTP disabled by default (`casms.weather.open-meteo.enabled=false`); zero live network dependency in CI.
- **Provenance Separation**:
  - `source_origin`: `MANUAL_USER` (human actor required) vs `SYSTEM_JOB` (`created_by IS NULL`) vs `OFFICIAL_MANUAL_INGEST`.
  - `source_classification`: `MODEL_FORECAST` vs `OFFICIAL_BULLETIN`.
  - `coverage_scope`: `PORT_ONLY` (honest default when no verified maritime leg geometry exists) vs `PORT_AND_VERIFIED_LEG` vs `REGION_BULLETIN`.
- **Official Bulletins**: Because no live NCHMF API is verified, OPS can manually ingest versioned official bulletins (`POST /api/ops/weather-bulletins`, `ingestion_mode = MANUAL_INGESTION`) and retract them (`POST /api/ops/weather-bulletins/{id}/retract`). Flag `OFFICIAL_WEATHER_WARNING_FEED_CONFIGURATION_REQUIRED` preserved.
