package com.casms.coreiam;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class CoreApi {
    private final AccountService accounts;
    private final SupplierCatalog suppliers;

    CoreApi(AccountService accounts, SupplierCatalog suppliers) {
        this.accounts = accounts;
        this.suppliers = suppliers;
    }

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    UserId register(@Valid @RequestBody Registration body) {
        return new UserId(accounts.register(body.username(), body.password(), body.role()));
    }

    @PostMapping("/auth/login")
    ResponseEntity<AccessToken> login(@Valid @RequestBody Credentials body, HttpServletRequest request) {
        String clientIp = extractClientIp(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new AccessToken(accounts.login(body.username(), body.password(), clientIp)));
    }

    private static String extractClientIp(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String remote = request.getRemoteAddr();
        return (remote == null || remote.isBlank()) ? "unknown" : remote;
    }

    @PostMapping("/auth/activate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void activate(@Valid @RequestBody Activation body) {
        accounts.activate(body.token(), body.password());
    }

    @GetMapping("/auth/me")
    Identity me(@AuthenticationPrincipal CorePrincipal actor) {
        var fleetCaps = accounts.listFleetCapabilities(actor.id());
        if (actor.role() == HumanRole.SUPPLIER && actor.supplierId() != null) {
            var meta = suppliers.authMetadataForSupplier(actor.supplierId());
            return new Identity(actor.id(), actor.username(), actor.role(), actor.supplierId(), fleetCaps,
                    meta.supplierKind(), meta.supplierStatus(), meta.supplierCapabilities(),
                    meta.allowedTeamTypes(), meta.canCreateTeam());
        }
        return new Identity(actor.id(), actor.username(), actor.role(), actor.supplierId(), fleetCaps);
    }

    @PostMapping("/admin/users")
    ResponseEntity<AccountService.Invitation> invite(@AuthenticationPrincipal CorePrincipal actor,
                                                    @Valid @RequestBody InviteAccount body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(accounts.invite(actor, body.username(), body.role(), body.supplierId(), body.email()));
    }

    @PostMapping("/admin/users/{id}/reset")
    ResponseEntity<AccountService.Invitation> reset(@AuthenticationPrincipal CorePrincipal actor,
                                                   @PathVariable UUID id,
                                                   @RequestBody(required = false) ResetAccount body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(accounts.reset(actor, id, body == null ? null : body.email()));
    }

    record Registration(@NotBlank @Size(max = 100) String username,
                        @NotBlank @Size(max = 72) String password, @NotNull HumanRole role) {}
    record Credentials(@NotBlank @Size(max = 100) String username, @NotBlank @Size(max = 72) String password) {}
    record Activation(@NotBlank @Size(max = 64) String token, @NotBlank @Size(max = 72) String password) {}
    record InviteAccount(@NotBlank @Size(max = 100) String username, @NotNull HumanRole role,
                         UUID supplierId, String email) {}
    record ResetAccount(String email) {}
    record UserId(UUID id) {}
    record AccessToken(String accessToken) {}
    record Identity(UUID id, String username, HumanRole role, UUID supplierId, java.util.List<String> fleetCapabilities,
                    String supplierKind, String supplierStatus, java.util.List<String> supplierCapabilities,
                    java.util.List<String> allowedTeamTypes, boolean canCreateTeam) {
        Identity(UUID id, String username, HumanRole role, UUID supplierId) {
            this(id, username, role, supplierId, java.util.List.of(), null, null,
                    java.util.List.of(), java.util.List.of(), false);
        }

        Identity(UUID id, String username, HumanRole role, UUID supplierId, java.util.List<String> fleetCapabilities) {
            this(id, username, role, supplierId, fleetCapabilities, null, null,
                    java.util.List.of(), java.util.List.of(), false);
        }
    }
}

@RestControllerAdvice
class CoreApiErrors {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(CoreApiErrors.class);

    @ExceptionHandler({MethodArgumentNotValidException.class, MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class})
    ResponseEntity<Map<String, Object>> invalidRequest(Exception ex) {
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("status", HttpStatus.BAD_REQUEST.value());
        body.put("error", HttpStatus.BAD_REQUEST.getReasonPhrase());
        if (ex instanceof MethodArgumentNotValidException manve && !manve.getBindingResult().getFieldErrors().isEmpty()) {
            var fe = manve.getBindingResult().getFieldErrors().getFirst();
            body.put("field", fe.getField());
        } else if (ex instanceof MethodArgumentTypeMismatchException matme) {
            body.put("field", matme.getName());
        }
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    @ExceptionHandler({DataIntegrityViolationException.class, CannotAcquireLockException.class})
    ResponseEntity<Map<String, Object>> conflict(Exception ex) {
        if (ex instanceof DataIntegrityViolationException dive) {
            Throwable root = dive.getMostSpecificCause();
            String msg = root != null && root.getMessage() != null ? root.getMessage() : "";
            if (msg.contains("ship_registration_country_registration_number_key")) {
                return structuredConflict("REGISTRATION_NUMBER_ALREADY_EXISTS", "registrationNumber",
                        "A ship with this registration number and country already exists.");
            }
            if (msg.contains("ship_code_key")) {
                return structuredConflict("SHIP_CODE_ALREADY_EXISTS", "code",
                        "Ship code already exists.");
            }
            if (msg.contains("ship_model_code_key")) {
                return structuredConflict("MODEL_CODE_ALREADY_EXISTS", "code",
                        "Ship model code already exists.");
            }
            if (msg.contains("supplier_team_supplier_id_code_version_key")) {
                return structuredConflict("TEAM_CODE_ALREADY_EXISTS", "code",
                        "Crew team code already exists for this supplier.");
            }
            if (msg.contains("supplier_menu_item_menu_id_product_id_key")) {
                return structuredConflict("DUPLICATE_MENU_PRODUCT", "productId",
                        "Duplicate product in menu.");
            }
            if (msg.contains("cruise_template_code_key")) {
                return structuredConflict("TEMPLATE_CODE_EXISTS", "code",
                        "Cruise template code already exists.");
            }
            if (msg.contains("cruise_template_itinerary_snapshot_check")) {
                var bad = new java.util.LinkedHashMap<String, Object>();
                bad.put("status", HttpStatus.BAD_REQUEST.value());
                bad.put("error", HttpStatus.BAD_REQUEST.getReasonPhrase());
                bad.put("code", "INVALID_ITINERARY_SNAPSHOT");
                bad.put("field", "itinerarySnapshot");
                bad.put("message", "itinerarySnapshot must be a JSON array.");
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(bad);
            }
            if (msg.contains("Signed contract is required for submission")) {
                return structuredConflict("CONTRACT_SIGNATURE_REQUIRED", "signedOn",
                        "Signed contract is required for submission.");
            }
            if (msg.contains("Submitted or referenced contract terms cannot change")) {
                return structuredConflict("CONTRACT_TERMS_LOCKED", null,
                        "Submitted or referenced contract terms cannot change.");
            }
            if (msg.contains("Supplier capability is in use")) {
                return structuredConflict("SUPPLIER_CAPABILITY_IN_USE", "capabilities",
                        "Supplier capability is in use by existing offerings or teams.");
            }
            if (msg.contains("Rate is ineligible or overlaps an approved rate")) {
                return structuredConflict("RATE_INELIGIBLE_OR_OVERLAPPING", "effectiveFrom",
                        "Rate is ineligible or overlaps an approved rate.");
            }
            if (msg.contains("Retire current supplier business resources first")) {
                return structuredConflict("SUPPLIER_HAS_ACTIVE_RESOURCES", "status",
                        "Retire current supplier business resources first.");
            }
            if (msg.contains("Menu requires current approved dates")) {
                return structuredConflict("MENU_DATES_REQUIRE_APPROVED_RATE", "effectiveFrom",
                        "Menu requires current approved dates.");
            }
            LOG.warn("Unmapped DataIntegrityViolationException -> 409: {}", msg);
        } else {
            LOG.warn("Lock acquisition conflict -> 409: {}", ex.getMessage());
        }
        return response(HttpStatus.CONFLICT);
    }

    @ExceptionHandler(CatalogRuleViolation.class)
    ResponseEntity<Map<String, Object>> catalogRule(CatalogRuleViolation exception) {
        var status = HttpStatus.valueOf(exception.getStatusCode().value());
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("code", exception.code());
        if (exception.field() != null) body.put("field", exception.field());
        if (exception.detailMessage() != null) body.put("message", exception.detailMessage());
        if (!exception.extra().isEmpty()) body.putAll(exception.extra());
        return ResponseEntity.status(status).body(body);
    }

    private ResponseEntity<Map<String, Object>> structuredConflict(String code, String field, String message) {
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("status", HttpStatus.CONFLICT.value());
        body.put("error", HttpStatus.CONFLICT.getReasonPhrase());
        body.put("code", code);
        if (field != null) body.put("field", field);
        if (message != null) body.put("message", message);
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    @ExceptionHandler(FleetRuleViolation.class)
    ResponseEntity<Map<String, Object>> fleetRule(FleetRuleViolation exception) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(Map.of(
                "status", 422, "error", HttpStatus.UNPROCESSABLE_ENTITY.getReasonPhrase(), "code", exception.getReason()));
    }

    @ExceptionHandler(IamRuleViolationException.class)
    ResponseEntity<Map<String, Object>> iamRule(IamRuleViolationException exception) {
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("status", exception.getStatus().value());
        body.put("error", exception.getStatus().getReasonPhrase());
        body.put("code", exception.getCode());
        body.put("message", exception.getMessage());
        if (!exception.getBlockers().isEmpty()) {
            body.put("blockers", exception.getBlockers());
        }
        return ResponseEntity.status(exception.getStatus()).body(body);
    }

    @ExceptionHandler(BookingRuleViolation.class)
    ResponseEntity<Map<String, Object>> bookingRule(BookingRuleViolation exception) {
        var status = HttpStatus.valueOf(exception.getStatusCode().value());
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("code", exception.code());
        if (exception.field() != null) body.put("field", exception.field());
        return ResponseEntity.status(status).body(body);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, Object>> status(ResponseStatusException exception) {
        HttpStatus st = HttpStatus.valueOf(exception.getStatusCode().value());
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("status", st.value());
        body.put("error", st.getReasonPhrase());
        if (exception.getReason() != null && !exception.getReason().isBlank()) {
            body.put("message", exception.getReason());
        }
        return ResponseEntity.status(st).body(body);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, Object>> unexpected(Exception ex) {
        if (ex instanceof org.springframework.web.ErrorResponse er) {
            return response(HttpStatus.valueOf(er.getStatusCode().value()));
        }
        String correlationId = UUID.randomUUID().toString();
        LOG.error("Unhandled exception [correlationId={}]: {}", correlationId, ex.getMessage(), ex);
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("status", HttpStatus.INTERNAL_SERVER_ERROR.value());
        body.put("error", HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase());
        body.put("correlationId", correlationId);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
    }

    private ResponseEntity<Map<String, Object>> response(HttpStatus status) {
        return ResponseEntity.status(status).body(Map.of("status", status.value(), "error", status.getReasonPhrase()));
    }
}
