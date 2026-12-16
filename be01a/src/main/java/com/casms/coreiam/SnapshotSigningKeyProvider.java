package com.casms.coreiam;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * BE-FINAL-02 (BEF01-P1-02): Asymmetric Ed25519 snapshot signer & verification keyring.
 * - Maintains exactly one active signing keypair (with cryptographic private/public match check at startup).
 * - Maintains a verification keyring indexed by signing_key_id supporting retired trusted public keys
 *   so in-flight offline snapshots remain verifiable across backend restarts and key rotation.
 * - Fails closed in 'staging' and 'prod'/'production' profiles if persistent active keys are missing or invalid.
 * - Never exposes private keys to POS or Mobile clients.
 */
@Component
class SnapshotSigningKeyProvider {
    static final String ALGORITHM = "Ed25519";
    static final String PUBLIC_KEY_FORMAT = "X.509-SPKI-DER-BASE64";

    record TrustedKeyEntry(String keyId, String algorithm, String format, String publicKeyBase64, boolean active) {}

    private final String keyId;
    private final PrivateKey privateKey;
    private final PublicKey publicKey;
    private final String publicKeyBase64;
    private final Map<String, PublicKey> verificationKeyring;
    private final List<TrustedKeyEntry> trustedKeys;
    private final boolean ephemeralDevelopmentKey;

    SnapshotSigningKeyProvider(
            Environment env,
            @Value("${coreiam.offline.snapshot-signing-key-id:casms-ed25519-v1}") String keyId,
            @Value("${coreiam.offline.snapshot-signing-private-key:}") String privateKeyPkcs8B64,
            @Value("${coreiam.offline.snapshot-signing-public-key:}") String publicKeySpkiB64,
            @Value("${coreiam.offline.snapshot-trusted-public-keys:}") String retiredTrustedPublicKeys) {
        boolean requiresPersistentKey = List.of(env.getActiveProfiles()).stream()
                .map(p -> p.toLowerCase(Locale.ROOT))
                .anyMatch(p -> p.equals("prod") || p.equals("production") || p.equals("staging"));

        if (keyId == null || keyId.isBlank()) {
            if (requiresPersistentKey) {
                throw new IllegalStateException(
                        "Fail-closed: coreiam.offline.snapshot-signing-key-id must be explicitly configured in staging/production");
            }
            this.keyId = "casms-ed25519-v1";
        } else {
            this.keyId = keyId.trim();
        }

        boolean hasPrivate = privateKeyPkcs8B64 != null && !privateKeyPkcs8B64.isBlank();
        boolean hasPublic = publicKeySpkiB64 != null && !publicKeySpkiB64.isBlank();

        if (hasPrivate || hasPublic) {
            if (!hasPrivate || !hasPublic) {
                throw new IllegalStateException(
                        "Both coreiam.offline.snapshot-signing-private-key and snapshot-signing-public-key must be configured together");
            }
            try {
                KeyFactory kf = KeyFactory.getInstance(ALGORITHM);
                this.privateKey = kf.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(privateKeyPkcs8B64.trim())));
                this.publicKey = kf.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKeySpkiB64.trim())));
                this.publicKeyBase64 = Base64.getEncoder().encodeToString(this.publicKey.getEncoded());
                verifyKeyPairMatch(this.privateKey, this.publicKey);
                this.ephemeralDevelopmentKey = false;
            } catch (IllegalStateException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new IllegalStateException("Invalid Ed25519 snapshot signing key configuration", ex);
            }
        } else {
            if (requiresPersistentKey) {
                throw new IllegalStateException(
                        "Fail-closed: coreiam.offline.snapshot-signing-private-key and snapshot-signing-public-key must be configured in staging/production");
            }
            try {
                KeyPairGenerator kpg = KeyPairGenerator.getInstance(ALGORITHM);
                KeyPair kp = kpg.generateKeyPair();
                this.privateKey = kp.getPrivate();
                this.publicKey = kp.getPublic();
                this.publicKeyBase64 = Base64.getEncoder().encodeToString(this.publicKey.getEncoded());
                this.ephemeralDevelopmentKey = true;
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to initialize Ed25519 snapshot keypair", ex);
            }
        }

        Map<String, PublicKey> ring = new LinkedHashMap<>();
        List<TrustedKeyEntry> entries = new ArrayList<>();
        ring.put(this.keyId, this.publicKey);
        entries.add(new TrustedKeyEntry(this.keyId, ALGORITHM, PUBLIC_KEY_FORMAT, this.publicKeyBase64, true));

        if (retiredTrustedPublicKeys != null && !retiredTrustedPublicKeys.isBlank()) {
            try {
                KeyFactory kf = KeyFactory.getInstance(ALGORITHM);
                for (String rawEntry : retiredTrustedPublicKeys.split("[,;]")) {
                    String trimmed = rawEntry.trim();
                    if (trimmed.isEmpty()) continue;
                    int eq = trimmed.indexOf('=');
                    if (eq <= 0 || eq == trimmed.length() - 1) {
                        throw new IllegalStateException(
                                "Invalid coreiam.offline.snapshot-trusted-public-keys entry format (expected keyId=spkiBase64)");
                    }
                    String retiredId = trimmed.substring(0, eq).trim();
                    String retiredB64 = trimmed.substring(eq + 1).trim();
                    if (retiredId.isEmpty() || retiredB64.isEmpty()) {
                        throw new IllegalStateException("Empty keyId or key value in snapshot-trusted-public-keys");
                    }
                    PublicKey retiredPub = kf.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(retiredB64)));
                    String canonicalB64 = Base64.getEncoder().encodeToString(retiredPub.getEncoded());
                    if (ring.containsKey(retiredId)) {
                        String existingB64 = Base64.getEncoder().encodeToString(ring.get(retiredId).getEncoded());
                        if (!existingB64.equals(canonicalB64)) {
                            throw new IllegalStateException("Conflicting duplicate signing_key_id in verification keyring: " + retiredId);
                        }
                        continue;
                    }
                    ring.put(retiredId, retiredPub);
                    entries.add(new TrustedKeyEntry(retiredId, ALGORITHM, PUBLIC_KEY_FORMAT, canonicalB64, false));
                }
            } catch (IllegalStateException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new IllegalStateException("Invalid Ed25519 retired trusted public key configuration", ex);
            }
        }

        this.verificationKeyring = Collections.unmodifiableMap(ring);
        this.trustedKeys = List.copyOf(entries);
    }

    private static void verifyKeyPairMatch(PrivateKey priv, PublicKey pub) {
        try {
            byte[] probe = "casms-ed25519-keypair-self-check".getBytes(StandardCharsets.UTF_8);
            Signature signer = Signature.getInstance(ALGORITHM);
            signer.initSign(priv);
            signer.update(probe);
            byte[] sig = signer.sign();

            Signature verifier = Signature.getInstance(ALGORITHM);
            verifier.initVerify(pub);
            verifier.update(probe);
            if (!verifier.verify(sig)) {
                throw new IllegalStateException("Configured Ed25519 private and public keys do not match");
            }
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed Ed25519 keypair cryptographic match validation", ex);
        }
    }

    String keyId() { return keyId; }
    String algorithm() { return ALGORITHM; }
    String publicKeyBase64() { return publicKeyBase64; }
    boolean isEphemeralDevelopmentKey() { return ephemeralDevelopmentKey; }
    List<TrustedKeyEntry> trustedKeys() { return trustedKeys; }

    String sign(String canonicalData) {
        try {
            Signature sig = Signature.getInstance(ALGORITHM);
            sig.initSign(privateKey);
            sig.update(canonicalData.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(sig.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("Ed25519 snapshot signing failed", ex);
        }
    }

    boolean verify(String canonicalData, String signatureBase64) {
        return verify(this.keyId, canonicalData, signatureBase64);
    }

    boolean verify(String signingKeyId, String canonicalData, String signatureBase64) {
        if (signingKeyId == null || signingKeyId.isBlank()
                || canonicalData == null || signatureBase64 == null || signatureBase64.isBlank()) {
            return false;
        }
        PublicKey verificationKey = verificationKeyring.get(signingKeyId.trim());
        if (verificationKey == null) {
            return false; // Fail-closed on unknown signing_key_id
        }
        try {
            Signature sig = Signature.getInstance(ALGORITHM);
            sig.initVerify(verificationKey);
            sig.update(canonicalData.getBytes(StandardCharsets.UTF_8));
            return sig.verify(Base64.getDecoder().decode(signatureBase64.trim()));
        } catch (Exception ex) {
            return false;
        }
    }
}
