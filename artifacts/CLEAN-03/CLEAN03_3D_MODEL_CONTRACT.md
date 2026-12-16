# CLEAN-03 3D Model & Asset Contract

## 1. Authority & Immutability
- **ADMIN** owns `POST /api/ship-models`, `POST /api/ship-models/import-bundle`, `POST /api/ship-models/{id}/versions`, `POST /api/ship-models/{id}/versions/import-bundle`, and `POST /api/ship-models/{id}/retire`.
- Published `ACTIVE` model versions, decks (`ship_model_deck`), areas (`ship_model_area`), cabins (`ship_model_cabin`), and binary assets (`ship_model_asset_blob`, `ship_model_version_asset`) are strictly immutable. Geometry edits require creating a new model version.
- Model retirement (`POST /api/ship-models/{id}/retire`) is blocked (`409`) if any non-decommissioned ship or any `DRAFT`/`PENDING_APPROVAL`/`APPROVED`/`IN_PROGRESS` cruise references any version of that model.

## 2. Binary Asset & Manifest Validation
- ZIP bundle limits: max 100 entries, max 64 MiB uncompressed, path traversal rejected.
- GLB 2.0 validation: magic `glTF`, version `2`, 4-byte chunk alignment, JSON + optional BIN chunk bounds, self-contained only (external URIs rejected), reachable scene graph traversal (cycles and duplicate node names rejected), every manifest deck/area/cabin code verified against reachable scene nodes, actual binary SHA-256 computed and cross-checked.
- JSON-only models explicitly return `binaryAssetAvailable = false` and `assetUrl = null`.

## 3. Canonical Ship 3D Binding Endpoint (`GET /api/ships/{id}/model-binding`)
Returns a single FE-ready payload:
- Model metadata: `shipId`, `shipCode`, `modelId`, `modelCode`, `modelVersionId`, `version`, `binaryAssetAvailable`, `assetUrl`, `coordinateSystem`, `coordinateUnit`, `modelUnitsPerMeter`.
- `mappingCompleteness`: `deckCount`, `areaCount`, `modelCabinCount`, `boundPhysicalCabinCount`, `totalPhysicalCabinCount`, `sceneNodeCount`, `binaryAssetAvailable`.
- `decks[]`: ordered by `ordinal`.
- `areas[]`: `shipAreaId`, `modelAreaId`, `modelAreaCode` (stable 3D node ID), `deckCode`, `name`, `areaType`, `modelCapacity`, `operatingCapacity`, `exclusiveOccupancy`, `status`, `geometry`.
- `cabins[]`: `shipCabinId`, `code`, `modelCabinCode` (stable 3D node ID via composite FK), `deckCode`, `cabinTypeId`, `cabinTypeCode`, `minOccupancy`, `maxOccupancy`, `status`, `geometry`.
