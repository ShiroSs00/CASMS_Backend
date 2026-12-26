# FLEET-STANDARD-02 — Canonical 3D Ship Model Import Verification (FS02-A)

## 1. Verified Candidate Packages (Unmodified Original ZIPs)

| Model Code | Candidate ZIP | Size | Decks | Areas | Cabins | Scene Nodes | GLB SHA-256 | Java Importer Verification |
|---|---|---:|---:|---:|---:|---:|---|---|
| `BHAYA_SOUL` | `BHAYA_SOUL_CASMS_IMPORT_CANDIDATE.zip` | 35.6 MiB | `4` | `7` | `20` | `1,046` | `aa2c006b...` | `ShipModelCandidateZipImporterTest` **PASS** |
| `CAPELLA_CRUISE` | `CAPELLA_CRUISE_CASMS_IMPORT_CANDIDATE.zip` | 5.4 MiB | `6` | `11` | `29` | `538` | `6a042ceb...` | `ShipModelCandidateZipImporterTest` **PASS** |

## 2. Structural & Non-Fabrication Guarantees

- **Zero synthetic cabin fabrication:** `CAPELLA_CRUISE` strictly preserves its **29 physical model cabins** (`R.101–R.110`, `R.201–R.208`, `R.301–R.311`). No synthetic 30th cabin was fabricated despite marketing brochures referencing 30 suites on the real vessel.
- **Preserved geometry & metadata:** All deck codes (`D01_MAIN..D04_SUN`, `D00_CLUB..D05_SUN`), 18 area codes (`7 + 11`), 49 model cabin codes (`20 + 29`), coordinate system (`MODEL_LOCAL`, `METER`), and GLB binary checksums are preserved byte-identical.
- **Asset ownership & immutability:** Verified via `ship_model_asset_blob` + `ship_model_version_asset` (`guard_immutable_model_asset()` trigger + ETag download).
- **Real-device Mobile QA:** WebP texture rendering on real iOS/Android devices remains `CLIENT_TEST_PENDING`.
