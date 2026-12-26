package com.casms.coreiam;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static com.casms.coreiam.PassengerIdentityDtos.*;

@RestController
@RequestMapping("/api")
class PassengerIdentityApi {
    private final PassengerIdentityService identityService;
    private final AccountService accountService;

    PassengerIdentityApi(PassengerIdentityService identityService, AccountService accountService) {
        this.identityService = identityService;
        this.accountService = accountService;
    }

    // --- Public Passenger Phone Registration, Activation & Password Recovery ---

    @PostMapping("/auth/register-phone")
    @ResponseStatus(HttpStatus.CREATED)
    PhoneRegistrationResponse registerByPhone(@Valid @RequestBody PhoneRegistrationRequest body) {
        return identityService.registerByPhone(body);
    }

    @PostMapping("/auth/activate-passenger")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void activatePassenger(@Valid @RequestBody PassengerActivationRequest body) {
        identityService.activatePassengerAccount(body);
    }

    @PostMapping("/auth/activate-passenger/resend")
    GenericRecoveryResponse resendPassengerActivation(@Valid @RequestBody ForgotPasswordRequest body,
                                                      HttpServletRequest request) {
        return identityService.resendPassengerActivation(body, extractSafeSourceKey(request));
    }

    @PostMapping("/auth/forgot-password")
    GenericRecoveryResponse forgotPassword(@Valid @RequestBody ForgotPasswordRequest body,
                                           HttpServletRequest request) {
        return identityService.requestPasswordRecovery(body, extractSafeSourceKey(request));
    }

    @PostMapping("/auth/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetPassword(@Valid @RequestBody ResetPasswordRequest body) {
        identityService.resetPassword(body);
    }

    // --- Authenticated Self-Service Password Change & Personal Profile ---

    @PostMapping("/auth/change-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@AuthenticationPrincipal CorePrincipal actor,
                        @Valid @RequestBody ChangePasswordRequest body) {
        accountService.changePassword(actor, body.currentPassword(), body.newPassword());
    }

    @GetMapping("/passenger/me/profile")
    PassengerProfileView myProfile(@AuthenticationPrincipal CorePrincipal actor) {
        return identityService.getMyProfile(actor);
    }

    @PatchMapping("/passenger/me/profile")
    PassengerProfileView updateMyProfile(@AuthenticationPrincipal CorePrincipal actor,
                                         @Valid @RequestBody PassengerProfileUpdateRequest body) {
        return identityService.updateMyProfile(actor, body);
    }

    // --- Personal Scoped Trips & Booking/Historical Claim Verification ---

    @GetMapping("/passenger/me/trips")
    List<PersonalTripView> myPersonalTrips(
            @AuthenticationPrincipal CorePrincipal actor,
            @RequestParam(required = false) String phase,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return identityService.listMyPersonalTrips(actor, phase, from, to, q, page, size);
    }

    @PostMapping("/passenger/me/claims/request")
    ClaimRequestResponse requestClaim(@AuthenticationPrincipal CorePrincipal actor,
                                      @Valid @RequestBody ClaimRequest body) {
        return identityService.requestBookingClaim(actor, body);
    }

    @PostMapping("/passenger/me/claims/verify")
    ClaimVerifyResponse verifyClaim(@AuthenticationPrincipal CorePrincipal actor,
                                    @Valid @RequestBody ClaimVerifyRequest body) {
        return identityService.verifyBookingClaim(actor, body);
    }

    // --- Booker / Operations Provisioning Status & Retry ---

    @GetMapping("/bookings/{id}/provisioning-status")
    BookingProvisioningStatusView provisioningStatus(@AuthenticationPrincipal CorePrincipal actor,
                                                     @PathVariable UUID id) {
        return identityService.getBookingProvisioningStatus(actor, id);
    }

    @PostMapping("/internal/bookings/{id}/provisioning/retry")
    BookingProvisioningStatusView retryProvisioning(@AuthenticationPrincipal CorePrincipal actor,
                                                    @PathVariable UUID id) {
        return identityService.retryProvisioningManual(actor, id);
    }

    /**
     * Uses socket remoteAddr only (never trusts unvalidated X-Forwarded-For from public callers).
     */
    private static String extractSafeSourceKey(HttpServletRequest request) {
        if (request == null) return null;
        String addr = request.getRemoteAddr();
        return (addr == null || addr.isBlank()) ? null : addr.trim();
    }
}
