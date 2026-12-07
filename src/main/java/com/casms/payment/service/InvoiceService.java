package com.casms.payment.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.payment.dto.response.InvoiceLineResponse;
import com.casms.payment.dto.response.InvoiceResponse;
import com.casms.payment.entity.*;
import com.casms.payment.enums.InvoiceDocumentType;
import com.casms.payment.enums.InvoiceStatus;
import com.casms.payment.repository.*;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class InvoiceService {

    private final InvoiceRepository invoiceRepository;
    private final InvoiceLineRepository invoiceLineRepository;
    private final BookingRepository bookingRepository;
    private final OnboardAccountRepository onboardAccountRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private OnboardTransactionRepository onboardTransactionRepository;

    @Transactional
    public InvoiceResponse generateBookingInvoice(UUID bookingId, Integer expectedVersion) {
        // Serialize document issuance for the same booking; a concurrent reviewer must re-read.
        bookingRepository.findByIdForUpdate(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));
        int current = invoiceRepository.findFirstByBooking_BookingIdOrderByVersionNoDesc(bookingId)
                .map(Invoice::getVersionNo).orElse(0);
        if (expectedVersion != null && expectedVersion != current) {
            throw new BusinessException(HttpStatus.CONFLICT, "INVOICE_VERSION_CHANGED",
                    "A newer invoice version is available; reload before issuing another document");
        }
        return generateBookingInvoice(bookingId);
    }
    private final ChargeRepository chargeRepository;

    @Transactional
    public InvoiceResponse generateBookingInvoice(UUID bookingId) {
        Booking booking =
                bookingRepository
                        .findByIdForUpdate(bookingId)
                        .or(() -> bookingRepository.findById(bookingId))
                        .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));

        if (booking.getBookingStatus() != com.casms.booking.enums.BookingStatus.Confirmed) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "BOOKING_NOT_CONFIRMED",
                    "Chỉ có thể phát hành hóa đơn đặt chỗ cho đơn đã xác nhận (Confirmed).");
        }

        Optional<Invoice> existing =
                invoiceRepository.findFirstByBooking_BookingIdOrderByVersionNoDesc(bookingId);
        int versionNo = existing.map(i -> i.getVersionNo() + 1).orElse(1);

        String reference =
                "INV-BK-"
                        + booking.getBookingReference()
                        + "-V"
                        + versionNo
                        + "-"
                        + UUID.randomUUID().toString().substring(0, 4).toUpperCase();

        BigDecimal fare =
                booking.getAgreedFareAmount() != null
                        ? booking.getAgreedFareAmount()
                        : BigDecimal.ZERO;

        Invoice invoice = new Invoice();
        invoice.setBooking(booking);
        invoice.setInvoiceReference(reference);
        invoice.setDocumentType(InvoiceDocumentType.BookingInvoice);
        invoice.setVersionNo(versionNo);
        invoice.setIssuedAt(Instant.now());
        invoice.setSourceCutoffAt(Instant.now());
        invoice.setCurrency(booking.getCurrency() != null ? booking.getCurrency() : "USD");
        invoice.setSnapshotTotalAmount(fare);
        invoice.setSnapshotNetAmountDue(fare);
        invoice.setStatus(InvoiceStatus.Issued);
        invoice.setDocumentReference("DOC-" + reference);

        Invoice savedInvoice = invoiceRepository.save(invoice);

        List<InvoiceLine> savedLines = new ArrayList<>();
        com.casms.booking.entity.BookingQuote quote = booking.getQuote();
        boolean itemized = false;
        if (quote != null && quote.getQuotePayloadJson() != null && quote.getQuotePayloadJson().contains("roomRateApprovalRevision")) {
            try {
                com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                mapper.findAndRegisterModules();
                List<com.casms.booking.dto.response.QuoteLineItem> qLines = mapper.readValue(
                        quote.getQuotePayloadJson(),
                        new com.fasterxml.jackson.core.type.TypeReference<List<com.casms.booking.dto.response.QuoteLineItem>>() {});
                int ln = 1;
                BigDecimal running = BigDecimal.ZERO;
                for (var ql : qLines) {
                    if (ql.getCabinPrice() != null && ql.getCabinPrice().signum() > 0) {
                        InvoiceLine cl = new InvoiceLine();
                        cl.setInvoice(savedInvoice);
                        cl.setLineNo(ln++);
                        cl.setDescriptionSnapshot("Cabin " + (ql.getCabinNumber() != null ? ql.getCabinNumber() : ql.getCabinType()));
                        cl.setQuantitySnapshot(BigDecimal.ONE);
                        BigDecimal cTax = ql.getCabinTaxAmount() != null ? ql.getCabinTaxAmount() : BigDecimal.ZERO;
                        BigDecimal cTotal = ql.getCabinPrice().add(cTax);
                        cl.setBaseAmountSnapshot(ql.getCabinPrice());
                        cl.setTaxAmountSnapshot(cTax);
                        cl.setTotalAmountSnapshot(cTotal);
                        cl.setBookingFareAmountSnapshot(cTotal);
                        savedLines.add(invoiceLineRepository.save(cl));
                        running = running.add(cTotal);
                    }
                    if (ql.getPackagePrice() != null && ql.getPackagePrice().signum() > 0) {
                        InvoiceLine pl = new InvoiceLine();
                        pl.setInvoice(savedInvoice);
                        pl.setLineNo(ln++);
                        pl.setDescriptionSnapshot("Service Package - " + (ql.getPackageName() != null ? ql.getPackageName() : ql.getServicePackageId()));
                        pl.setQuantitySnapshot(BigDecimal.ONE);
                        BigDecimal pTax = ql.getPackageTaxAmount() != null ? ql.getPackageTaxAmount() : BigDecimal.ZERO;
                        BigDecimal pTotal = ql.getPackagePrice().add(pTax);
                        pl.setBaseAmountSnapshot(ql.getPackagePrice());
                        pl.setTaxAmountSnapshot(pTax);
                        pl.setTotalAmountSnapshot(pTotal);
                        pl.setBookingFareAmountSnapshot(pTotal);
                        savedLines.add(invoiceLineRepository.save(pl));
                        running = running.add(pTotal);
                    }
                    if (ql.getOptionalInsuranceAmount() != null && ql.getOptionalInsuranceAmount().signum() > 0) {
                        InvoiceLine il = new InvoiceLine();
                        il.setInvoice(savedInvoice);
                        il.setLineNo(ln++);
                        il.setDescriptionSnapshot("Optional Insurance Add-on");
                        il.setQuantitySnapshot(BigDecimal.ONE);
                        il.setBaseAmountSnapshot(ql.getOptionalInsuranceAmount());
                        il.setTaxAmountSnapshot(BigDecimal.ZERO);
                        il.setTotalAmountSnapshot(ql.getOptionalInsuranceAmount());
                        il.setBookingFareAmountSnapshot(ql.getOptionalInsuranceAmount());
                        savedLines.add(invoiceLineRepository.save(il));
                        running = running.add(ql.getOptionalInsuranceAmount());
                    }
                }
                BigDecimal remainder = fare.subtract(running);
                if (remainder.signum() > 0) {
                    InvoiceLine tf = new InvoiceLine();
                    tf.setInvoice(savedInvoice);
                    tf.setLineNo(ln);
                    tf.setDescriptionSnapshot("Taxes & Mandatory Port Passenger Fees - " + booking.getBookingReference());
                    tf.setQuantitySnapshot(BigDecimal.ONE);
                    tf.setBaseAmountSnapshot(BigDecimal.ZERO);
                    tf.setTaxAmountSnapshot(remainder);
                    tf.setTotalAmountSnapshot(remainder);
                    tf.setBookingFareAmountSnapshot(remainder);
                    savedLines.add(invoiceLineRepository.save(tf));
                }
                itemized = !savedLines.isEmpty();
            } catch (Exception ignored) {
                savedLines.clear();
            }
        }
        if (!itemized) {
            InvoiceLine line = new InvoiceLine();
            line.setInvoice(savedInvoice);
            line.setLineNo(1);
            line.setDescriptionSnapshot(
                    "Giá vé du thuyền trọn gói (Cruise Tour Fare) - Mã đặt chỗ: "
                            + booking.getBookingReference());
            line.setQuantitySnapshot(BigDecimal.ONE);
            line.setBaseAmountSnapshot(fare);
            line.setTaxAmountSnapshot(BigDecimal.ZERO);
            line.setTotalAmountSnapshot(fare);
            line.setBookingFareAmountSnapshot(fare);
            line.setSourceCharge(null);
            savedLines.add(invoiceLineRepository.save(line));
        }

        return toInvoiceResponse(savedInvoice, savedLines);
    }

    @Transactional
    public InvoiceResponse generateOnboardInvoice(
            UUID onboardAccountId, InvoiceDocumentType documentType) {
        if (documentType != InvoiceDocumentType.PreliminaryFolio
                && documentType != InvoiceDocumentType.FinalStatement
                && documentType != InvoiceDocumentType.AdjustmentStatement) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_DOCUMENT_TYPE",
                    "Document type must be PreliminaryFolio, FinalStatement, or AdjustmentStatement");
        }

        OnboardAccount account =
                onboardAccountRepository
                        .findById(onboardAccountId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "OnboardAccount", onboardAccountId));

        List<Charge> charges =
                chargeRepository
                        .findByTransaction_OnboardAccount_OnboardAccountIdOrderByChargedAtAsc(
                                onboardAccountId);

        List<OnboardTransaction> reversalTxs = onboardTransactionRepository == null ? List.of() :
                onboardTransactionRepository
                        .findByOnboardAccount_OnboardAccountIdOrderByTransactionTimeDesc(
                                onboardAccountId)
                        .stream()
                        .filter(tx -> tx.getStatus() == com.casms.payment.enums.TransactionStatus.POSTED
                                && (tx.getTransactionType() == com.casms.payment.enums.TransactionType.VOID
                                        || tx.getTransactionType() == com.casms.payment.enums.TransactionType.REVERSAL
                                        || tx.getTransactionType() == com.casms.payment.enums.TransactionType.REFUND))
                        .sorted(Comparator.comparing(OnboardTransaction::getTransactionTime))
                        .toList();

        Map<UUID, Charge> chargeByTxId = new HashMap<>();
        for (Charge c : charges) {
            if (c.getTransaction() != null && c.getTransaction().getTransactionId() != null) {
                chargeByTxId.put(c.getTransaction().getTransactionId(), c);
            }
        }

        Optional<Invoice> existing =
                invoiceRepository.findFirstByOnboardAccount_OnboardAccountIdOrderByVersionNoDesc(
                        onboardAccountId);
        int versionNo = existing.map(i -> i.getVersionNo() + 1).orElse(1);

        String shortId = onboardAccountId.toString().substring(0, 8).toUpperCase();
        String reference =
                "INV-OB-"
                        + shortId
                        + "-V"
                        + versionNo
                        + "-"
                        + UUID.randomUUID().toString().substring(0, 4).toUpperCase();

        BigDecimal totalAmount = BigDecimal.ZERO;
        for (Charge c : charges) {
            totalAmount = totalAmount.add(c.getNetAmount());
        }
        for (OnboardTransaction rev : reversalTxs) {
            totalAmount = totalAmount.subtract(rev.getAmount().abs());
        }
        BigDecimal netDue = totalAmount.max(BigDecimal.ZERO);

        String onboardCurrency =
                charges.stream()
                        .filter(
                                c ->
                                        c.getTransaction() != null
                                                && c.getTransaction().getCurrencyCode() != null
                                                && !c.getTransaction().getCurrencyCode().isBlank())
                        .map(c -> c.getTransaction().getCurrencyCode().trim())
                        .findFirst()
                        .orElse(account.getBaseCurrency() != null && !account.getBaseCurrency().isBlank()
                                ? account.getBaseCurrency().trim() : "USD");

        Invoice invoice = new Invoice();
        invoice.setOnboardAccount(account);
        invoice.setInvoiceReference(reference);
        invoice.setDocumentType(documentType);
        invoice.setVersionNo(versionNo);
        invoice.setIssuedAt(Instant.now());
        invoice.setSourceCutoffAt(Instant.now());
        invoice.setCurrency(onboardCurrency);
        invoice.setSnapshotTotalAmount(netDue);
        invoice.setSnapshotNetAmountDue(netDue);
        invoice.setStatus(InvoiceStatus.Issued);
        invoice.setDocumentReference("DOC-" + reference);

        Invoice savedInvoice = invoiceRepository.save(invoice);

        List<InvoiceLine> savedLines = new ArrayList<>();
        int lineNo = 1;
        if (documentType == InvoiceDocumentType.AdjustmentStatement) {
            // AdjustmentStatement preserves full audit trail with signed negative reversal lines
            // (enforced by DB trigger validate_invoice_reversal_document).
            for (Charge c : charges) {
                InvoiceLine line = new InvoiceLine();
                line.setInvoice(savedInvoice);
                line.setLineNo(lineNo++);
                String passengerName =
                        c.getPassenger() != null && c.getPassenger().getFullName() != null
                                ? c.getPassenger().getFullName()
                                : "Khách hàng";
                line.setDescriptionSnapshot(
                        c.getSourceType()
                                + " - "
                                + passengerName
                                + " (Ref: "
                                + c.getSourceReferenceId()
                                + ")");
                line.setQuantitySnapshot(
                        c.getQuantity() != null && c.getQuantity().compareTo(BigDecimal.ZERO) > 0
                                ? c.getQuantity()
                                : BigDecimal.ONE);
                BigDecimal chargeTax = c.getTaxAmount() != null ? c.getTaxAmount() : BigDecimal.ZERO;
                BigDecimal chargeBase = c.getGrossAmount() != null
                        ? c.getGrossAmount()
                        : c.getNetAmount().subtract(chargeTax).max(BigDecimal.ZERO);
                line.setBaseAmountSnapshot(chargeBase);
                line.setTaxAmountSnapshot(chargeTax);
                line.setTotalAmountSnapshot(c.getNetAmount());
                line.setSourceCharge(c);
                line.setBookingFareAmountSnapshot(null);
                savedLines.add(invoiceLineRepository.save(line));
            }
            for (OnboardTransaction rev : reversalTxs) {
                BigDecimal revAbs = rev.getAmount().abs();
                Charge origCharge = rev.getOriginalTransaction() != null
                        ? chargeByTxId.get(rev.getOriginalTransaction().getTransactionId())
                        : null;
                BigDecimal revTaxNote = BigDecimal.ZERO;
                if (origCharge != null && origCharge.getNetAmount() != null && origCharge.getNetAmount().signum() > 0) {
                    BigDecimal origTax = origCharge.getTaxAmount() != null ? origCharge.getTaxAmount() : BigDecimal.ZERO;
                    if (revAbs.compareTo(origCharge.getNetAmount()) >= 0) {
                        revTaxNote = origTax;
                    } else {
                        int scale = "VND".equalsIgnoreCase(onboardCurrency) ? 0 : 2;
                        revTaxNote = origTax.multiply(revAbs)
                                .divide(origCharge.getNetAmount(), scale, java.math.RoundingMode.HALF_UP);
                    }
                }
                InvoiceLine revLine = new InvoiceLine();
                revLine.setInvoice(savedInvoice);
                revLine.setLineNo(lineNo++);
                String revDesc = rev.getDescription() != null && !rev.getDescription().isBlank()
                        ? rev.getDescription()
                        : (rev.getSourceType() != null ? rev.getSourceType() : rev.getTransactionType().name());
                revLine.setDescriptionSnapshot(
                        "Hoàn tiền / Đảo giao dịch (" + rev.getTransactionType().name() + ") - " + revDesc
                                + (revTaxNote.signum() > 0 ? " [VAT đảo: " + revTaxNote.toPlainString() + "]" : ""));
                revLine.setQuantitySnapshot(BigDecimal.ONE);
                // Match invoice_line_source_or_reversal_check: signed reversal lines carry
                // base=total=-revAbs, tax=0, source_charge_id=null, booking_fare_amount_snapshot=null.
                revLine.setBaseAmountSnapshot(revAbs.negate());
                revLine.setTaxAmountSnapshot(BigDecimal.ZERO);
                revLine.setTotalAmountSnapshot(revAbs.negate());
                revLine.setSourceCharge(null);
                revLine.setBookingFareAmountSnapshot(null);
                savedLines.add(invoiceLineRepository.save(revLine));
            }
        } else {
            // PreliminaryFolio / FinalStatement only carry non-negative net lines
            // (signed reversal lines belong strictly on AdjustmentStatement).
            Map<UUID, BigDecimal> reversedByOrigTxId = new HashMap<>();
            for (OnboardTransaction rev : reversalTxs) {
                if (rev.getOriginalTransaction() != null && rev.getOriginalTransaction().getTransactionId() != null) {
                    reversedByOrigTxId.merge(
                            rev.getOriginalTransaction().getTransactionId(),
                            rev.getAmount().abs(),
                            BigDecimal::add);
                }
            }
            int scale = "VND".equalsIgnoreCase(onboardCurrency) ? 0 : 2;
            for (Charge c : charges) {
                BigDecimal origNet = c.getNetAmount() != null ? c.getNetAmount() : BigDecimal.ZERO;
                BigDecimal reversed = (c.getTransaction() != null && c.getTransaction().getTransactionId() != null)
                        ? reversedByOrigTxId.getOrDefault(c.getTransaction().getTransactionId(), BigDecimal.ZERO)
                        : BigDecimal.ZERO;
                BigDecimal remainingNet = origNet.subtract(reversed);
                if (remainingNet.signum() <= 0) {
                    // Fully voided/refunded before statement issuance: omit from positive statement
                    // while preserving the historical Charge row intact in the ledger.
                    continue;
                }
                BigDecimal origTax = c.getTaxAmount() != null ? c.getTaxAmount() : BigDecimal.ZERO;
                BigDecimal origBase = c.getGrossAmount() != null
                        ? c.getGrossAmount()
                        : origNet.subtract(origTax).max(BigDecimal.ZERO);
                BigDecimal lineTax;
                BigDecimal lineBase;
                if (reversed.signum() <= 0) {
                    lineTax = origTax;
                    lineBase = origBase;
                } else {
                    lineTax = origTax.multiply(remainingNet)
                            .divide(origNet, scale, java.math.RoundingMode.HALF_UP);
                    lineBase = remainingNet.subtract(lineTax).max(BigDecimal.ZERO);
                }
                InvoiceLine line = new InvoiceLine();
                line.setInvoice(savedInvoice);
                line.setLineNo(lineNo++);
                String passengerName =
                        c.getPassenger() != null && c.getPassenger().getFullName() != null
                                ? c.getPassenger().getFullName()
                                : "Khách hàng";
                line.setDescriptionSnapshot(
                        c.getSourceType()
                                + " - "
                                + passengerName
                                + " (Ref: "
                                + c.getSourceReferenceId()
                                + ")");
                line.setQuantitySnapshot(
                        c.getQuantity() != null && c.getQuantity().compareTo(BigDecimal.ZERO) > 0
                                ? c.getQuantity()
                                : BigDecimal.ONE);
                line.setBaseAmountSnapshot(lineBase);
                line.setTaxAmountSnapshot(lineTax);
                line.setTotalAmountSnapshot(remainingNet);
                line.setSourceCharge(c);
                line.setBookingFareAmountSnapshot(null);
                savedLines.add(invoiceLineRepository.save(line));
            }
        }

        return toInvoiceResponse(savedInvoice, savedLines);
    }

    @Transactional
    public InvoiceResponse generateAdjustmentInvoice(
            UUID originalInvoiceId, BigDecimal adjustmentAmount, String reason) {
        Invoice original =
                invoiceRepository
                        .findByIdForUpdate(originalInvoiceId)
                        .orElseThrow(
                                () -> new ResourceNotFoundException("Invoice", originalInvoiceId));

        if (adjustmentAmount == null || adjustmentAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_ADJUSTMENT_AMOUNT",
                    "Số tiền điều chỉnh hóa đơn phải lớn hơn 0");
        }

        if (original.getStatus() == InvoiceStatus.Superseded || original.getStatus() == InvoiceStatus.Voided) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "INVOICE_NOT_ADJUSTABLE",
                    "Không thể tạo hóa đơn điều chỉnh cho hóa đơn đã ở trạng thái " + original.getStatus());
        }

        original.setStatus(InvoiceStatus.Superseded);
        invoiceRepository.save(original);

        int newVersion = original.getVersionNo() + 1;
        String reference =
                original.getInvoiceReference()
                        + "-ADJ-V"
                        + newVersion
                        + "-"
                        + UUID.randomUUID().toString().substring(0, 4).toUpperCase();

        BigDecimal newTotal = original.getSnapshotTotalAmount().subtract(adjustmentAmount);
        if (newTotal.compareTo(BigDecimal.ZERO) < 0) {
            newTotal = BigDecimal.ZERO;
        }
        BigDecimal newNetDue = original.getSnapshotNetAmountDue().subtract(adjustmentAmount);
        if (newNetDue.compareTo(BigDecimal.ZERO) < 0) {
            newNetDue = BigDecimal.ZERO;
        }

        Invoice adjInvoice = new Invoice();
        adjInvoice.setBooking(original.getBooking());
        adjInvoice.setOnboardAccount(original.getOnboardAccount());
        adjInvoice.setInvoiceReference(reference);
        adjInvoice.setDocumentType(InvoiceDocumentType.AdjustmentStatement);
        adjInvoice.setVersionNo(newVersion);
        adjInvoice.setIssuedAt(Instant.now());
        adjInvoice.setSourceCutoffAt(Instant.now());
        adjInvoice.setCurrency(original.getCurrency());
        adjInvoice.setSnapshotTotalAmount(newTotal);
        adjInvoice.setSnapshotNetAmountDue(newNetDue);
        adjInvoice.setStatus(InvoiceStatus.Issued);
        adjInvoice.setDocumentReference("DOC-" + reference);

        Invoice saved = invoiceRepository.save(adjInvoice);

        // Copy existing lines
        List<InvoiceLine> oldLines =
                invoiceLineRepository.findByInvoice_InvoiceIdOrderByLineNoAsc(originalInvoiceId);
        List<InvoiceLine> newLines = new ArrayList<>();
        int lineNo = 1;
        for (InvoiceLine old : oldLines) {
            InvoiceLine newLine = new InvoiceLine();
            newLine.setInvoice(saved);
            newLine.setLineNo(lineNo++);
            newLine.setDescriptionSnapshot(old.getDescriptionSnapshot());
            newLine.setQuantitySnapshot(old.getQuantitySnapshot());
            newLine.setBaseAmountSnapshot(old.getBaseAmountSnapshot());
            newLine.setTaxAmountSnapshot(old.getTaxAmountSnapshot());
            newLine.setTotalAmountSnapshot(old.getTotalAmountSnapshot());
            newLine.setSourceCharge(old.getSourceCharge());
            newLine.setBookingFareAmountSnapshot(old.getBookingFareAmountSnapshot());
            newLines.add(invoiceLineRepository.save(newLine));
        }

        // Thêm dòng điều chỉnh giảm / hoàn tiền để tổng giá trị các dòng khớp chính xác với snapshotTotalAmount
        if (adjustmentAmount != null && adjustmentAmount.compareTo(BigDecimal.ZERO) > 0) {
            InvoiceLine adjLine = new InvoiceLine();
            adjLine.setInvoice(saved);
            adjLine.setLineNo(lineNo);
            adjLine.setDescriptionSnapshot(
                    "Điều chỉnh giảm / Hoàn tiền (Adjustment Reversal) - Lý do: "
                            + (reason != null && !reason.isBlank()
                                    ? reason.trim()
                                    : "Hoàn phí hoặc miễn giảm hóa đơn"));
            adjLine.setQuantitySnapshot(BigDecimal.ONE);
            adjLine.setBaseAmountSnapshot(adjustmentAmount.negate());
            adjLine.setTaxAmountSnapshot(BigDecimal.ZERO);
            adjLine.setTotalAmountSnapshot(adjustmentAmount.negate());
            adjLine.setSourceCharge(null);
            adjLine.setBookingFareAmountSnapshot(null);
            newLines.add(invoiceLineRepository.save(adjLine));
        }

        return toInvoiceResponse(saved, newLines);
    }

    @Transactional(readOnly = true)
    public InvoiceResponse getInvoiceDetail(UUID invoiceId) {
        Invoice invoice =
                invoiceRepository
                        .findById(invoiceId)
                        .orElseThrow(() -> new ResourceNotFoundException("Invoice", invoiceId));
        List<InvoiceLine> lines =
                invoiceLineRepository.findByInvoice_InvoiceIdOrderByLineNoAsc(invoiceId);
        return toInvoiceResponse(invoice, lines);
    }

    @Transactional
    public List<InvoiceResponse> getInvoicesForBooking(UUID bookingId) {
        List<Invoice> invoices =
                invoiceRepository.findByBooking_BookingIdOrderByIssuedAtDesc(bookingId);
        if (invoices.isEmpty()) {
            Booking booking = bookingRepository.findById(bookingId).orElse(null);
            if (booking != null
                    && (booking.getBookingStatus() == BookingStatus.Confirmed
                            || booking.getAgreedFareAmount() != null)) {
                try {
                    return List.of(generateBookingInvoice(bookingId));
                } catch (Exception e) {
                    log.warn(
                            "Could not auto-generate booking invoice for booking {}: {}",
                            bookingId,
                            e.getMessage());
                }
            }
        }
        return bookingInvoiceResponses(invoices);
    }

    @Transactional(readOnly = true)
    public List<InvoiceResponse> readExistingBookingInvoices(UUID bookingId) {
        return bookingInvoiceResponses(
                invoiceRepository.findByBooking_BookingIdOrderByIssuedAtDesc(bookingId).stream()
                        .filter(invoice -> invoice.getOnboardAccount() == null)
                        .toList());
    }

    private List<InvoiceResponse> bookingInvoiceResponses(List<Invoice> invoices) {
        return invoices.stream()
                .map(
                        inv ->
                                toInvoiceResponse(
                                        inv,
                                        invoiceLineRepository
                                                .findByInvoice_InvoiceIdOrderByLineNoAsc(
                                                        inv.getInvoiceId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<InvoiceResponse> getInvoicesForOnboardAccount(UUID onboardAccountId) {
        List<Invoice> invoices =
                invoiceRepository.findByOnboardAccount_OnboardAccountIdOrderByIssuedAtDesc(
                        onboardAccountId);
        return invoices.stream()
                .map(
                        inv ->
                                toInvoiceResponse(
                                        inv,
                                        invoiceLineRepository
                                                .findByInvoice_InvoiceIdOrderByLineNoAsc(
                                                        inv.getInvoiceId())))
                .toList();
    }

    private InvoiceResponse toInvoiceResponse(Invoice inv, List<InvoiceLine> lines) {
        List<InvoiceLineResponse> lineResponses =
                lines.stream()
                        .map(
                                l ->
                                        InvoiceLineResponse.builder()
                                                .invoiceLineId(l.getInvoiceLineId())
                                                .invoiceId(inv.getInvoiceId())
                                                .sourceChargeId(
                                                        l.getSourceCharge() != null
                                                                ? l.getSourceCharge().getChargeId()
                                                                : null)
                                                .lineNo(l.getLineNo())
                                                .descriptionSnapshot(l.getDescriptionSnapshot())
                                                .quantitySnapshot(l.getQuantitySnapshot())
                                                .baseAmountSnapshot(l.getBaseAmountSnapshot())
                                                .taxAmountSnapshot(l.getTaxAmountSnapshot())
                                                .totalAmountSnapshot(l.getTotalAmountSnapshot())
                                                .bookingFareAmountSnapshot(
                                                        l.getBookingFareAmountSnapshot())
                                                .build())
                        .toList();

        return InvoiceResponse.builder()
                .invoiceId(inv.getInvoiceId())
                .bookingId(inv.getBooking() != null ? inv.getBooking().getBookingId() : null)
                .bookingReference(
                        inv.getBooking() != null ? inv.getBooking().getBookingReference() : null)
                .onboardAccountId(
                        inv.getOnboardAccount() != null
                                ? inv.getOnboardAccount().getOnboardAccountId()
                                : null)
                .invoiceReference(inv.getInvoiceReference())
                .documentType(inv.getDocumentType())
                .versionNo(inv.getVersionNo())
                .issuedAt(inv.getIssuedAt())
                .sourceCutoffAt(inv.getSourceCutoffAt())
                .currency(inv.getCurrency())
                .snapshotTotalAmount(inv.getSnapshotTotalAmount())
                .snapshotNetAmountDue(inv.getSnapshotNetAmountDue())
                .status(inv.getStatus())
                .documentReference(inv.getDocumentReference())
                .lines(lineResponses)
                .build();
    }
}
