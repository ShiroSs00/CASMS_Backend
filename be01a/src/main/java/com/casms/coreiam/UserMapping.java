package com.casms.coreiam;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(schema = "casms_core", name = "app_user")
class UserMapping {
    @Id
    private UUID id;
    private String username;
    @Column(name = "password_hash")
    private String passwordHash;
    private String role;
    private String status;
    @Column(name = "auth_version")
    private long authVersion;

    protected UserMapping() {}
}

