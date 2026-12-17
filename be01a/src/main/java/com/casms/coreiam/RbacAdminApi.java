package com.casms.coreiam;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class RbacAdminApi {
    private final AccountService accounts;

    RbacAdminApi(AccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping("/admin/users")
    AccountService.AdminUserPage listUsers(@AuthenticationPrincipal CorePrincipal actor,
                                           @RequestParam(required = false) String q,
                                           @RequestParam(required = false) HumanRole role,
                                           @RequestParam(required = false) String status,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "20") int size,
                                           @RequestParam(defaultValue = "username,asc") String sort) {
        return accounts.listUsers(actor, q, role, status, page, size, sort);
    }

    @PutMapping("/admin/users/{id}/role")
    CoreApi.Identity changeRole(@AuthenticationPrincipal CorePrincipal actor,
                                @PathVariable UUID id,
                                @Valid @RequestBody ChangeRoleRequest body) {
        var updated = accounts.changeRole(actor, id, body.role(), body.supplierId());
        return new CoreApi.Identity(updated.id(), updated.username(), updated.role(), updated.supplierId());
    }

    @PostMapping("/admin/users/{id}/disable")
    AccountService.AdminUserStatusView disableUser(@AuthenticationPrincipal CorePrincipal actor,
                                                   @PathVariable UUID id) {
        return accounts.disableUser(actor, id);
    }

    @PostMapping("/admin/users/{id}/enable")
    AccountService.AdminUserStatusView enableUser(@AuthenticationPrincipal CorePrincipal actor,
                                                  @PathVariable UUID id) {
        return accounts.enableUser(actor, id);
    }

    @GetMapping("/admin/suppliers/lookup")
    AccountService.SupplierLookupPage supplierLookup(@AuthenticationPrincipal CorePrincipal actor,
                                                     @RequestParam(required = false) String q,
                                                     @RequestParam(required = false) String status,
                                                     @RequestParam(required = false) String kind,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "20") int size) {
        return accounts.lookupSuppliersForAdmin(actor, q, status, kind, page, size);
    }

    @GetMapping("/assignments/candidates")
    AccountService.AssignmentCandidatePage assignmentCandidates(@AuthenticationPrincipal CorePrincipal actor,
                                                                @RequestParam HumanRole role,
                                                                @RequestParam(required = false) String q,
                                                                @RequestParam(defaultValue = "0") int page,
                                                                @RequestParam(defaultValue = "20") int size) {
        return accounts.listAssignmentCandidates(actor, role, q, page, size);
    }

    record ChangeRoleRequest(@NotNull HumanRole role, UUID supplierId) {}
}
