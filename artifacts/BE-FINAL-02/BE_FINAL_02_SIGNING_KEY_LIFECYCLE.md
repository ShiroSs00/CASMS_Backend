# CASMS BE-FINAL-02 — Ed25519 Snapshot Signing Key Lifecycle & Rotation

## 1. Key Architecture (`SnapshotSigningKeyProvider.java`)
- **Active Signing Key**: Exactly one active Ed25519 keypair (`keyId`, PKCS#8 DER private key, X.509 SPKI DER public key). Startup performs a cryptographic sign+verify self-check to guarantee private and public keys match.
- **Verification Keyring**: Immutable `Map<String, PublicKey>` indexed by `signing_key_id`, containing the active public key plus any retired trusted public keys configured via `COREIAM_OFFLINE_SNAPSHOT_TRUSTED_PUBLIC_KEYS` (`keyId1=spkiB64,keyId2=spkiB64`).
- **Fail-Closed Policy**:
  - `staging` and `prod` profiles reject missing active keys (ephemeral key generation is strictly limited to local dev/test profiles).
  - Unknown `signing_key_id` or mismatched keypairs fail closed.
  - Legacy V35 `HMAC-SHA256` verification remains preserved exclusively for historical V35 snapshots.

## 2. Backward-Compatible Public Key Endpoint
- `GET /api/offline/snapshots/public-key` retains all existing top-level fields (`keyId`, `algorithm`, `format`, `publicKeyBase64`) and adds `trustedKeys: [{keyId, algorithm, format, publicKeyBase64, active}]` so offline POS clients can verify snapshots signed by retired keys during rotation windows. Private keys are never exposed.

## 3. Zero-Downtime Rotation Procedure
1. Generate new Ed25519 keypair `K_new` (`keyId = casms-ed25519-YYYY-qN`).
2. Move previous active public key `K_old` into `COREIAM_OFFLINE_SNAPSHOT_TRUSTED_PUBLIC_KEYS` (`K_old_id=<K_old_spkiB64>`).
3. Configure `K_new` as active `KEY_ID` / `PRIVATE_KEY` / `PUBLIC_KEY` and restart Backend.
4. In-flight snapshots signed by `K_old` continue verifying cleanly during the upload grace window while all newly issued snapshots are signed by `K_new`.
5. After all voyages referencing `K_old` have closed sync and retention windows expire, remove `K_old` from `TRUSTED_PUBLIC_KEYS`.
