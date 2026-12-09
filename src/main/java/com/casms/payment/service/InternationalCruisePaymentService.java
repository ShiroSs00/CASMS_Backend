package com.casms.payment.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.repository.BookingRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.edge.EdgeModeProperties;
import com.casms.edge.EdgeOwnershipService;
import com.casms.edge.EdgeSyncService;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Permission;
import com.casms.identity.enums.Role;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.dto.v1.InternationalPaymentDtos.*;
import com.casms.payment.entity.*;
import com.casms.payment.enums.*;
import com.casms.payment.gateway.PaymentGateway;
import com.casms.payment.gateway.PaymentGateway.GatewayPaymentRequest;
import com.casms.payment.gateway.PaymentGateway.GatewayResult;
import com.casms.payment.repository.*;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.Cruise;
import com.casms.ship.repository.CruiseRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class InternationalCruisePaymentService {

    private final OnboardAccountRepository onboardAccountRepository;
    private final OnboardAccountMemberRepository onboardAccountMemberRepository;
    private final SpendingLimitRepository spendingLimitRepository;
    private final OnboardTransactionRepository onboardTransactionRepository;
    private final RegisteredPaymentMethodRepository registeredPaymentMethodRepository;
    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final PaymentAttemptRepository paymentAttemptRepository;
    private final PaymentWebhookEventRepository paymentWebhookEventRepository;
    private final OfflineSyncLogRepository offlineSyncLogRepository;
    private final FinalSettlementRepository finalSettlementRepository;
    private final SettlementItemRepository settlementItemRepository;
    private final ChargeDisputeRepository chargeDisputeRepository;
    private final InvoiceRepository invoiceRepository;
    private final CruiseRepository cruiseRepository;
    private final PassengerRepository passengerRepository;
    private final BookingRepository bookingRepository;
    private final PaymentService paymentService;
    private final UserRepository userRepository;
    private final CurrencyExchangeService currencyExchangeService;
    private final PaymentGateway paymentGateway;
    private final ObjectMapper objectMapper;

    // =========================================================================
    // 1. ONBOARD ACCOUNT MANAGEMENT
    // =========================================================================
    @Transactional
    public OnboardAccountResponse createOrActivateAccount(
            CreateOnboardAccountRequest request,
            CasmsPrincipal principal) {
        Cruise cruise = cruiseRepository.findById(request.cruiseId())
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", request.cruiseId()));
        Passenger passenger = passengerRepository.findById(request.passengerId())
                .orElseThrow(() -> new ResourceNotFoundException("Passenger", request.passengerId()));

        Optional<OnboardAccount> existingOpt =
                onboardAccountRepository.findByCruise_CruiseIdAndPrimaryPassenger_PassengerId(
                        cruise.getCruiseId(), passenger.getPassengerId());

        String cruiseBaseCurrency = cruise.getBaseCurrency() != null && !cruise.getBaseCurrency().isBlank()
                ? cruise.getBaseCurrency().trim().toUpperCase(Locale.ROOT)
                : "USD";
        if (request.baseCurrency() != null && !request.baseCurrency().isBlank()
                && !request.baseCurrency().trim().equalsIgnoreCase(cruiseBaseCurrency)) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "ACCOUNT_BASE_CURRENCY_MISMATCH",
                    "Onboard account base currency must match the cruise base currency (" + cruiseBaseCurrency + ")");
        }

        BigDecimal limit = request.spendingLimit() != null
                ? request.spendingLimit().setScale(4, RoundingMode.HALF_UP)
                : new BigDecimal("2000.0000");

        boolean activate = request.activateImmediately() == null || request.activateImmediately();

        OnboardAccount account = existingOpt.orElseGet(OnboardAccount::new);
        account.setCruise(cruise);
        account.setPrimaryPassenger(passenger);
        account.setBaseCurrency(cruiseBaseCurrency);
        account.setCreditLimit(limit);
        if (activate) {
            account.setStatus(OnboardAccountStatus.ACTIVE);
            if (account.getActivatedAt() == null) {
                account.setActivatedAt(Instant.now());
            }
        } else if (account.getStatus() == null) {
            account.setStatus(OnboardAccountStatus.PENDING_ACTIVATION);
        }

        OnboardAccount savedAccount = onboardAccountRepository.save(account);

        // Ensure primary passenger is registered as OWNER member with spending limit
        List<OnboardAccountMember> existingMembers =
                onboardAccountMemberRepository.findByOnboardAccount_OnboardAccountId(savedAccount.getOnboardAccountId());
        OnboardAccountMember ownerMember = existingMembers.stream()
                .filter(m -> m.getPassenger().getPassengerId().equals(passenger.getPassengerId()))
                .findFirst()
                .orElseGet(() -> {
                    OnboardAccountMember m = new OnboardAccountMember();
                    m.setOnboardAccount(savedAccount);
                    m.setPassenger(passenger);
                    m.setMemberRole(MemberRole.OWNER);
                    m.setChargePermission(ChargePermission.ALLOWED);
                    m.setStatus(AccountMemberStatus.ACTIVE);
                    m.setEffectiveFrom(Instant.now());
                    return onboardAccountMemberRepository.save(m);
                });

        SpendingLimit spendingLimit = new SpendingLimit();
        spendingLimit.setAccountMember(ownerMember);
        spendingLimit.setLimitAmount(limit);
        spendingLimit.setCurrencyCode(cruiseBaseCurrency);
        spendingLimit.setEffectiveFrom(Instant.now());
        spendingLimit.setStatus(SpendingLimitStatus.ACTIVE);
        if (principal != null && principal.getUser() != null) {
            spendingLimit.setSetByUser(principal.getUser());
        }
        spendingLimitRepository.save(spendingLimit);

        return toAccountResponse(savedAccount);
    }

    @Transactional(readOnly = true)
    public OnboardAccountResponse getAccount(UUID accountId, CasmsPrincipal principal) {
        OnboardAccount account = onboardAccountRepository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("OnboardAccount", accountId));
        assertAccountReadAccess(account, principal);
        return toAccountResponse(account);
    }

    @Transactional(readOnly = true)
    public AccountBalanceResponse getAccountBalance(
            UUID accountId,
            String displayCurrency,
            CasmsPrincipal principal) {
        OnboardAccount account = onboardAccountRepository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("OnboardAccount", accountId));
        assertAccountReadAccess(account, principal);

        LedgerTotals totals = computeLedgerTotals(account);
        String baseCurr = account.getBaseCurrency() != null ? account.getBaseCurrency().trim() : "USD";

        String targetDisplay = displayCurrency != null && !displayCurrency.isBlank()
                ? displayCurrency.trim().toUpperCase(Locale.ROOT)
                : baseCurr;

        var convOut = currencyExchangeService.convertForDisplay(totals.outstandingBalance(), baseCurr, targetDisplay);
        var convAvail = currencyExchangeService.convertForDisplay(totals.availableLimit(), baseCurr, targetDisplay);

        return new AccountBalanceResponse(
                account.getOnboardAccountId(),
                account.getPrimaryPassenger() != null ? account.getPrimaryPassenger().getPassengerId() : null,
                account.getCruise() != null ? account.getCruise().getCruiseId() : null,
                baseCurr,
                totals.spendingLimit(),
                totals.totalCharges(),
                totals.totalRefunds(),
                totals.totalPayments(),
                totals.outstandingBalance(),
                totals.availableLimit(),
                account.getStatus(),
                targetDisplay,
                convOut.convertedAmount(),
                convAvail.convertedAmount(),
                convOut.exchangeRate(),
                "Informational conversion only. Historical onboard charges remain in " + baseCurr + "."
        );
    }

    @Transactional
    public OnboardAccountResponse updateSpendingLimit(
            UUID accountId,
            UpdateSpendingLimitRequest request,
            CasmsPrincipal principal) {
        OnboardAccount account = onboardAccountRepository.findByIdForUpdate(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("OnboardAccount", accountId));

        if (Boolean.TRUE.equals(request.financeStaffOverride())) {
            assertFinanceStaffAccess(principal, "Only authorized Finance Staff can approve spending-limit exceptions");
        } else {
            assertStaffManageAccess(principal, "Not authorized to modify onboard spending limits");
        }

        if (account.getStatus() == OnboardAccountStatus.CLOSED) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACCOUNT_CLOSED",
                    "Cannot modify spending limit of a closed onboard account");
        }

        LedgerTotals totals = computeLedgerTotals(account);
        BigDecimal newLimit = request.newSpendingLimit().setScale(4, RoundingMode.HALF_UP);
        if (newLimit.compareTo(totals.outstandingBalance()) < 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "LIMIT_BELOW_OUTSTANDING_BALANCE",
                    "New spending limit (" + newLimit + ") cannot be lower than current outstanding balance ("
                            + totals.outstandingBalance() + ")");
        }

        account.setCreditLimit(newLimit);
        OnboardAccount saved = onboardAccountRepository.save(account);
        return toAccountResponse(saved);
    }

    // =========================================================================
    // 2. ONBOARD TRANSACTIONS (WITH PESSIMISTIC CONCURRENCY LOCKING)
    // =========================================================================
    @Transactional
    public TransactionResponse recordTransaction(
            CreateTransactionRequest request,
            CasmsPrincipal principal) {
        String idempotencyKey = request.idempotencyKey().trim();
        assertFinanceStaffAccess(principal, "Only authorized finance staff can record ledger transactions");
        // Serializes retries for the account as well as its spending-limit checks.
        OnboardAccount account = onboardAccountRepository.findByIdForUpdate(request.accountId())
                .orElseThrow(() -> new ResourceNotFoundException("OnboardAccount", request.accountId()));
        TransactionType txType = request.transactionType() != null ? request.transactionType() : TransactionType.CHARGE;
        BigDecimal amount = request.amount().setScale(4, RoundingMode.HALF_UP);
        Optional<OnboardTransaction> existingTx = onboardTransactionRepository.findByIdempotencyKey(idempotencyKey);
        if (existingTx.isPresent()) {
            OnboardTransaction prior = existingTx.get();
            UUID requestedPassenger = request.passengerId() != null ? request.passengerId()
                    : account.getPrimaryPassenger() == null ? null : account.getPrimaryPassenger().getPassengerId();
            String description = request.description() != null ? request.description() : request.serviceReference();
            if (!account.getOnboardAccountId().equals(prior.getOnboardAccount().getOnboardAccountId())
                    || prior.getCreatedByUser() == null
                    || !principal.getUserId().equals(prior.getCreatedByUser().getUserId())
                    || !Objects.equals(requestedPassenger,
                            prior.getPassenger() == null ? null : prior.getPassenger().getPassengerId())
                    || txType != prior.getTransactionType() || amount.compareTo(prior.getAmount()) != 0
                    || !request.currency().trim().equalsIgnoreCase(prior.getCurrencyCode())
                    || !Objects.equals(request.serviceReference().trim(), prior.getServiceReference())
                    || !Objects.equals(request.posTerminalId(), prior.getPosTerminalId())
                    || !Objects.equals(request.deviceReference(), prior.getDeviceReference())
                    || !Objects.equals(description, prior.getDescription())) {
                throw new BusinessException(HttpStatus.CONFLICT, "TRANSACTION_IDEMPOTENCY_CONFLICT",
                        "Key was already used for a different transaction");
            }
            return toTransactionResponse(prior);
        }

        if (account.getStatus() != OnboardAccountStatus.ACTIVE) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACCOUNT_NOT_ACTIVE",
                    "Onboard account must be ACTIVE before making purchases (current status: " + account.getStatus() + ")");
        }

        String baseCurrency = account.getBaseCurrency() != null ? account.getBaseCurrency().trim() : "USD";
        if (!baseCurrency.equalsIgnoreCase(request.currency().trim())) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "TRANSACTION_CURRENCY_MISMATCH",
                    "All onboard transactions must be recorded in the cruise base currency (" + baseCurrency + ")");
        }

        if (txType == TransactionType.CHARGE || txType == TransactionType.ADJUSTMENT) {
            LedgerTotals totals = computeLedgerTotals(account);
            if (amount.compareTo(totals.availableLimit()) > 0) {
                if (Boolean.TRUE.equals(request.staffLimitOverrideApproved())) {
                    assertFinanceStaffAccess(principal, "Only authorized Finance Staff can approve spending-limit overrides");
                    account.setCreditLimit(account.getCreditLimit().add(amount.subtract(totals.availableLimit())));
                    onboardAccountRepository.save(account);
                } else {
                    throw new BusinessException(
                            HttpStatus.UNPROCESSABLE_ENTITY,
                            "SPENDING_LIMIT_EXCEEDED",
                            "Transaction amount " + amount + " " + baseCurrency
                                    + " exceeds available spending limit " + totals.availableLimit() + " " + baseCurrency);
                }
            }
        }

        Passenger passenger = request.passengerId() != null
                ? passengerRepository.findById(request.passengerId()).orElse(account.getPrimaryPassenger())
                : account.getPrimaryPassenger();

        Instant txNow = Instant.now();
        OnboardTransaction tx = new OnboardTransaction();
        tx.setOnboardAccount(account);
        tx.setPassenger(passenger);
        tx.setTransactionType(txType);
        tx.setAmount(amount);
        tx.setCurrencyCode(baseCurrency);
        tx.setTransactionTime(txNow);
        tx.setPostedAt(txNow);
        tx.setStatus(TransactionStatus.POSTED);
        applyEdgeSyncStatus(tx, txNow);
        tx.setServiceReference(request.serviceReference().trim());
        tx.setSourceType(request.serviceReference().trim());
        tx.setPosTerminalId(request.posTerminalId());
        tx.setDeviceReference(request.deviceReference());
        tx.setIdempotencyKey(idempotencyKey);
        tx.setDescription(request.description() != null ? request.description() : request.serviceReference());
        if (principal != null && principal.getUser() != null) {
            tx.setCreatedByUser(principal.getUser());
        }

        OnboardTransaction saved = onboardTransactionRepository.save(tx);
        recordFolioTransactionOutbox(saved, account, principal != null ? principal.getUserId() : null);
        return toTransactionResponse(saved);
    }

    @Transactional(readOnly = true)
    public TransactionResponse getTransaction(UUID transactionId, CasmsPrincipal principal) {
        OnboardTransaction tx = onboardTransactionRepository.findById(transactionId)
                .orElseThrow(() -> new ResourceNotFoundException("OnboardTransaction", transactionId));
        assertAccountReadAccess(tx.getOnboardAccount(), principal);
        return toTransactionResponse(tx);
    }

    @Transactional(readOnly = true)
    public List<TransactionResponse> getAccountTransactions(UUID accountId, CasmsPrincipal principal) {
        OnboardAccount account = onboardAccountRepository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("OnboardAccount", accountId));
        assertAccountReadAccess(account, principal);
        return onboardTransactionRepository
                .findByOnboardAccount_OnboardAccountIdOrderByTransactionTimeDesc(accountId)
                .stream()
                .map(this::toTransactionResponse)
                .toList();
    }

    @Transactional
    public TransactionResponse refundTransaction(
            UUID originalTransactionId,
            TransactionActionRequest request,
            CasmsPrincipal principal) {
        String idempotencyKey = request.idempotencyKey().trim();
        Optional<OnboardTransaction> existing = onboardTransactionRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return toTransactionResponse(existing.get());
        }

        OnboardTransaction original = onboardTransactionRepository.findById(originalTransactionId)
                .orElseThrow(() -> new ResourceNotFoundException("OnboardTransaction", originalTransactionId));

        OnboardAccount account = onboardAccountRepository.findByIdForUpdate(
                        original.getOnboardAccount().getOnboardAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("OnboardAccount", original.getOnboardAccount().getOnboardAccountId()));

        if (original.getTransactionType() != TransactionType.CHARGE || original.getStatus() != TransactionStatus.POSTED) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "TRANSACTION_NOT_REFUNDABLE",
                    "Only POSTED CHARGE transactions can be refunded");
        }

        BigDecimal refundAmount = request.amount() != null
                ? request.amount().setScale(4, RoundingMode.HALF_UP)
                : original.getAmount();

        BigDecimal alreadyRefunded = onboardTransactionRepository
                .findByOnboardAccount_OnboardAccountIdOrderByTransactionTimeDesc(account.getOnboardAccountId())
                .stream()
                .filter(t -> t.getOriginalTransaction() != null
                        && originalTransactionId.equals(t.getOriginalTransaction().getTransactionId())
                        && (t.getTransactionType() == TransactionType.REFUND || t.getTransactionType() == TransactionType.REVERSAL)
                        && t.getStatus() == TransactionStatus.POSTED)
                .map(OnboardTransaction::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        if (alreadyRefunded.add(refundAmount).compareTo(original.getAmount()) > 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "REFUND_EXCEEDS_ORIGINAL_CHARGE",
                    "Refund amount " + refundAmount + " exceeds remaining refundable charge balance "
                            + original.getAmount().subtract(alreadyRefunded));
        }

        Instant refundNow = Instant.now();
        OnboardTransaction refundTx = new OnboardTransaction();
        refundTx.setOnboardAccount(account);
        refundTx.setPassenger(original.getPassenger());
        refundTx.setTransactionType(TransactionType.REFUND);
        refundTx.setAmount(refundAmount);
        refundTx.setCurrencyCode(original.getCurrencyCode());
        refundTx.setTransactionTime(refundNow);
        refundTx.setPostedAt(refundNow);
        refundTx.setStatus(TransactionStatus.POSTED);
        applyEdgeSyncStatus(refundTx, refundNow);
        refundTx.setOriginalTransaction(original);
        refundTx.setServiceReference(original.getServiceReference());
        refundTx.setSourceType(original.getSourceType());
        refundTx.setIdempotencyKey(idempotencyKey);
        refundTx.setDescription("Refund: " + request.reason());
        if (principal != null && principal.getUser() != null) {
            refundTx.setCreatedByUser(principal.getUser());
        }

        OnboardTransaction savedRefund = onboardTransactionRepository.save(refundTx);
        recordFolioTransactionOutbox(savedRefund, account, principal != null ? principal.getUserId() : null);
        return toTransactionResponse(savedRefund);
    }

    @Transactional
    public TransactionResponse voidTransaction(
            UUID originalTransactionId,
            TransactionActionRequest request,
            CasmsPrincipal principal) {
        String idempotencyKey = request.idempotencyKey().trim();
        Optional<OnboardTransaction> existing = onboardTransactionRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return toTransactionResponse(existing.get());
        }

        OnboardTransaction original = onboardTransactionRepository.findById(originalTransactionId)
                .orElseThrow(() -> new ResourceNotFoundException("OnboardTransaction", originalTransactionId));

        OnboardAccount account = onboardAccountRepository.findByIdForUpdate(
                        original.getOnboardAccount().getOnboardAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("OnboardAccount", original.getOnboardAccount().getOnboardAccountId()));

        if (account.getStatus() == OnboardAccountStatus.CLOSED) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACCOUNT_CLOSED",
                    "Cannot void transaction on a closed onboard account");
        }
        if (original.getStatus() == TransactionStatus.VOIDED) {
            return toTransactionResponse(original);
        }
        if (original.getStatus() != TransactionStatus.POSTED && original.getStatus() != TransactionStatus.PENDING) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "TRANSACTION_CANNOT_BE_VOIDED",
                    "Transaction in status " + original.getStatus() + " cannot be voided");
        }

        original.setStatus(TransactionStatus.VOIDED);
        onboardTransactionRepository.save(original);

        Instant voidNow = Instant.now();
        OnboardTransaction reversal = new OnboardTransaction();
        reversal.setOnboardAccount(account);
        reversal.setPassenger(original.getPassenger());
        reversal.setTransactionType(TransactionType.REVERSAL);
        reversal.setAmount(original.getAmount());
        reversal.setCurrencyCode(original.getCurrencyCode());
        reversal.setTransactionTime(voidNow);
        reversal.setPostedAt(voidNow);
        reversal.setStatus(TransactionStatus.POSTED);
        applyEdgeSyncStatus(reversal, voidNow);
        reversal.setOriginalTransaction(original);
        reversal.setServiceReference(original.getServiceReference());
        reversal.setIdempotencyKey(idempotencyKey);
        reversal.setDescription("VOID Reversal: " + request.reason());
        if (principal != null && principal.getUser() != null) {
            reversal.setCreatedByUser(principal.getUser());
        }

        OnboardTransaction savedReversal = onboardTransactionRepository.save(reversal);
        recordFolioTransactionOutbox(savedReversal, account, principal != null ? principal.getUserId() : null);
        return toTransactionResponse(savedReversal);
    }

    // =========================================================================
    // 3. TOKENIZED PAYMENT METHODS (NEVER STORE RAW CARD NUMBERS OR CVV)
    // =========================================================================
    @Transactional
    public RegisteredPaymentMethodResponse registerPaymentMethod(
            RegisterPaymentMethodRequest request,
            CasmsPrincipal principal) {
        Passenger passenger = passengerRepository.findById(request.passengerId())
                .orElseThrow(() -> new ResourceNotFoundException("Passenger", request.passengerId()));
        assertPassengerAccess(passenger, principal);

        String token = request.paymentToken().trim();
        // Security check: Reject if caller accidentally sends a raw 13-19 digit PAN as token
        String digitsOnly = token.replaceAll("[\\s-]", "");
        if (digitsOnly.matches("\\d{13,19}")) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "RAW_CARD_DATA_FORBIDDEN",
                    "Security violation: Never send or store raw card numbers (PAN). Provide a gateway payment token.");
        }

        Optional<RegisteredPaymentMethod> existingToken = registeredPaymentMethodRepository.findByPaymentToken(token);
        if (existingToken.isPresent()) {
            RegisteredPaymentMethod existingMethod = existingToken.get();
            assertPassengerAccess(existingMethod.getPassenger(), principal);
            if (existingMethod.getPassenger() != null
                    && !existingMethod.getPassenger().getPassengerId().equals(passenger.getPassengerId())) {
                throw new AccessDeniedException("Payment token belongs to another passenger");
            }
            return toPaymentMethodResponse(existingMethod);
        }

        if (Boolean.TRUE.equals(request.setAsDefault())) {
            List<RegisteredPaymentMethod> activeMethods =
                    registeredPaymentMethodRepository.findByPassenger_PassengerIdAndStatusOrderByCreatedAtDesc(
                            passenger.getPassengerId(), "ACTIVE");
            for (RegisteredPaymentMethod pm : activeMethods) {
                if (pm.isDefault()) {
                    pm.setDefault(false);
                    registeredPaymentMethodRepository.save(pm);
                }
            }
        }

        RegisteredPaymentMethod method = new RegisteredPaymentMethod();
        method.setPassenger(passenger);
        method.setProvider(request.provider().trim().toUpperCase(Locale.ROOT));
        method.setPaymentToken(token);
        method.setProviderCustomerReference(request.providerCustomerReference());
        method.setCardBrand(request.cardBrand().trim().toUpperCase(Locale.ROOT));
        method.setCardLast4(request.cardLast4().trim());
        method.setCardHolderName(request.cardHolderName());
        method.setExpiryMonth(request.expiryMonth());
        method.setExpiryYear(request.expiryYear());
        method.setIssuingCountry(request.issuingCountry() != null ? request.issuingCountry().trim().toUpperCase(Locale.ROOT) : "US");
        method.setIssuingCurrency(request.issuingCurrency() != null ? request.issuingCurrency().trim().toUpperCase(Locale.ROOT) : "USD");
        method.setDefault(Boolean.TRUE.equals(request.setAsDefault()));
        method.setStatus("ACTIVE");

        return toPaymentMethodResponse(registeredPaymentMethodRepository.save(method));
    }

    @Transactional(readOnly = true)
    public List<RegisteredPaymentMethodResponse> getPaymentMethods(
            UUID passengerId,
            CasmsPrincipal principal) {
        assertActivePrincipal(principal);
        if (passengerId != null) {
            Passenger passenger = passengerRepository.findById(passengerId)
                    .orElseThrow(() -> new ResourceNotFoundException("Passenger", passengerId));
            assertPassengerAccess(passenger, principal);
            return registeredPaymentMethodRepository.findByPassenger_PassengerIdOrderByCreatedAtDesc(passengerId)
                    .stream()
                    .map(this::toPaymentMethodResponse)
                    .toList();
        }
        if (isFinanceOrAdminPaymentMethodViewer(principal)) {
            return registeredPaymentMethodRepository.findAll().stream()
                    .map(this::toPaymentMethodResponse)
                    .toList();
        }
        return registeredPaymentMethodRepository
                .findByPassenger_User_UserIdOrderByCreatedAtDesc(principal.getUserId())
                .stream()
                .map(this::toPaymentMethodResponse)
                .toList();
    }

    @Transactional
    public void revokePaymentMethod(UUID paymentMethodId, CasmsPrincipal principal) {
        RegisteredPaymentMethod method = registeredPaymentMethodRepository.findById(paymentMethodId)
                .orElseThrow(() -> new ResourceNotFoundException("RegisteredPaymentMethod", paymentMethodId));
        assertPassengerAccess(method.getPassenger(), principal);
        method.setStatus("REVOKED");
        method.setDefault(false);
        registeredPaymentMethodRepository.save(method);
    }

    // =========================================================================
    // 4. INTERNATIONAL PAYMENT GATEWAY OPERATIONS (AUTHORIZE, CAPTURE, CHARGE, REFUND, WEBHOOK)
    // =========================================================================
    @Transactional
    public GatewayPaymentResponse authorizePayment(
            AuthorizePaymentRequest request,
            CasmsPrincipal principal) {
        assertActivePrincipal(principal);
        String idempotencyKey = request.idempotencyKey().trim();
        String baseCurr = request.currency().trim().toUpperCase(Locale.ROOT);
        BigDecimal requestedAmount = request.amount().setScale(4, RoundingMode.HALF_UP);

        Optional<Payment> existing = paymentRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            Payment existingPayment = existing.get();
            assertPaymentReadAccess(existingPayment, principal);
            assertGatewayIdempotencyReplayMatches(
                    existingPayment,
                    "AUTHORIZE",
                    request.accountId(),
                    request.bookingId(),
                    request.registeredPaymentMethodId(),
                    requestedAmount,
                    baseCurr);
            return toGatewayPaymentResponse(existingPayment);
        }

        PaymentTarget target = resolvePaymentTarget(request.accountId(), request.bookingId(), principal);
        if (target.booking() != null) {
            BookingPaymentGuard.assertBookingEligibleForCollection(
                    target.booking(),
                    baseCurr,
                    requestedAmount,
                    paymentRepository.findForBooking(target.booking().getBookingId()),
                    refundRepository.findForBooking(target.booking().getBookingId()),
                    Instant.now());
        }
        TokenResolution tokenRes = resolveToken(
                request.registeredPaymentMethodId(), request.paymentToken(), target, principal);
        assertGatewayAvailable();

        String settlementCurr = request.settlementCurrency() != null && !request.settlementCurrency().isBlank()
                ? request.settlementCurrency().trim().toUpperCase(Locale.ROOT)
                : baseCurr;

        var fxResult = currencyExchangeService.convertForSettlement(
                requestedAmount, baseCurr, settlementCurr, Boolean.TRUE.equals(request.customerDccConsent()));

        Payment payment = new Payment();
        payment.setOnboardAccount(target.account());
        payment.setBooking(target.booking());
        payment.setRegisteredPaymentMethod(tokenRes.method());
        payment.setProvider(tokenRes.provider());
        payment.setPaymentToken(tokenRes.token());
        payment.setOperationType(PaymentOperationType.Collect);
        payment.setPaymentMethod(PaymentMethod.TokenizedCard);
        payment.setRequestedAmount(requestedAmount);
        payment.setCurrency(baseCurr);
        payment.setOriginalAmount(requestedAmount);
        payment.setOriginalCurrency(baseCurr);
        payment.setConvertedAmount(fxResult.convertedAmount());
        payment.setSettlementCurrency(settlementCurr);
        payment.setExchangeRateApplied(fxResult.exchangeRate());
        payment.setExchangeRateSource(fxResult.rateSource());
        payment.setExchangeRateTimestamp(fxResult.effectiveAt());
        payment.setRequestedAt(Instant.now());
        payment.setStatus(PaymentStatus.Initiated);
        payment.setIdempotencyKey(idempotencyKey);
        payment = paymentRepository.save(payment);

        // Call external payment gateway abstraction
        GatewayResult gwResult = paymentGateway.authorize(new GatewayPaymentRequest(
                tokenRes.token(),
                fxResult.convertedAmount(),
                settlementCurr,
                idempotencyKey,
                request.description() != null ? request.description() : "Cruise Onboard Pre-Authorization",
                target.account() != null ? target.account().getOnboardAccountId().toString() : null
        ));

        recordPaymentAttempt(payment, "AUTHORIZE", fxResult.convertedAmount(), settlementCurr, idempotencyKey, gwResult);

        if (gwResult.successful()) {
            payment.setStatus(PaymentStatus.Authorized);
            payment.setAuthorizedAmount(requestedAmount);
            payment.setAuthorizedAt(gwResult.processedAt());
            payment.setProcessorReference(gwResult.providerTransactionId());

            if (target.account() != null) {
                BigDecimal currentPreAuth = target.account().getPreAuthorizedAmount() != null
                        ? target.account().getPreAuthorizedAmount()
                        : BigDecimal.ZERO;
                target.account().setPreAuthorizedAmount(currentPreAuth.add(requestedAmount));
                onboardAccountRepository.save(target.account());
            }
        } else if (gwResult.uncertainOrTimeout()) {
            payment.setStatus(PaymentStatus.Pending);
            payment.setProcessorReference(gwResult.providerTransactionId());
            payment.setFailureReason(gwResult.errorMessage());
        } else {
            payment.setStatus(PaymentStatus.Failed);
            payment.setProcessorReference(gwResult.providerTransactionId());
            payment.setFailureReason(gwResult.errorMessage());
        }

        Payment saved = paymentRepository.save(payment);
        return toGatewayPaymentResponse(saved);
    }

    @Transactional
    public GatewayPaymentResponse capturePayment(
            CapturePaymentRequest request,
            CasmsPrincipal principal) {
        assertFinanceStaffAccess(principal, "Only authorized staff can capture authorized payments");
        Payment payment = lockPaymentInCanonicalOrder(request.paymentId());

        if (payment.getStatus() == PaymentStatus.Captured || payment.getStatus() == PaymentStatus.Confirmed) {
            return toGatewayPaymentResponse(payment);
        }
        if (payment.getStatus() != PaymentStatus.Authorized) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "PAYMENT_NOT_AUTHORIZED",
                    "Only AUTHORIZED payments can be captured (current status: " + payment.getStatus() + ")");
        }

        BigDecimal captureAmt = request.captureAmount().setScale(4, RoundingMode.HALF_UP);
        BigDecimal maxAuthorized = payment.getAuthorizedAmount() != null
                ? payment.getAuthorizedAmount()
                : payment.getRequestedAmount();
        if (captureAmt.compareTo(maxAuthorized) > 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "CAPTURE_EXCEEDS_AUTHORIZED_AMOUNT",
                    "Capture amount " + captureAmt + " cannot exceed authorized amount " + maxAuthorized);
        }
        if (payment.getBooking() != null) {
            BookingPaymentGuard.assertBookingEligibleForCollection(
                    payment.getBooking(),
                    payment.getCurrency(),
                    captureAmt,
                    paymentRepository.findForBooking(payment.getBooking().getBookingId()),
                    refundRepository.findForBooking(payment.getBooking().getBookingId()),
                    Instant.now());
        }

        assertGatewayAvailable();

        GatewayResult gwResult = paymentGateway.capture(
                payment.getProcessorReference(),
                captureAmt,
                payment.getCurrency(),
                request.idempotencyKey().trim());

        recordPaymentAttempt(payment, "CAPTURE", captureAmt, payment.getCurrency(), request.idempotencyKey().trim(), gwResult);

        if (gwResult.successful()) {
            payment.setStatus(PaymentStatus.Captured);
            payment.setCapturedAmount(captureAmt);
            payment.setConfirmedAmount(captureAmt);
            payment.setCapturedAt(gwResult.processedAt());
            payment.setConfirmedAt(gwResult.processedAt());
        } else {
            payment.setStatus(PaymentStatus.Failed);
            payment.setFailureReason(gwResult.errorMessage());
        }

        Payment saved = paymentRepository.save(payment);
        if (gwResult.successful() && saved.getBooking() != null) {
            paymentService.allocateInstallmentsAndSync(saved.getBooking());
        }
        return toGatewayPaymentResponse(saved);
    }

    @Transactional
    public GatewayPaymentResponse chargePayment(
            DirectChargePaymentRequest request,
            CasmsPrincipal principal) {
        assertActivePrincipal(principal);
        String idempotencyKey = request.idempotencyKey().trim();
        String baseCurr = request.currency().trim().toUpperCase(Locale.ROOT);
        BigDecimal requestedAmount = request.amount().setScale(4, RoundingMode.HALF_UP);

        Optional<Payment> existing = paymentRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            Payment existingPayment = existing.get();
            assertPaymentReadAccess(existingPayment, principal);
            assertGatewayIdempotencyReplayMatches(
                    existingPayment,
                    "CHARGE",
                    request.accountId(),
                    request.bookingId(),
                    request.registeredPaymentMethodId(),
                    requestedAmount,
                    baseCurr);
            return toGatewayPaymentResponse(existingPayment);
        }

        PaymentTarget target = resolvePaymentTarget(request.accountId(), request.bookingId(), principal);
        if (target.booking() != null) {
            BookingPaymentGuard.assertBookingEligibleForCollection(
                    target.booking(),
                    baseCurr,
                    requestedAmount,
                    paymentRepository.findForBooking(target.booking().getBookingId()),
                    refundRepository.findForBooking(target.booking().getBookingId()),
                    Instant.now());
        }
        TokenResolution tokenRes = resolveToken(
                request.registeredPaymentMethodId(), request.paymentToken(), target, principal);
        assertGatewayAvailable();

        String settlementCurr = request.settlementCurrency() != null && !request.settlementCurrency().isBlank()
                ? request.settlementCurrency().trim().toUpperCase(Locale.ROOT)
                : baseCurr;

        var fxResult = currencyExchangeService.convertForSettlement(
                requestedAmount, baseCurr, settlementCurr, Boolean.TRUE.equals(request.customerDccConsent()));

        Payment payment = new Payment();
        payment.setOnboardAccount(target.account());
        payment.setBooking(target.booking());
        payment.setRegisteredPaymentMethod(tokenRes.method());
        payment.setProvider(tokenRes.provider());
        payment.setPaymentToken(tokenRes.token());
        payment.setOperationType(PaymentOperationType.Collect);
        payment.setPaymentMethod(PaymentMethod.TokenizedCard);
        payment.setRequestedAmount(requestedAmount);
        payment.setCurrency(baseCurr);
        payment.setOriginalAmount(requestedAmount);
        payment.setOriginalCurrency(baseCurr);
        payment.setConvertedAmount(fxResult.convertedAmount());
        payment.setSettlementCurrency(settlementCurr);
        payment.setExchangeRateApplied(fxResult.exchangeRate());
        payment.setExchangeRateSource(fxResult.rateSource());
        payment.setExchangeRateTimestamp(fxResult.effectiveAt());
        payment.setRequestedAt(Instant.now());
        payment.setStatus(PaymentStatus.Initiated);
        payment.setIdempotencyKey(idempotencyKey);
        payment = paymentRepository.save(payment);

        GatewayResult gwResult = paymentGateway.charge(new GatewayPaymentRequest(
                tokenRes.token(),
                fxResult.convertedAmount(),
                settlementCurr,
                idempotencyKey,
                request.description() != null ? request.description() : "Cruise Direct Charge",
                target.account() != null ? target.account().getOnboardAccountId().toString() : null
        ));

        recordPaymentAttempt(payment, "CHARGE", fxResult.convertedAmount(), settlementCurr, idempotencyKey, gwResult);

        if (gwResult.successful()) {
            payment.setStatus(PaymentStatus.Captured);
            payment.setCapturedAmount(requestedAmount);
            payment.setConfirmedAmount(requestedAmount);
            payment.setCapturedAt(gwResult.processedAt());
            payment.setConfirmedAt(gwResult.processedAt());
            payment.setProcessorReference(gwResult.providerTransactionId());
        } else if (gwResult.uncertainOrTimeout()) {
            payment.setStatus(PaymentStatus.Pending);
            payment.setProcessorReference(gwResult.providerTransactionId());
            payment.setFailureReason(gwResult.errorMessage());
        } else {
            payment.setStatus(PaymentStatus.Failed);
            payment.setProcessorReference(gwResult.providerTransactionId());
            payment.setFailureReason(gwResult.errorMessage());
        }

        Payment saved = paymentRepository.save(payment);
        if (gwResult.successful() && saved.getBooking() != null) {
            paymentService.allocateInstallmentsAndSync(saved.getBooking());
        }
        return toGatewayPaymentResponse(saved);
    }

    @Transactional
    public GatewayPaymentResponse refundGatewayPayment(
            UUID paymentId,
            GatewayRefundRequest request,
            CasmsPrincipal principal) {
        if (principal == null
                || !principal.isEnabled()
                || !principal.isAccountNonLocked()
                || !principal.hasRole(Role.FINANCE_OFFICER)) {
            throw new AccessDeniedException("Only Finance can refund gateway payments");
        }
        Payment payment = lockPaymentInCanonicalOrder(paymentId);

        String requestKey = request.idempotencyKey().strip();
        BigDecimal refundAmt = request.refundAmount().setScale(4, RoundingMode.HALF_UP);
        var prior = paymentAttemptRepository.findFirstByPayment_PaymentIdAndOperationAndIdempotencyKeyOrderByAttemptNoDesc(
                paymentId, "REFUND", requestKey);
        if (prior.isPresent()) {
            var attempt = prior.get();
            if (refundAmt.compareTo(attempt.getAmount()) != 0) {
                throw new BusinessException(HttpStatus.CONFLICT, "GATEWAY_REFUND_REPLAY_CONFLICT",
                        "Khóa hoàn tiền đã được dùng với số tiền khác.");
            }
            if ("SUCCESS".equals(attempt.getStatus())) return toGatewayPaymentResponse(payment);
            throw new BusinessException(HttpStatus.CONFLICT, "GATEWAY_REFUND_REVIEW_REQUIRED",
                    "Cần đối soát lần hoàn tiền trước khi thử lại.");
        }

        if (payment.getStatus() != PaymentStatus.Captured
                && payment.getStatus() != PaymentStatus.Confirmed
                && payment.getStatus() != PaymentStatus.PartiallyRefunded) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "PAYMENT_NOT_REFUNDABLE",
                    "Only CAPTURED/CONFIRMED payments can be refunded (current status: " + payment.getStatus() + ")");
        }

        BigDecimal captured = RefundBalance.eligible(payment);
        BigDecimal alreadyRefunded = RefundBalance.gatewayRefunded(payment);
        BigDecimal remaining = RefundBalance.remaining(payment,
                refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(paymentId));

        if (refundAmt.compareTo(remaining) > 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "REFUND_EXCEEDS_REMAINING_CAPTURED_BALANCE",
                    "Refund amount " + refundAmt + " exceeds remaining refundable amount " + remaining);
        }

        assertGatewayAvailable();

        GatewayResult gwResult = paymentGateway.refund(
                payment.getProcessorReference(),
                refundAmt,
                payment.getCurrency(),
                request.reason(),
                requestKey);

        recordPaymentAttempt(payment, "REFUND", refundAmt, payment.getCurrency(), requestKey, gwResult);

        if (!gwResult.successful()) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GATEWAY_REFUND_FAILED",
                    gwResult.errorMessage() != null ? gwResult.errorMessage() : "Gateway refund failed");
        }

        BigDecimal newRefundedTotal = alreadyRefunded.add(refundAmt);
        payment.setRefundedAmount(newRefundedTotal);
        if (newRefundedTotal.compareTo(captured) >= 0) {
            payment.setStatus(PaymentStatus.Refunded);
        } else {
            payment.setStatus(PaymentStatus.PartiallyRefunded);
        }

        Payment saved = paymentRepository.save(payment);
        if (gwResult.successful() && saved.getBooking() != null) {
            paymentService.allocateInstallmentsAndSync(saved.getBooking());
        }
        return toGatewayPaymentResponse(saved);
    }

    @Transactional(readOnly = true)
    public GatewayPaymentResponse getGatewayPayment(UUID paymentId, CasmsPrincipal principal) {
        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));
        assertPaymentReadAccess(payment, principal);
        return toGatewayPaymentResponse(payment);
    }

    @Transactional(readOnly = true)
    public GatewayPaymentResponse queryAndSyncPaymentStatus(UUID paymentId, CasmsPrincipal principal) {
        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));
        assertPaymentReadAccess(payment, principal);
        // REV-05: GET /status is strictly non-mutating; settlement transitions occur only via
        // authenticated staff capture or verified provider webhooks under Booking -> Payment lock.
        return toGatewayPaymentResponse(payment);
    }

    private void assertPaymentReadAccess(Payment payment, CasmsPrincipal principal) {
        if (principal == null) {
            throw new AccessDeniedException(
                    "Authentication is required to access payment details");
        }
        if (payment.getOnboardAccount() != null) {
            assertAccountReadAccess(payment.getOnboardAccount(), principal);
            return;
        }
        if (hasPermSafe(principal, Permission.PAYMENT_READ)
                || hasPermSafe(principal, Permission.PAYMENT_PROCESS)) {
            return;
        }
        if (payment.getBooking() != null
                && payment.getBooking().getBookedByUser() != null
                && principal.getUserId().equals(payment.getBooking().getBookedByUser().getUserId())) {
            return;
        }
        throw new AccessDeniedException(
                "You do not have permission to access this payment");
    }

    @Transactional
    public Map<String, Object> processGatewayWebhook(
            String provider,
            String signatureHeader,
            String rawPayloadJson,
            com.fasterxml.jackson.databind.ObjectMapper objectMapper)
            throws com.fasterxml.jackson.core.JsonProcessingException {
        assertGatewayAvailable();
        if (rawPayloadJson == null
                || rawPayloadJson.isBlank()
                || !paymentGateway.verifyWebhookSignature(rawPayloadJson, signatureHeader)) {
            throw new BusinessException(
                    HttpStatus.UNAUTHORIZED,
                    "WEBHOOK_SIGNATURE_INVALID",
                    "Invalid HMAC-SHA256 webhook signature");
        }
        WebhookNotificationPayload payload;
        try {
            payload = objectMapper.readValue(rawPayloadJson, WebhookNotificationPayload.class);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_WEBHOOK_PAYLOAD",
                    "Malformed webhook notification payload");
        }
        if (payload == null
                || payload.externalEventId() == null
                || payload.externalEventId().isBlank()
                || payload.eventType() == null
                || payload.eventType().isBlank()) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_WEBHOOK_PAYLOAD",
                    "Webhook payload requires non-blank externalEventId and eventType");
        }
        return processVerifiedGatewayWebhook(provider, rawPayloadJson, payload);
    }

    @Transactional
    public Map<String, Object> processGatewayWebhook(
            String provider,
            String signatureHeader,
            String rawPayloadJson,
            WebhookNotificationPayload payload) {
        assertGatewayAvailable();
        if (!paymentGateway.verifyWebhookSignature(rawPayloadJson, signatureHeader)) {
            throw new BusinessException(
                    HttpStatus.UNAUTHORIZED,
                    "WEBHOOK_SIGNATURE_INVALID",
                    "Invalid HMAC-SHA256 webhook signature");
        }
        return processVerifiedGatewayWebhook(provider, rawPayloadJson, payload);
    }

    private Map<String, Object> processVerifiedGatewayWebhook(
            String provider,
            String rawPayloadJson,
            WebhookNotificationPayload payload) {
        Optional<PaymentWebhookEvent> existingEvent =
                paymentWebhookEventRepository.findByExternalEventId(payload.externalEventId().trim());
        if (existingEvent.isPresent()) {
            return Map.of(
                    "webhookEventId", existingEvent.get().getWebhookEventId(),
                    "status", "DUPLICATE_IGNORED",
                    "externalEventId", payload.externalEventId());
        }

        Payment payment = resolveAndLockWebhookPaymentInCanonicalOrder(payload);

        PaymentWebhookEvent event = new PaymentWebhookEvent();
        event.setProvider(provider != null ? provider.toUpperCase(Locale.ROOT) : paymentGateway.getProviderName());
        event.setExternalEventId(payload.externalEventId().trim());
        event.setEventType(payload.eventType().trim());
        event.setPayment(payment);
        event.setSignatureVerified(true);
        event.setPayloadJson(rawPayloadJson);
        event.setReceivedAt(Instant.now());

        if (payment != null) {
            String eventType = payload.eventType().trim().toUpperCase(Locale.ROOT);
            boolean terminalState =
                    payment.getStatus() == PaymentStatus.Refunded
                            || payment.getStatus() == PaymentStatus.Cancelled;
            boolean alreadySettled =
                    payment.getStatus() == PaymentStatus.Confirmed
                            || payment.getStatus() == PaymentStatus.Captured
                            || payment.getStatus() == PaymentStatus.PartiallyRefunded;

            if (terminalState) {
                event.setProcessingStatus("IGNORED");
                event.setErrorMessage("Terminal payment state cannot be reversed by webhook");
            } else {
                switch (eventType) {
                    case "PAYMENT_AUTHORIZED" -> {
                        if (alreadySettled) {
                            event.setProcessingStatus("IGNORED");
                            event.setErrorMessage("Cannot downgrade settled payment to Authorized");
                        } else {
                            payment.setStatus(PaymentStatus.Authorized);
                            payment.setAuthorizedAmount(payload.amount() != null ? payload.amount() : payment.getRequestedAmount());
                            payment.setAuthorizedAt(Instant.now());
                            paymentRepository.save(payment);
                            event.setProcessingStatus("PROCESSED");
                        }
                    }
                    case "PAYMENT_CAPTURED", "PAYMENT_SUCCEEDED" -> {
                        if (payment.getBooking() != null
                                && (payment.getBooking().getBookingStatus() == com.casms.booking.enums.BookingStatus.Cancelled
                                        || BookingPaymentBalanceHelper.isHoldExpired(payment.getBooking(), Instant.now()))) {
                            // REV-03 / OQ-01: Never resurrect cancelled/expired booking, but conserve
                            // verified settlement evidence for Finance reconciliation/refund.
                            if ((payment.getProcessorReference() == null || payment.getProcessorReference().isBlank())
                                    && payload.processorReference() != null
                                    && !payload.processorReference().isBlank()) {
                                payment.setProcessorReference(payload.processorReference().trim());
                                paymentRepository.save(payment);
                            }
                            event.setProcessingStatus("RECONCILIATION_REQUIRED");
                            event.setErrorMessage(
                                    "Late verified settlement for cancelled/hold-expired booking; requires Finance reconciliation/refund"
                                            + (payload.processorReference() != null ? " (ref=" + payload.processorReference() + ")" : ""));
                        } else if (alreadySettled) {
                            event.setProcessingStatus("DUPLICATE_IGNORED");
                        } else {
                            payment.setStatus(PaymentStatus.Captured);
                            BigDecimal amt = payload.amount() != null ? payload.amount() : payment.getRequestedAmount();
                            payment.setCapturedAmount(amt);
                            payment.setConfirmedAmount(amt);
                            payment.setCapturedAt(Instant.now());
                            payment.setConfirmedAt(Instant.now());
                            paymentRepository.save(payment);
                            event.setProcessingStatus("PROCESSED");
                        }
                    }
                    case "PAYMENT_FAILED" -> {
                        if (alreadySettled) {
                            event.setProcessingStatus("IGNORED");
                            event.setErrorMessage("Cannot mark settled payment as Failed via webhook");
                        } else {
                            payment.setStatus(PaymentStatus.Failed);
                            payment.setFailureReason(payload.failureReason() != null ? payload.failureReason() : "Failed via webhook");
                            paymentRepository.save(payment);
                            event.setProcessingStatus("PROCESSED");
                        }
                    }
                    case "PAYMENT_REFUNDED" -> {
                        BigDecimal eligibleAmt = RefundBalance.eligible(payment);
                        BigDecimal alreadyRef = RefundBalance.gatewayRefunded(payment);
                        BigDecimal refundDelta = payload.amount() != null && payload.amount().signum() > 0
                                ? payload.amount()
                                : eligibleAmt.subtract(alreadyRef).max(BigDecimal.ZERO);
                        BigDecimal newTotal = alreadyRef.add(refundDelta);
                        if (eligibleAmt.signum() > 0 && newTotal.compareTo(eligibleAmt) > 0) {
                            newTotal = eligibleAmt;
                        }
                        payment.setRefundedAmount(newTotal);
                        if (eligibleAmt.signum() > 0 && newTotal.compareTo(eligibleAmt) >= 0) {
                            payment.setStatus(PaymentStatus.Refunded);
                        } else {
                            payment.setStatus(PaymentStatus.PartiallyRefunded);
                        }
                        paymentRepository.save(payment);
                        if (payment.getBooking() != null) {
                            paymentService.allocateInstallmentsAndSync(payment.getBooking());
                        }
                        event.setProcessingStatus("PROCESSED");
                    }
                    default -> {
                        log.info("Unhandled webhook eventType={}", payload.eventType());
                        event.setProcessingStatus("IGNORED");
                    }
                }
            }
        } else {
            event.setProcessingStatus("IGNORED");
            event.setErrorMessage("Target payment not found");
        }
        event.setProcessedAt(Instant.now());
        PaymentWebhookEvent savedEvent = paymentWebhookEventRepository.save(event);

        return Map.of(
                "webhookEventId", savedEvent.getWebhookEventId(),
                "status", savedEvent.getProcessingStatus(),
                "externalEventId", savedEvent.getExternalEventId());
    }

    // =========================================================================
    // 5. OFFLINE TRANSACTION SYNCHRONIZATION (IDEMPOTENT & CONFLICT DETECTION)
    // =========================================================================
    @Transactional
    public OfflineBatchSyncResponse syncOfflineTransactions(
            OfflineBatchSyncRequest request,
            CasmsPrincipal principal) {
        UUID batchId = request.batchId() != null ? request.batchId() : UUID.randomUUID();
        List<OfflineSyncItemResult> results = new ArrayList<>();

        int syncedCount = 0;
        int duplicateCount = 0;
        int conflictCount = 0;
        int failedCount = 0;

        for (OfflineTransactionItemRequest item : request.transactions()) {
            String idemKey = item.idempotencyKey().trim();
            Instant now = Instant.now();

            // Lock account first to serialize concurrent replay & prevent duplicate transactions
            Optional<OnboardAccount> accountOpt = onboardAccountRepository.findByIdForUpdate(item.accountId());
            if (accountOpt.isEmpty()) {
                saveOfflineSyncLog(batchId, request.posTerminalId(), item.deviceReference(),
                        null, null, idemKey, "SYNC_FAILED", "ACCOUNT_NOT_FOUND",
                        "Onboard account not found: " + item.accountId(), item.occurrenceTime(), now);
                failedCount++;
                results.add(new OfflineSyncItemResult(
                        null, idemKey, "SYNC_FAILED",
                        TransactionSyncStatus.SYNC_FAILED, "ACCOUNT_NOT_FOUND",
                        "Onboard account not found", item.occurrenceTime(), now));
                continue;
            }
            OnboardAccount account = accountOpt.get();
            BigDecimal amount = item.amount() != null ? item.amount().setScale(4, RoundingMode.HALF_UP) : null;
            TransactionType txType = item.transactionType() != null ? item.transactionType() : TransactionType.CHARGE;

            // 1. Idempotency check with payload fingerprint & prior-conflict protection
            Optional<OnboardTransaction> existingTx = onboardTransactionRepository.findByIdempotencyKey(idemKey);
            if (existingTx.isPresent()) {
                OnboardTransaction dup = existingTx.get();
                // NEVER return duplicate success if existing transaction is CONFLICT or FAILED!
                if (dup.getSyncStatus() == TransactionSyncStatus.CONFLICT
                        || dup.getSyncStatus() == TransactionSyncStatus.SYNC_FAILED
                        || dup.getStatus() == TransactionStatus.FAILED) {
                    saveOfflineSyncLog(batchId, request.posTerminalId(), item.deviceReference(),
                            dup, account, idemKey, "CONFLICT", "PRIOR_TRANSACTION_CONFLICT_OR_FAILED",
                            "Idempotency replay blocked: prior transaction is in state " + dup.getSyncStatus(),
                            item.occurrenceTime(), now);
                    conflictCount++;
                    results.add(new OfflineSyncItemResult(
                            dup.getTransactionId(), idemKey, "CONFLICT",
                            dup.getSyncStatus(), "PRIOR_TRANSACTION_CONFLICT_OR_FAILED",
                            "Prior transaction is in conflict or failed state", item.occurrenceTime(), dup.getSyncedAt()));
                    continue;
                }
                // Compare payload fingerprint (account, passenger, type, amount, currency)
                boolean sameAccount = dup.getOnboardAccount() != null
                        && account.getOnboardAccountId().equals(dup.getOnboardAccount().getOnboardAccountId());
                boolean sameAmount = amount != null && dup.getAmount() != null && amount.compareTo(dup.getAmount()) == 0;
                boolean sameCurrency = item.currency() != null && dup.getCurrencyCode() != null
                        && item.currency().trim().equalsIgnoreCase(dup.getCurrencyCode().trim());
                boolean sameType = dup.getTransactionType() == txType;
                boolean samePassenger = item.passengerId() == null
                        || (dup.getPassenger() != null && item.passengerId().equals(dup.getPassenger().getPassengerId()));
                if (!sameAccount || !sameAmount || !sameCurrency || !sameType || !samePassenger) {
                    saveOfflineSyncLog(batchId, request.posTerminalId(), item.deviceReference(),
                            dup, account, idemKey, "CONFLICT", "IDEMPOTENCY_PAYLOAD_MISMATCH",
                            "Same idempotencyKey received with different payload", item.occurrenceTime(), now);
                    conflictCount++;
                    results.add(new OfflineSyncItemResult(
                            dup.getTransactionId(), idemKey, "CONFLICT",
                            TransactionSyncStatus.CONFLICT, "IDEMPOTENCY_PAYLOAD_MISMATCH",
                            "Same idempotencyKey received with different payload", item.occurrenceTime(), now));
                    continue;
                }
                saveOfflineSyncLog(batchId, request.posTerminalId(), item.deviceReference(),
                        dup, dup.getOnboardAccount(), idemKey, "DUPLICATE_IGNORED", null,
                        "Idempotent replay: transaction already synchronized", item.occurrenceTime(), now);
                duplicateCount++;
                results.add(new OfflineSyncItemResult(
                        dup.getTransactionId(), idemKey, "DUPLICATE_IGNORED",
                        dup.getSyncStatus(), null, null, item.occurrenceTime(), dup.getSyncedAt()));
                continue;
            }

            // 2. Validate passenger scope strictly (NEVER fallback to primaryPassenger if invalid passengerId provided!)
            Passenger passenger;
            if (item.passengerId() != null) {
                Optional<Passenger> paxOpt = passengerRepository.findById(item.passengerId());
                boolean inBookingScope = paxOpt.isPresent() && isPassengerInAccountBookingScope(account, item.passengerId());
                if (paxOpt.isEmpty() || !inBookingScope) {
                    saveOfflineSyncLog(batchId, request.posTerminalId(), item.deviceReference(),
                            null, account, idemKey, "SYNC_FAILED", "PASSENGER_OUT_OF_SCOPE",
                            "Passenger " + item.passengerId() + " does not belong to account/booking scope",
                            item.occurrenceTime(), now);
                    failedCount++;
                    results.add(new OfflineSyncItemResult(
                            null, idemKey, "SYNC_FAILED",
                            TransactionSyncStatus.SYNC_FAILED, "PASSENGER_OUT_OF_SCOPE",
                            "Passenger does not belong to account/booking scope", item.occurrenceTime(), now));
                    continue;
                }
                passenger = paxOpt.get();
            } else {
                passenger = account.getPrimaryPassenger();
            }

            // 3. Validate amount, source, and POS terminal cruise scope
            if (amount == null || amount.signum() <= 0 || item.serviceReference() == null || item.serviceReference().isBlank()) {
                saveOfflineSyncLog(batchId, request.posTerminalId(), item.deviceReference(),
                        null, account, idemKey, "SYNC_FAILED", "INVALID_TRANSACTION_PAYLOAD",
                        "Amount must be positive and serviceReference is required", item.occurrenceTime(), now);
                failedCount++;
                results.add(new OfflineSyncItemResult(
                        null, idemKey, "SYNC_FAILED",
                        TransactionSyncStatus.SYNC_FAILED, "INVALID_TRANSACTION_PAYLOAD",
                        "Amount must be positive and serviceReference is required", item.occurrenceTime(), now));
                continue;
            }

            String baseCurr = account.getBaseCurrency() != null ? account.getBaseCurrency().trim() : "USD";
            LedgerTotals totals = computeLedgerTotals(account);

            String conflictCode = null;
            String conflictDetail = null;

            if (account.getStatus() != OnboardAccountStatus.ACTIVE) {
                conflictCode = "ACCOUNT_NOT_ACTIVE";
                conflictDetail = "Account was in state " + account.getStatus() + " during offline sync";
            } else if (item.currency() == null || !baseCurr.equalsIgnoreCase(item.currency().trim())) {
                conflictCode = "CURRENCY_MISMATCH";
                conflictDetail = "Offline transaction currency " + item.currency() + " mismatches base currency " + baseCurr;
            } else if (txType == TransactionType.CHARGE && amount.compareTo(totals.availableLimit()) > 0) {
                conflictCode = "OFFLINE_SPENDING_LIMIT_EXCEEDED";
                conflictDetail = "Offline charge " + amount + " exceeds available limit " + totals.availableLimit();
            }

            OnboardTransaction tx = new OnboardTransaction();
            tx.setOnboardAccount(account);
            tx.setPassenger(passenger);
            tx.setTransactionType(txType);
            tx.setAmount(amount);
            tx.setCurrencyCode(baseCurr);
            tx.setTransactionTime(item.occurrenceTime());
            tx.setServiceReference(item.serviceReference().trim());
            tx.setSourceType(item.serviceReference().trim());
            tx.setPosTerminalId(item.posTerminalId() != null ? item.posTerminalId() : request.posTerminalId());
            tx.setDeviceReference(item.deviceReference());
            tx.setIdempotencyKey(idemKey);
            tx.setDescription(item.description() != null ? item.description() : item.serviceReference());
            if (principal != null && principal.getUser() != null) {
                tx.setCreatedByUser(principal.getUser());
            }

            if (conflictCode != null) {
                tx.setStatus(TransactionStatus.FAILED);
                tx.setSyncStatus(TransactionSyncStatus.CONFLICT);
                tx.setSyncedAt(null);
                OnboardTransaction savedConflict = onboardTransactionRepository.save(tx);
                saveOfflineSyncLog(batchId, request.posTerminalId(), item.deviceReference(),
                        savedConflict, account, idemKey, "CONFLICT", conflictCode,
                        conflictDetail, item.occurrenceTime(), now);
                conflictCount++;
                results.add(new OfflineSyncItemResult(
                        savedConflict.getTransactionId(), idemKey, "CONFLICT",
                        TransactionSyncStatus.CONFLICT, conflictCode, conflictDetail, item.occurrenceTime(), now));
            } else {
                tx.setPostedAt(now);
                tx.setStatus(TransactionStatus.POSTED);
                tx.setSyncStatus(TransactionSyncStatus.SYNCED);
                tx.setSyncedAt(now);
                OnboardTransaction savedSynced = onboardTransactionRepository.save(tx);
                saveOfflineSyncLog(batchId, request.posTerminalId(), item.deviceReference(),
                        savedSynced, account, idemKey, "SYNCED", null,
                        null, item.occurrenceTime(), now);
                syncedCount++;
                results.add(new OfflineSyncItemResult(
                        savedSynced.getTransactionId(), idemKey, "SYNCED",
                        TransactionSyncStatus.SYNCED, null, null, item.occurrenceTime(), now));
            }
        }

        return new OfflineBatchSyncResponse(
                batchId,
                request.deviceReference(),
                request.transactions().size(),
                syncedCount,
                duplicateCount,
                conflictCount,
                failedCount,
                Instant.now(),
                results
        );
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getOfflineSyncStatus(UUID accountId, UUID batchId) {
        return getOfflineSyncStatus(accountId, batchId, null);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getOfflineSyncStatus(UUID accountId, UUID batchId, CasmsPrincipal principal) {
        if (accountId != null && principal != null) {
            OnboardAccount acc = onboardAccountRepository.findById(accountId)
                    .orElseThrow(() -> new ResourceNotFoundException("OnboardAccount", accountId));
            assertAccountReadAccess(acc, principal);
        } else if (accountId == null && batchId == null && principal != null) {
            boolean privileged = principal.hasRole(Role.ADMIN)
                    || principal.hasRole(Role.FINANCE_OFFICER)
                    || principal.hasRole(Role.OPERATIONS_MANAGER);
            if (!privileged) {
                throw new BusinessException(HttpStatus.FORBIDDEN, "OFFLINE_SYNC_STATUS_SCOPE_REQUIRED",
                        "Cần cung cấp accountId hoặc batchId thuộc phạm vi của bạn.");
            }
        }
        List<OfflineSyncLog> logs;
        if (batchId != null) {
            logs = offlineSyncLogRepository.findByBatchIdOrderBySyncedAtAsc(batchId);
        } else if (accountId != null) {
            logs = offlineSyncLogRepository.findByOnboardAccount_OnboardAccountIdOrderBySyncedAtDesc(accountId);
        } else {
            logs = offlineSyncLogRepository.findTop100ByOrderBySyncedAtDesc();
        }

        long synced = logs.stream().filter(l -> "SYNCED".equals(l.getSyncOutcome())).count();
        long conflicts = logs.stream().filter(l -> "CONFLICT".equals(l.getSyncOutcome())).count();
        long failed = logs.stream().filter(l -> "SYNC_FAILED".equals(l.getSyncOutcome())).count();
        long duplicates = logs.stream().filter(l -> "DUPLICATE_IGNORED".equals(l.getSyncOutcome())).count();

        return Map.of(
                "totalLogs", logs.size(),
                "syncedCount", synced,
                "conflictCount", conflicts,
                "failedCount", failed,
                "duplicateIgnoredCount", duplicates,
                "logs", logs.stream().map(l -> Map.of(
                        "syncLogId", l.getSyncLogId(),
                        "batchId", l.getBatchId(),
                        "idempotencyKey", l.getIdempotencyKey(),
                        "syncOutcome", l.getSyncOutcome(),
                        "conflictCode", l.getConflictCode() != null ? l.getConflictCode() : "",
                        "errorDetail", l.getErrorDetail() != null ? l.getErrorDetail() : "",
                        "occurrenceTime", l.getOccurrenceTime(),
                        "syncedAt", l.getSyncedAt()
                )).toList()
        );
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EdgeModeProperties edgeModeProperties;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EdgeSyncService edgeSyncService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EdgeOwnershipService edgeOwnershipService;

    private void applyEdgeSyncStatus(OnboardTransaction tx, Instant now) {
        if (edgeModeProperties != null && edgeModeProperties.isEdgeMode()) {
            tx.setSyncStatus(TransactionSyncStatus.PENDING);
            tx.setSyncedAt(null);
        } else {
            tx.setSyncStatus(TransactionSyncStatus.SYNCED);
            tx.setSyncedAt(now);
        }
    }

    private void recordFolioTransactionOutbox(OnboardTransaction tx, OnboardAccount account, UUID actorId) {
        UUID cruiseId = account != null && account.getCruise() != null
                ? account.getCruise().getCruiseId() : null;
        if (edgeOwnershipService != null && cruiseId != null) {
            edgeOwnershipService.requireWriteAllowed(cruiseId);
        }
        if (edgeModeProperties != null && edgeModeProperties.isEdgeMode()
                && edgeSyncService != null && cruiseId != null && tx.getTransactionId() != null) {
            Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("transactionId", tx.getTransactionId().toString());
            payload.put("onboardAccountId", account.getOnboardAccountId().toString());
            if (tx.getPassenger() != null) payload.put("passengerId", tx.getPassenger().getPassengerId().toString());
            payload.put("transactionType", tx.getTransactionType().name());
            payload.put("amount", tx.getAmount().toPlainString());
            payload.put("currencyCode", tx.getCurrencyCode());
            payload.put("transactionTime", tx.getTransactionTime().toString());
            payload.put("postedAt", tx.getPostedAt() != null ? tx.getPostedAt().toString() : tx.getTransactionTime().toString());
            payload.put("status", tx.getStatus().name());
            if (tx.getSourceType() != null) payload.put("sourceType", tx.getSourceType());
            if (tx.getOriginalTransaction() != null) payload.put("originalTransactionId", tx.getOriginalTransaction().getTransactionId().toString());
            if (tx.getIdempotencyKey() != null) payload.put("idempotencyKey", tx.getIdempotencyKey());
            if (tx.getDescription() != null) payload.put("description", tx.getDescription());
            if (actorId != null) payload.put("createdByUserId", actorId.toString());
            edgeSyncService.recordOutboxEvent(
                    cruiseId, "ONBOARD_TRANSACTION_POSTED", "ONBOARD_TRANSACTION",
                    tx.getTransactionId(), 1L, actorId, payload);
        }
    }

    private boolean isPassengerInAccountBookingScope(OnboardAccount account, UUID passengerId) {
        if (account == null || passengerId == null) return false;
        if (account.getPrimaryPassenger() != null && passengerId.equals(account.getPrimaryPassenger().getPassengerId())) {
            return true;
        }
        if (account.getOnboardAccountId() != null && onboardAccountMemberRepository != null) {
            return onboardAccountMemberRepository.findByOnboardAccount_OnboardAccountId(account.getOnboardAccountId())
                    .stream()
                    .anyMatch(m -> m.getPassenger() != null && passengerId.equals(m.getPassenger().getPassengerId()));
        }
        return false;
    }

    // =========================================================================
    // 6. END-OF-CRUISE SETTLEMENT & ACCOUNT CLOSURE RECONCILIATION
    // =========================================================================
    @Transactional
    public SettlementStatementResponse initiateSettlement(
            InitiateSettlementRequest request,
            CasmsPrincipal principal) {
        OnboardAccount account = onboardAccountRepository.findByIdForUpdate(request.accountId())
                .orElseThrow(() -> new ResourceNotFoundException("OnboardAccount", request.accountId()));
        assertAccountReadAccess(account, principal);

        // 1. Verify all onboard transactions have been synchronized
        List<OnboardTransaction> allTxs = onboardTransactionRepository
                .findByOnboardAccount_OnboardAccountIdOrderByTransactionTimeDesc(account.getOnboardAccountId());

        boolean hasUnsyncedOrConflict = allTxs.stream().anyMatch(tx ->
                tx.getSyncStatus() == TransactionSyncStatus.NOT_SYNCED
                        || tx.getSyncStatus() == TransactionSyncStatus.SYNCING
                        || tx.getSyncStatus() == TransactionSyncStatus.PENDING
                        || tx.getSyncStatus() == TransactionSyncStatus.SYNC_FAILED
                        || tx.getSyncStatus() == TransactionSyncStatus.CONFLICT);

        if (hasUnsyncedOrConflict) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "UNSYNCHRONIZED_OFFLINE_TRANSACTIONS",
                    "Cannot initiate end-of-cruise settlement while unsynchronized or conflicted offline transactions exist");
        }

        // 2. Check unresolved charge disputes
        boolean hasOpenDisputes = chargeDisputeRepository
                .findByCharge_Transaction_OnboardAccount_OnboardAccountIdOrderByReportedAtDesc(account.getOnboardAccountId())
                .stream()
                .anyMatch(d -> d.getStatus() == ChargeDisputeStatus.OPEN || d.getStatus() == ChargeDisputeStatus.UNDER_REVIEW);

        LedgerTotals totals = computeLedgerTotals(account);
        String baseCurr = account.getBaseCurrency() != null ? account.getBaseCurrency().trim() : "USD";

        FinalSettlement settlement = new FinalSettlement();
        settlement.setOnboardAccount(account);
        settlement.setBaseCurrency(baseCurr);
        settlement.setSourceCutoffAt(Instant.now());
        settlement.setTotalChargesSnapshot(totals.totalCharges());
        settlement.setTotalRefundsSnapshot(totals.totalRefunds());
        settlement.setTotalPaymentsSnapshot(totals.totalPayments());
        settlement.setPaidAmount(totals.totalPayments());
        settlement.setOutstandingBalanceSnapshot(totals.outstandingBalance());
        settlement.setAmountDueSnapshot(totals.outstandingBalance());
        settlement.setRefundDueSnapshot(totals.refundDue());
        settlement.setStartedAt(Instant.now());
        if (principal != null && principal.getUserId() != null) {
            settlement.setHandledByUserId(principal.getUserId());
        }

        if (hasOpenDisputes) {
            settlement.setStatus(FinalSettlementStatus.Disputed);
            settlement.setNotes("Account has open charge disputes requiring Finance resolution before final closure");
        } else if (totals.outstandingBalance().signum() == 0) {
            settlement.setStatus(FinalSettlementStatus.Completed);
            settlement.setCompletedAt(Instant.now());
            account.setStatus(OnboardAccountStatus.CLOSED);
            account.setClosedAt(Instant.now());
            onboardAccountRepository.save(account);
        } else {
            settlement.setStatus(FinalSettlementStatus.Pending);
        }

        FinalSettlement savedSettlement = finalSettlementRepository.save(settlement);

        // Save itemized SettlementItem rows
        List<SettlementItem> items = new ArrayList<>();
        for (OnboardTransaction tx : allTxs) {
            if (tx.getStatus() == TransactionStatus.POSTED) {
                SettlementItem item = new SettlementItem();
                item.setFinalSettlement(savedSettlement);
                item.setSourceTransaction(tx);
                item.setItemType(
                        tx.getTransactionType() == TransactionType.VOID
                                ? "REVERSAL"
                                : tx.getTransactionType().name());
                String desc = tx.getDescription() != null && !tx.getDescription().isBlank()
                        ? tx.getDescription()
                        : (tx.getServiceReference() != null && !tx.getServiceReference().isBlank()
                                ? tx.getServiceReference()
                                : "Onboard " + tx.getTransactionType().name());
                item.setDescription(desc);
                item.setAmount(tx.getAmount());
                item.setCurrency(baseCurr);
                item.setOccurredAt(tx.getTransactionTime());
                items.add(settlementItemRepository.save(item));
            }
        }

        return toSettlementResponse(savedSettlement, account, items);
    }

    @Transactional
    public SettlementStatementResponse processSettlement(
            UUID settlementId,
            ProcessSettlementRequest request,
            CasmsPrincipal principal) {
        FinalSettlement settlement = finalSettlementRepository.findById(settlementId)
                .orElseThrow(() -> new ResourceNotFoundException("FinalSettlement", settlementId));

        OnboardAccount account = onboardAccountRepository.findByIdForUpdate(
                        settlement.getOnboardAccount().getOnboardAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("OnboardAccount", settlement.getOnboardAccount().getOnboardAccountId()));
        assertAccountReadAccess(account, principal);

        if (settlement.getStatus() == FinalSettlementStatus.Completed
                || settlement.getStatus() == FinalSettlementStatus.Settled) {
            return getSettlement(settlementId, principal);
        }

        if (settlement.getStatus() == FinalSettlementStatus.Disputed
                && !Boolean.TRUE.equals(request.authorizedExceptionClose())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "SETTLEMENT_DISPUTED",
                    "Cannot close account while disputed charges remain unresolved");
        }

        LedgerTotals totals = computeLedgerTotals(account);
        BigDecimal outstanding = totals.outstandingBalance();

        if (outstanding.signum() == 0) {
            settlement.setStatus(FinalSettlementStatus.Completed);
            settlement.setOutstandingBalanceSnapshot(BigDecimal.ZERO);
            settlement.setAmountDueSnapshot(BigDecimal.ZERO);
            settlement.setCompletedAt(Instant.now());
            account.setStatus(OnboardAccountStatus.CLOSED);
            account.setClosedAt(Instant.now());
            onboardAccountRepository.save(account);
            finalSettlementRepository.save(settlement);
            return getSettlement(settlementId, principal);
        }

        BigDecimal amountToCollect = request.paymentAmount() != null
                ? request.paymentAmount().setScale(4, RoundingMode.HALF_UP)
                : outstanding;

        if (amountToCollect.compareTo(outstanding) < 0 && !Boolean.TRUE.equals(request.allowPartialPayment())) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "PARTIAL_PAYMENT_NOT_PERMITTED",
                    "Partial settlement payment (" + amountToCollect + " < " + outstanding + ") requires allowPartialPayment=true");
        }
        if (amountToCollect.compareTo(outstanding) > 0) {
            amountToCollect = outstanding;
        }

        settlement.setStatus(FinalSettlementStatus.Processing);
        finalSettlementRepository.save(settlement);

        GatewayPaymentResponse paymentResult;
        if (request.existingAuthorizedPaymentId() != null) {
            paymentResult = capturePayment(
                    new CapturePaymentRequest(request.existingAuthorizedPaymentId(), amountToCollect, request.idempotencyKey()),
                    principal);
        } else {
            paymentResult = chargePayment(
                    new DirectChargePaymentRequest(
                            account.getOnboardAccountId(),
                            null,
                            request.registeredPaymentMethodId(),
                            null,
                            amountToCollect,
                            account.getBaseCurrency(),
                            request.settlementCurrency(),
                            request.customerDccConsent(),
                            request.idempotencyKey(),
                            "End-of-Cruise Final Settlement " + settlementId),
                    principal);
        }

        if (paymentResult.status() == PaymentStatus.Captured || paymentResult.status() == PaymentStatus.Confirmed) {
            BigDecimal remainingAfterPayment = outstanding.subtract(amountToCollect).max(BigDecimal.ZERO);
            settlement.setTotalPaymentsSnapshot(totals.totalPayments().add(amountToCollect));
            settlement.setPaidAmount(totals.totalPayments().add(amountToCollect));
            settlement.setOutstandingBalanceSnapshot(remainingAfterPayment);
            settlement.setAmountDueSnapshot(remainingAfterPayment);

            Payment settledPayment = paymentRepository.findById(paymentResult.paymentId()).orElse(null);
            if (settledPayment != null) {
                settledPayment.setFinalSettlement(settlement);
                paymentRepository.save(settledPayment);

                SettlementItem paymentItem = new SettlementItem();
                paymentItem.setFinalSettlement(settlement);
                paymentItem.setSourcePayment(settledPayment);
                paymentItem.setItemType("PAYMENT");
                paymentItem.setDescription("Settlement Payment Ref: " + settledPayment.getProcessorReference());
                paymentItem.setAmount(amountToCollect);
                paymentItem.setCurrency(account.getBaseCurrency());
                paymentItem.setOccurredAt(Instant.now());
                settlementItemRepository.save(paymentItem);
            }

            if (remainingAfterPayment.signum() == 0) {
                settlement.setStatus(FinalSettlementStatus.Completed);
                settlement.setCompletedAt(Instant.now());
                account.setStatus(OnboardAccountStatus.CLOSED);
                account.setClosedAt(Instant.now());
                onboardAccountRepository.save(account);
            } else {
                settlement.setStatus(FinalSettlementStatus.PartiallyPaid);
                settlement.setNotes("Partially settled; remaining balance: " + remainingAfterPayment + " " + account.getBaseCurrency());
            }
        } else {
            settlement.setStatus(FinalSettlementStatus.Failed);
            settlement.setNotes("Payment collection failed: " + paymentResult.failureReason() + ". Safe to retry with a new idempotencyKey.");
        }

        finalSettlementRepository.save(settlement);
        return getSettlement(settlementId, principal);
    }

    @Transactional(readOnly = true)
    public SettlementStatementResponse getSettlement(UUID settlementId, CasmsPrincipal principal) {
        FinalSettlement settlement = finalSettlementRepository.findById(settlementId)
                .orElseThrow(() -> new ResourceNotFoundException("FinalSettlement", settlementId));
        OnboardAccount account = settlement.getOnboardAccount();
        assertAccountReadAccess(account, principal);

        List<SettlementItem> items = settlementItemRepository
                .findByFinalSettlement_FinalSettlementIdOrderByOccurredAtAsc(settlementId);
        return toSettlementResponse(settlement, account, items);
    }

    @Transactional(readOnly = true)
    public SettlementStatementResponse getAccountSettlement(UUID accountId, CasmsPrincipal principal) {
        OnboardAccount account = onboardAccountRepository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("OnboardAccount", accountId));
        assertAccountReadAccess(account, principal);

        FinalSettlement settlement = finalSettlementRepository
                .findFirstByOnboardAccount_OnboardAccountIdOrderByStartedAtDesc(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("FinalSettlement for account", accountId));

        List<SettlementItem> items = settlementItemRepository
                .findByFinalSettlement_FinalSettlementIdOrderByOccurredAtAsc(settlement.getFinalSettlementId());
        return toSettlementResponse(settlement, account, items);
    }

    // =========================================================================
    // INTERNAL HELPERS & LEDGER COMPUTATION
    // =========================================================================
    private record LedgerTotals(
            BigDecimal spendingLimit,
            BigDecimal totalCharges,
            BigDecimal totalRefunds,
            BigDecimal totalPayments,
            BigDecimal outstandingBalance,
            BigDecimal refundDue,
            BigDecimal availableLimit
    ) {}

    private LedgerTotals computeLedgerTotals(OnboardAccount account) {
        UUID accountId = account.getOnboardAccountId();
        BigDecimal limit = account.getCreditLimit() != null
                ? account.getCreditLimit().setScale(4, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

        List<OnboardTransaction> postedTxs = onboardTransactionRepository
                .findByOnboardAccount_OnboardAccountIdOrderByTransactionTimeDesc(accountId)
                .stream()
                .filter(t -> t.getStatus() == TransactionStatus.POSTED)
                .toList();

        BigDecimal totalCharges = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal totalRefunds = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal txPayments = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

        for (OnboardTransaction tx : postedTxs) {
            if (tx.getTransactionType() == TransactionType.CHARGE
                    || (tx.getTransactionType() == TransactionType.ADJUSTMENT && tx.getAmount().signum() > 0)) {
                totalCharges = totalCharges.add(tx.getAmount());
            } else if (tx.getTransactionType() == TransactionType.REFUND
                    || tx.getTransactionType() == TransactionType.REVERSAL
                    || tx.getTransactionType() == TransactionType.VOID) {
                totalRefunds = totalRefunds.add(tx.getAmount().abs());
            } else if (tx.getTransactionType() == TransactionType.PAYMENT) {
                txPayments = txPayments.add(tx.getAmount().abs());
            }
        }

        BigDecimal gatewayPayments = paymentRepository
                .findByOnboardAccount_OnboardAccountIdOrderByRequestedAtDesc(accountId)
                .stream()
                .filter(p -> p.getStatus() == PaymentStatus.Captured
                        || p.getStatus() == PaymentStatus.Confirmed
                        || p.getStatus() == PaymentStatus.PartiallyRefunded)
                .map(p -> {
                    BigDecimal cap = p.getCapturedAmount() != null
                            ? p.getCapturedAmount()
                            : (p.getConfirmedAmount() != null ? p.getConfirmedAmount() : BigDecimal.ZERO);
                    BigDecimal ref = p.getRefundedAmount() != null ? p.getRefundedAmount() : BigDecimal.ZERO;
                    return cap.subtract(ref).max(BigDecimal.ZERO);
                })
                .reduce(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP), BigDecimal::add);

        BigDecimal totalPayments = txPayments.add(gatewayPayments).setScale(4, RoundingMode.HALF_UP);
        BigDecimal net = totalCharges.subtract(totalRefunds).subtract(totalPayments).setScale(4, RoundingMode.HALF_UP);

        BigDecimal outstandingBalance = net.max(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
        BigDecimal refundDue = net.signum() < 0 ? net.abs() : BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        BigDecimal availableLimit = limit.subtract(outstandingBalance).max(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));

        return new LedgerTotals(limit, totalCharges, totalRefunds, totalPayments, outstandingBalance, refundDue, availableLimit);
    }

    private record PaymentTarget(OnboardAccount account, Booking booking) {}

    private PaymentTarget resolvePaymentTarget(UUID accountId, UUID bookingId, CasmsPrincipal principal) {
        if (accountId != null && bookingId != null) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "PAYMENT_TARGET_AMBIGUOUS",
                    "Specify either accountId or bookingId, not both");
        }
        OnboardAccount account = null;
        Booking booking = null;
        if (accountId != null) {
            account = onboardAccountRepository.findById(accountId)
                    .orElseThrow(() -> new ResourceNotFoundException("OnboardAccount", accountId));
            assertAccountReadAccess(account, principal);
        }
        if (bookingId != null) {
            booking = bookingRepository.findByIdForUpdate(bookingId)
                    .or(() -> bookingRepository.findById(bookingId))
                    .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));
            BookingPaymentGuard.assertBookingPaymentActorAccess(booking, principal);
        }
        if (account == null && booking == null) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "PAYMENT_TARGET_REQUIRED",
                    "Either accountId or bookingId must be provided");
        }
        return new PaymentTarget(account, booking);
    }

    private record TokenResolution(RegisteredPaymentMethod method, String token, String provider) {}

    private TokenResolution resolveToken(
            UUID registeredPaymentMethodId,
            String rawToken,
            PaymentTarget target,
            CasmsPrincipal principal) {
        OnboardAccount account = target != null ? target.account() : null;
        if (registeredPaymentMethodId != null) {
            RegisteredPaymentMethod pm = registeredPaymentMethodRepository.findById(registeredPaymentMethodId)
                    .orElseThrow(() -> new ResourceNotFoundException("RegisteredPaymentMethod", registeredPaymentMethodId));
            assertPassengerAccess(pm.getPassenger(), principal);
            if (account != null
                    && account.getPrimaryPassenger() != null
                    && pm.getPassenger() != null
                    && !isStaffOrFinance(principal)
                    && !account.getPrimaryPassenger().getPassengerId().equals(pm.getPassenger().getPassengerId())) {
                throw new AccessDeniedException("Payment method does not belong to this onboard account");
            }
            if (target != null
                    && target.booking() != null
                    && target.booking().getBookedByUser() != null
                    && pm.getPassenger() != null
                    && pm.getPassenger().getUser() != null
                    && !isStaffOrFinance(principal)
                    && !target.booking().getBookedByUser().getUserId().equals(pm.getPassenger().getUser().getUserId())) {
                throw new AccessDeniedException("Payment method does not belong to the booking owner");
            }
            if (!"ACTIVE".equalsIgnoreCase(pm.getStatus())) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "PAYMENT_METHOD_INACTIVE",
                        "Registered payment method is " + pm.getStatus());
            }
            return new TokenResolution(pm, pm.getPaymentToken(), pm.getProvider());
        }
        if (rawToken != null && !rawToken.isBlank()) {
            String trimmed = rawToken.trim();
            if (trimmed.replaceAll("[\\s-]", "").matches("\\d{13,19}")) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "RAW_CARD_DATA_FORBIDDEN",
                        "Never pass raw card numbers; use a tokenized payment reference");
            }
            return new TokenResolution(null, trimmed, paymentGateway.getProviderName());
        }
        if (account != null && account.getPrimaryPassenger() != null) {
            Optional<RegisteredPaymentMethod> defaultPm = registeredPaymentMethodRepository
                    .findFirstByPassenger_PassengerIdAndStatusAndIsDefaultTrue(
                            account.getPrimaryPassenger().getPassengerId(), "ACTIVE");
            if (defaultPm.isPresent()) {
                return new TokenResolution(defaultPm.get(), defaultPm.get().getPaymentToken(), defaultPm.get().getProvider());
            }
        }
        throw new BusinessException(
                HttpStatus.BAD_REQUEST,
                "PAYMENT_METHOD_REQUIRED",
                "A registered payment method or payment token is required");
    }

    private void assertGatewayAvailable() {
        if (paymentGateway == null || !paymentGateway.isAvailable()) {
            throw new BusinessException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "INTERNATIONAL_GATEWAY_UNAVAILABLE",
                    "Cổng thanh toán quốc tế chưa được kích hoạt trong môi trường này.");
        }
    }

    private void assertActivePrincipal(CasmsPrincipal principal) {
        if (principal == null || !principal.isEnabled() || !principal.isAccountNonLocked()) {
            throw new AccessDeniedException("An active account is required");
        }
    }

    private boolean isFinanceOrAdminPaymentMethodViewer(CasmsPrincipal principal) {
        if (principal == null || principal.hasRole(Role.PASSENGER)) {
            return false;
        }
        return principal.hasAnyRole(Role.ADMIN, Role.FINANCE_OFFICER)
                && (hasPermSafe(principal, Permission.PAYMENT_READ)
                        || hasPermSafe(principal, Permission.PAYMENT_REPORT)
                        || principal.hasRole(Role.ADMIN));
    }

    private Payment lockPaymentInCanonicalOrder(UUID paymentId) {
        Payment peek = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));
        if (peek.getBooking() != null && peek.getBooking().getBookingId() != null) {
            bookingRepository.findByIdForUpdate(peek.getBooking().getBookingId());
        }
        return paymentRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment", paymentId));
    }

    private Payment resolveAndLockWebhookPaymentInCanonicalOrder(WebhookNotificationPayload payload) {
        Payment peek = null;
        if (payload.paymentId() != null) {
            peek = paymentRepository.findById(payload.paymentId()).orElse(null);
        }
        if (peek == null && payload.processorReference() != null) {
            peek = paymentRepository.findByProcessorReference(payload.processorReference()).orElse(null);
        }
        if (peek == null) {
            return null;
        }
        if (peek.getBooking() != null && peek.getBooking().getBookingId() != null) {
            bookingRepository.findByIdForUpdate(peek.getBooking().getBookingId());
        }
        return paymentRepository.findByIdForUpdate(peek.getPaymentId()).orElse(peek);
    }

    private void assertGatewayIdempotencyReplayMatches(
            Payment existing,
            String expectedOperation,
            UUID accountId,
            UUID bookingId,
            UUID registeredPaymentMethodId,
            BigDecimal requestedAmount,
            String baseCurrency) {
        UUID existingAccountId = existing.getOnboardAccount() != null
                ? existing.getOnboardAccount().getOnboardAccountId() : null;
        UUID existingBookingId = existing.getBooking() != null
                ? existing.getBooking().getBookingId() : null;
        UUID existingMethodId = existing.getRegisteredPaymentMethod() != null
                ? existing.getRegisteredPaymentMethod().getPaymentMethodId() : null;

        boolean accountMatches = Objects.equals(existingAccountId, accountId);
        boolean bookingMatches = Objects.equals(existingBookingId, bookingId);
        boolean methodIdMatches = Objects.equals(existingMethodId, registeredPaymentMethodId);
        boolean amountMatches = existing.getRequestedAmount() != null
                && requestedAmount != null
                && existing.getRequestedAmount().compareTo(requestedAmount) == 0;
        boolean currencyMatches = BookingPaymentBalanceHelper.matchesCurrency(existing.getCurrency(), baseCurrency);
        boolean methodMatches = existing.getPaymentMethod() == PaymentMethod.TokenizedCard
                && existing.getOperationType() == PaymentOperationType.Collect;

        boolean operationIntentMatches = true;
        if (expectedOperation != null) {
            List<PaymentAttempt> attempts =
                    paymentAttemptRepository.findByPayment_PaymentIdOrderByAttemptNoAsc(existing.getPaymentId());
            if (attempts != null && !attempts.isEmpty()) {
                String firstOp = attempts.get(0).getOperation();
                operationIntentMatches = firstOp != null && expectedOperation.equalsIgnoreCase(firstOp.trim());
            } else if ("CHARGE".equalsIgnoreCase(expectedOperation)
                    && existing.getStatus() == PaymentStatus.Authorized) {
                operationIntentMatches = false;
            } else if ("AUTHORIZE".equalsIgnoreCase(expectedOperation)
                    && existing.getStatus() == PaymentStatus.Captured) {
                operationIntentMatches = false;
            }
        }

        if (!accountMatches
                || !bookingMatches
                || !methodIdMatches
                || !amountMatches
                || !currencyMatches
                || !methodMatches
                || !operationIntentMatches) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "IDEMPOTENCY_KEY_CONFLICT",
                    "Idempotency key already used with a different payment target, intent, amount, currency, or method");
        }
    }

    private void recordPaymentAttempt(
            Payment payment,
            String operation,
            BigDecimal amount,
            String currency,
            String idempotencyKey,
            GatewayResult gwResult) {
        int nextNo = paymentAttemptRepository.countByPayment_PaymentId(payment.getPaymentId()) + 1;
        PaymentAttempt attempt = new PaymentAttempt();
        attempt.setPayment(payment);
        attempt.setAttemptNo(nextNo);
        attempt.setOperation(operation);
        attempt.setProvider(payment.getProvider() != null ? payment.getProvider() : paymentGateway.getProviderName());
        attempt.setProviderTransactionId(gwResult.providerTransactionId());
        attempt.setAmount(amount);
        attempt.setCurrency(currency);
        attempt.setIdempotencyKey(idempotencyKey);
        attempt.setStatus(gwResult.successful() ? "SUCCESS" : (gwResult.uncertainOrTimeout() ? "TIMEOUT" : "FAILED"));
        attempt.setErrorCode(gwResult.errorCode());
        attempt.setErrorMessage(gwResult.errorMessage());
        attempt.setRequestedAt(Instant.now());
        attempt.setCompletedAt(gwResult.processedAt());
        paymentAttemptRepository.save(attempt);
    }

    private void saveOfflineSyncLog(
            UUID batchId,
            UUID posTerminalId,
            String deviceReference,
            OnboardTransaction tx,
            OnboardAccount account,
            String idempotencyKey,
            String outcome,
            String conflictCode,
            String errorDetail,
            Instant occurrenceTime,
            Instant syncedAt) {
        OfflineSyncLog logEntry = new OfflineSyncLog();
        logEntry.setBatchId(batchId);
        logEntry.setPosTerminalId(posTerminalId);
        logEntry.setDeviceReference(deviceReference);
        logEntry.setTransaction(tx);
        logEntry.setOnboardAccount(account);
        logEntry.setIdempotencyKey(idempotencyKey);
        logEntry.setSyncOutcome(outcome);
        logEntry.setConflictCode(conflictCode);
        logEntry.setErrorDetail(errorDetail);
        logEntry.setOccurrenceTime(occurrenceTime);
        logEntry.setSyncedAt(syncedAt);
        offlineSyncLogRepository.save(logEntry);
    }

    // =========================================================================
    // SECURITY & OWNERSHIP VERIFICATION
    // =========================================================================
    private void assertAccountReadAccess(OnboardAccount account, CasmsPrincipal principal) {
        if (principal == null || !principal.isEnabled() || !principal.isAccountNonLocked())
            throw new AccessDeniedException("An active account is required");
        if (!principal.hasRole(Role.PASSENGER)
                && principal.hasAnyRole(Role.ADMIN, Role.FINANCE_OFFICER)) return;

        var owner = account.getPrimaryPassenger();
        if (!principal.hasRole(Role.PASSENGER) || owner == null || owner.getUser() == null
                || !principal.getUserId().equals(owner.getUser().getUserId()))
            throw new AccessDeniedException("Account-wide records are restricted to personal accounts");

        Instant now = Instant.now();
        var members = onboardAccountMemberRepository
                .findByOnboardAccount_OnboardAccountId(account.getOnboardAccountId());
        if (members.size() != 1 || members.stream().noneMatch(member ->
                owner.getPassengerId().equals(member.getPassenger().getPassengerId())
                        && member.getStatus() == AccountMemberStatus.ACTIVE
                        && (member.getEffectiveFrom() == null || !member.getEffectiveFrom().isAfter(now))
                        && (member.getEffectiveTo() == null || member.getEffectiveTo().isAfter(now))))
            throw new AccessDeniedException("Account-wide records require an active personal membership");
    }

    private void assertPassengerAccess(Passenger passenger, CasmsPrincipal principal) {
        assertActivePrincipal(principal);
        if (isFinanceOrAdminPaymentMethodViewer(principal)) return;
        if (passenger != null
                && passenger.getUser() != null
                && principal.getUserId().equals(passenger.getUser().getUserId())) {
            return;
        }
        throw new AccessDeniedException("Passengers may only access their own payment methods");
    }

    private void assertFinanceStaffAccess(CasmsPrincipal principal, String message) {
        if (principal == null || !principal.isEnabled() || !principal.isAccountNonLocked()
                || principal.hasRole(Role.PASSENGER)) {
            throw new AccessDeniedException(message);
        }
        boolean allowed = principal.hasRole(Role.FINANCE_OFFICER)
                || principal.hasRole(Role.ADMIN)
                || hasPermSafe(principal, Permission.PAYMENT_PROCESS)
                || hasPermSafe(principal, Permission.SETTLEMENT_PROCESS);
        if (!allowed) {
            throw new AccessDeniedException(message);
        }
    }

    private void assertStaffManageAccess(CasmsPrincipal principal, String message) {
        if (principal == null) {
            throw new AccessDeniedException(message);
        }
        if (!isStaffOrFinance(principal)) {
            throw new AccessDeniedException(message);
        }
    }

    private boolean isStaffOrFinance(CasmsPrincipal principal) {
        return principal.hasRole(Role.FINANCE_OFFICER)
                || principal.hasRole(Role.OPERATIONS_MANAGER)
                || principal.hasRole(Role.ONBOARD_STAFF)
                || principal.hasRole(Role.BOOKING_AGENT)
                || principal.hasRole(Role.ADMIN)
                || hasPermSafe(principal, Permission.PAYMENT_PROCESS)
                || hasPermSafe(principal, Permission.PAYMENT_REPORT)
                || hasPermSafe(principal, Permission.SETTLEMENT_PROCESS)
                || hasPermSafe(principal, Permission.POS_MANAGE)
                || hasPermSafe(principal, Permission.POS_ACCESS);
    }

    private boolean hasPermSafe(CasmsPrincipal principal, Permission permission) {
        return principal != null
                && principal.getRolePermissionRepository() != null
                && principal.hasPermission(permission);
    }

    // =========================================================================
    // ENTITY -> DTO MAPPERS
    // =========================================================================
    private OnboardAccountResponse toAccountResponse(OnboardAccount account) {
        LedgerTotals totals = computeLedgerTotals(account);
        return new OnboardAccountResponse(
                account.getOnboardAccountId(),
                account.getPrimaryPassenger() != null ? account.getPrimaryPassenger().getPassengerId() : null,
                account.getPrimaryPassenger() != null ? account.getPrimaryPassenger().getFullName() : null,
                account.getCruise() != null ? account.getCruise().getCruiseId() : null,
                account.getCruise() != null ? account.getCruise().getCruiseCode() : null,
                account.getBaseCurrency() != null ? account.getBaseCurrency().trim() : "USD",
                totals.spendingLimit(),
                account.getPreAuthorizedAmount() != null ? account.getPreAuthorizedAmount() : BigDecimal.ZERO,
                totals.totalCharges(),
                totals.totalRefunds(),
                totals.totalPayments(),
                totals.outstandingBalance(),
                totals.availableLimit(),
                account.getStatus(),
                account.getActivatedAt(),
                account.getClosedAt(),
                account.getCreatedAt()
        );
    }

    private TransactionResponse toTransactionResponse(OnboardTransaction tx) {
        return new TransactionResponse(
                tx.getTransactionId(),
                tx.getOnboardAccount() != null ? tx.getOnboardAccount().getOnboardAccountId() : null,
                tx.getPassenger() != null ? tx.getPassenger().getPassengerId() : null,
                tx.getServiceReference() != null ? tx.getServiceReference() : tx.getSourceType(),
                tx.getAmount(),
                tx.getCurrencyCode() != null ? tx.getCurrencyCode().trim() : "USD",
                tx.getTransactionType(),
                tx.getStatus(),
                tx.getSyncStatus(),
                tx.getTransactionTime(),
                tx.getSyncedAt(),
                tx.getPosTerminalId(),
                tx.getDeviceReference(),
                tx.getIdempotencyKey(),
                tx.getOriginalTransaction() != null ? tx.getOriginalTransaction().getTransactionId() : null,
                tx.getCreatedByUser() != null ? tx.getCreatedByUser().getUserId() : null,
                tx.getDescription()
        );
    }

    private RegisteredPaymentMethodResponse toPaymentMethodResponse(RegisteredPaymentMethod pm) {
        return new RegisteredPaymentMethodResponse(
                pm.getPaymentMethodId(),
                pm.getPassenger() != null ? pm.getPassenger().getPassengerId() : null,
                pm.getProvider(),
                null,
                pm.getCardBrand(),
                pm.getCardLast4() != null ? pm.getCardLast4().trim() : null,
                pm.getCardHolderName(),
                pm.getExpiryMonth(),
                pm.getExpiryYear(),
                pm.getIssuingCountry() != null ? pm.getIssuingCountry().trim() : null,
                pm.getIssuingCurrency() != null ? pm.getIssuingCurrency().trim() : "USD",
                pm.isDefault(),
                pm.getStatus(),
                pm.getCreatedAt()
        );
    }

    private GatewayPaymentResponse toGatewayPaymentResponse(Payment p) {
        List<PaymentAttemptDto> attempts = paymentAttemptRepository
                .findByPayment_PaymentIdOrderByAttemptNoAsc(p.getPaymentId())
                .stream()
                .map(a -> new PaymentAttemptDto(
                        a.getAttemptId(),
                        a.getAttemptNo(),
                        a.getOperation(),
                        a.getProvider(),
                        a.getProviderTransactionId(),
                        a.getAmount(),
                        a.getCurrency() != null ? a.getCurrency().trim() : "USD",
                        a.getStatus(),
                        a.getErrorCode(),
                        a.getErrorMessage(),
                        a.getRequestedAt(),
                        a.getCompletedAt()
                ))
                .toList();

        return new GatewayPaymentResponse(
                p.getPaymentId(),
                p.getOnboardAccount() != null ? p.getOnboardAccount().getOnboardAccountId() : null,
                p.getBooking() != null ? p.getBooking().getBookingId() : null,
                p.getRegisteredPaymentMethod() != null ? p.getRegisteredPaymentMethod().getPaymentMethodId() : null,
                p.getProvider(),
                p.getProcessorReference(),
                p.getStatus(),
                p.getRequestedAmount(),
                p.getAuthorizedAmount(),
                p.getCapturedAmount(),
                p.getRefundedAmount(),
                p.getCurrency() != null ? p.getCurrency().trim() : "USD",
                p.getConvertedAmount(),
                p.getSettlementCurrency() != null ? p.getSettlementCurrency().trim() : null,
                p.getExchangeRateApplied(),
                p.getExchangeRateSource(),
                p.getIdempotencyKey(),
                p.getFailureReason(),
                p.getRequestedAt(),
                p.getAuthorizedAt(),
                p.getCapturedAt(),
                attempts
        );
    }

    private SettlementStatementResponse toSettlementResponse(
            FinalSettlement s,
            OnboardAccount account,
            List<SettlementItem> items) {
        List<SettlementItemDto> itemDtos = items.stream()
                .map(i -> new SettlementItemDto(
                        i.getSettlementItemId(),
                        i.getSourceTransaction() != null ? i.getSourceTransaction().getTransactionId() : null,
                        i.getSourcePayment() != null ? i.getSourcePayment().getPaymentId() : null,
                        i.getItemType(),
                        i.getDescription(),
                        i.getAmount(),
                        i.getCurrency() != null ? i.getCurrency().trim() : "USD",
                        i.getOccurredAt()
                ))
                .toList();

        return new SettlementStatementResponse(
                s.getFinalSettlementId(),
                account.getOnboardAccountId(),
                s.getBaseCurrency() != null ? s.getBaseCurrency().trim() : "USD",
                s.getTotalChargesSnapshot(),
                s.getTotalRefundsSnapshot(),
                s.getTotalPaymentsSnapshot(),
                s.getOutstandingBalanceSnapshot(),
                s.getRefundDueSnapshot(),
                s.getStatus(),
                account.getStatus(),
                s.getStartedAt(),
                s.getCompletedAt(),
                s.getNotes(),
                itemDtos
        );
    }
}

