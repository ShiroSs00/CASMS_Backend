# CASMS — FLEET-STANDARD-01 3D Model Import & QA Verification

## 1. Empirical Java Importer Verification (`ShipModelCandidateZipImporterTest`)
Both real candidate ZIP bundles from `CASMS_FLEET_STANDARD_01_INPUTS.zip` were parsed and verified directly through `com.casms.coreiam.ShipModelBundleImporter.parseAndVerifyBundle(...)` (Java 21, 1.546s, **2/2 PASS**, zero OOM, within 64 MiB limit):

| Model Code | ZIP Size | GLB Size | Decks | Areas | Cabins | Reachable Scene Nodes | GLB SHA-256 | Java Importer Result |
|---|---:|---:|---:|---:|---:|---:|---|---|
| `BHAYA_SOUL` | 35,647,329 B (~34.0 MiB) | 45,200,260 B | 4 | 7 | 20 | 1,046 | `aa2c006beea821c9a660ef24d4154fc732ea5335f7101776e896917759fc2d3d` | **PASS** |
| `CAPELLA_CRUISE` | 5,471,626 B (~5.2 MiB) | 8,359,532 B | 6 | 11 | 29 | 538 | `6a042ceb9139cee441ef0493eb78af8995d90d8d36aeefe63c2334292e8fc852` | **PASS** |

## 2. Negative Importer Guards Verified
- Missing `manifest.json` at archive root → rejected `400 MANIFEST_MISSING`.
- Empty / oversized > 64 MiB archive → rejected `400 ZIP_EMPTY_OR_TOO_LARGE`.
- Binary GLB asset download (`GET /api/ship-models/{id}/versions/{versionId}/asset`) verified with `ETag`, `model/gltf-binary`, and RBAC authorization in `PostgresFleetStandard01Test`.

## 3. Pending Client / Mobile QA (`CLIENT_TEST_PENDING`)
- `EXT_texture_webp` rendering & peak memory on real Android/iOS devices (e.g. Pixel 8 / iPhone) is **not yet tested** (`ASSET_MOBILE_DECODER_PASS = PENDING`).
- `passenger_safe` remains `false` by default until visual/mobile QA sign-off.
- Binary candidate ZIPs are NOT committed to Git (FS-01.4 hygiene).
