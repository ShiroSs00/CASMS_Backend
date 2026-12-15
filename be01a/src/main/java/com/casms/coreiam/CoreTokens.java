package com.casms.coreiam;

import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class CoreTokens {
    private static final String ISSUER = "casms-be01a";
    private static final Duration LIFETIME = Duration.ofMinutes(15);
    private final SecretKey key;
    private final AccountDirectory accounts;

    CoreTokens(@Value("${coreiam.token-secret}") String encodedKey, AccountDirectory accounts) {
        try {
            this.key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(encodedKey));
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("BE01A requires a valid base64 access-token signing key");
        }
        this.accounts = accounts;
    }

    String issue(CorePrincipal principal) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(principal.id().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(LIFETIME)))
                .claim("version", principal.authVersion())
                .signWith(key)
                .compact();
    }

    CorePrincipal authenticate(String token) {
        UUID userId;
        long version;
        try {
            var claims = Jwts.parser().requireIssuer(ISSUER).verifyWith(key)
                    .build().parseSignedClaims(token).getPayload();
            if (claims.getExpiration() == null || claims.get("version", Long.class) == null) {
                return null;
            }
            userId = UUID.fromString(claims.getSubject());
            version = claims.get("version", Long.class);
        } catch (JwtException | IllegalArgumentException | NullPointerException ex) {
            return null;
        }
        var account = accounts.byId(userId);
        return account != null && account.permitsLogin() && account.authVersion() == version
                ? account.principal() : null;
    }
}

