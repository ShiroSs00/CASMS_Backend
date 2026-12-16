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
import java.util.Base64;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * R08: Asymmetric Ed25519 snapshot signer & verifier.
 * Keeps private key strictly server-side while exposing X.509 SPKI public key to POS clients
 * so POS can verify snapshots offline without ever possessing the Backend signing secret.
 */
@Component
class SnapshotSigningKeyProvider {
    static final String ALGORITHM = "Ed25519";

    private final String keyId;
    private final PrivateKey privateKey;
    private final PublicKey publicKey;
    private final String publicKeyBase64;

    SnapshotSigningKeyProvider(
            Environment env,
            @Value("${coreiam.offline.snapshot-signing-key-id:casms-ed25519-v1}") String keyId,
            @Value("${coreiam.offline.snapshot-signing-private-key:}") String privateKeyPkcs8B64,
            @Value("${coreiam.offline.snapshot-signing-public-key:}") String publicKeySpkiB64) {
        this.keyId = (keyId == null || keyId.isBlank()) ? "casms-ed25519-v1" : keyId.trim();
        boolean isProd = List.of(env.getActiveProfiles()).stream()
                .anyMatch(p -> p.equalsIgnoreCase("prod") || p.equalsIgnoreCase("production"));

        if (privateKeyPkcs8B64 != null && !privateKeyPkcs8B64.isBlank()) {
            if (publicKeySpkiB64 == null || publicKeySpkiB64.isBlank()) {
                throw new IllegalStateException("coreiam.offline.snapshot-signing-public-key is required when private key is configured");
            }
            try {
                KeyFactory kf = KeyFactory.getInstance(ALGORITHM);
                this.privateKey = kf.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(privateKeyPkcs8B64.trim())));
                this.publicKey = kf.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKeySpkiB64.trim())));
                this.publicKeyBase64 = Base64.getEncoder().encodeToString(this.publicKey.getEncoded());
            } catch (Exception ex) {
                throw new IllegalStateException("Invalid Ed25519 snapshot signing key configuration", ex);
            }
        } else {
            if (isProd) {
                throw new IllegalStateException(
                        "Fail-closed: coreiam.offline.snapshot-signing-private-key must be configured in production profile");
            }
            try {
                KeyPairGenerator kpg = KeyPairGenerator.getInstance(ALGORITHM);
                KeyPair kp = kpg.generateKeyPair();
                this.privateKey = kp.getPrivate();
                this.publicKey = kp.getPublic();
                this.publicKeyBase64 = Base64.getEncoder().encodeToString(this.publicKey.getEncoded());
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to initialize Ed25519 snapshot keypair", ex);
            }
        }
    }

    String keyId() { return keyId; }
    String algorithm() { return ALGORITHM; }
    String publicKeyBase64() { return publicKeyBase64; }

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
        if (canonicalData == null || signatureBase64 == null || signatureBase64.isBlank()) return false;
        try {
            Signature sig = Signature.getInstance(ALGORITHM);
            sig.initVerify(publicKey);
            sig.update(canonicalData.getBytes(StandardCharsets.UTF_8));
            return sig.verify(Base64.getDecoder().decode(signatureBase64.trim()));
        } catch (Exception ex) {
            return false;
        }
    }
}
