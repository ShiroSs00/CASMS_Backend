# SC-BE05 & SC-BE06 Disposition Report

- **SC-BE05 (Model Cabin Candidates)**: Implemented minimal read projection `GET /api/ships/{id}/model-cabin-candidates` returning `modelCabinCode`, `name`, `deckCode`, `bound`, `boundShipCabinId`, `boundPhysicalCode`, `boundCabinTypeId`, `boundStatus`. Optional batch cabin provisioning is **explicitly DEFERRED for MVP** — single cabin creation with candidate selection satisfies Ship Manager workflow without introducing partial-failure bulk complexity.
- **SC-BE06 (POS Device Type References)**: Preserved extensible `varchar(60)` storage on `pos_device.device_type` (no destructive enum lock-in or legacy coercion) and exposed canonical reference endpoint `GET /api/pos-device-types` (`TABLET_POS`, `HANDHELD_POS`, `COUNTER_POS`, `KIOSK_POS`).
