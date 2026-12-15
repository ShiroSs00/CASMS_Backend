package com.casms.coreiam;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class RbacAdminApi {
    private final AccountService accounts;

    RbacAdminApi(AccountService accounts) {
        this.accounts = accounts;
    }

    @PutMapping("/admin/users/{id}/role")
    CoreApi.Identity changeRole(@AuthenticationPrincipal CorePrincipal actor,
                                @PathVariable UUID id,
                                @Valid @RequestBody ChangeRoleRequest body) {
        var updated = accounts.changeRole(actor, id, body.role(), body.supplierId());
        return new CoreApi.Identity(updated.id(), updated.username(), updated.role(), updated.supplierId());
    }

    record ChangeRoleRequest(@NotNull HumanRole role, UUID supplierId) {}
}
