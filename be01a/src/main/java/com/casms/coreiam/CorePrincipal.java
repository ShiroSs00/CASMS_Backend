package com.casms.coreiam;

import java.util.UUID;

public record CorePrincipal(UUID id, String username, HumanRole role, long authVersion, UUID supplierId) {}
