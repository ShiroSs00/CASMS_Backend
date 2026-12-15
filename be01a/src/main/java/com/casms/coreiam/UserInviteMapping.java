package com.casms.coreiam;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(schema = "casms_core", name = "user_invite")
class UserInviteMapping {
    @Id
    @Column(name = "token_hash")
    private String tokenHash;
    @Column(name = "user_id")
    private UUID userId;
    @Column(name = "expires_at")
    private OffsetDateTime expiresAt;

    protected UserInviteMapping() {}
}

