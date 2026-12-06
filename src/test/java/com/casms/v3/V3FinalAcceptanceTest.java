package com.casms.v3;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.common.exception.BusinessException;
import com.casms.payment.dto.guest.PromoCodeValidateRequest;
import com.casms.payment.service.GuestPaymentExperienceService;
import com.casms.servicepackage.service.CruiseServiceBundleService;
import com.casms.servicepackage.service.CruiseServiceBundleService.VoucherType;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

class V3FinalAcceptanceTest {

    @Test
    void v3AcceptanceMath_threePaxTwoRoomsAndThreePackagesWithTenPercentVoucher() {
        // Ocean View (2 pax): 8,000,000 VND (charged once per room)
        BigDecimal oceanViewRoom = new BigDecimal("8000000");
        // Interior (1 pax): 6,000,000 VND (1-pax room price == 2-pax room price)
        BigDecimal interiorRoom = new BigDecimal("6000000");
        BigDecimal roomSubtotal = oceanViewRoom.add(interiorRoom);
        assertEquals(0, new BigDecimal("14000000").compareTo(roomSubtotal));

        // Package 800,000 VND/person, 10% voucher applies ONLY to package portion
        BigDecimal pkgGross = new BigDecimal("800000");
        Instant now = Instant.now();
        BigDecimal singleDiscount = CruiseServiceBundleService.computeDiscount(
                pkgGross, VoucherType.PERCENT, new BigDecimal("10"), null,
                now.minus(1, ChronoUnit.DAYS), now.plus(1, ChronoUnit.DAYS), now);
        assertEquals(0, new BigDecimal("80000").compareTo(singleDiscount));

        BigDecimal singleNet = pkgGross.subtract(singleDiscount);
        assertEquals(0, new BigDecimal("720000").compareTo(singleNet));

        BigDecimal threePaxPackageNet = singleNet.multiply(BigDecimal.valueOf(3));
        assertEquals(0, new BigDecimal("2160000").compareTo(threePaxPackageNet));

        BigDecimal totalBeforeTaxFeeInsurance = roomSubtotal.add(threePaxPackageNet);
        assertEquals(0, new BigDecimal("16160000").compareTo(totalBeforeTaxFeeInsurance));
    }

    @Test
    void voucherCapsAndValidityAreEnforced() {
        BigDecimal gross = new BigDecimal("800000");
        Instant now = Instant.now();

        // Fixed voucher capped at gross
        BigDecimal fixedCapped = CruiseServiceBundleService.computeDiscount(
                gross, VoucherType.FIXED, new BigDecimal("1500000"), null, null, null, now);
        assertEquals(0, gross.compareTo(fixedCapped));

        // Percent voucher capped by maxDiscount
        BigDecimal pctCapped = CruiseServiceBundleService.computeDiscount(
                gross, VoucherType.PERCENT, new BigDecimal("50"), new BigDecimal("200000"), null, null, now);
        assertEquals(0, new BigDecimal("200000").compareTo(pctCapped));

        // Expired voucher yields 0 discount
        BigDecimal expired = CruiseServiceBundleService.computeDiscount(
                gross, VoucherType.PERCENT, new BigDecimal("10"), null,
                now.minus(10, ChronoUnit.DAYS), now.minus(1, ChronoUnit.DAYS), now);
        assertEquals(0, BigDecimal.ZERO.compareTo(expired));
    }

    @Test
    void hardcodedLegacyPromoCodesAreRetiredWithHttp410() {
        var service = new GuestPaymentExperienceService(null, null, null, null, null, null, null, null, null, null, null, null);
        var req = new PromoCodeValidateRequest();
        req.setCode("SUMMER2026");
        req.setOriginalAmount(new BigDecimal("10000000"));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.validateAndApplyPromoCode(req));
        assertEquals(HttpStatus.GONE, ex.getStatus());
        assertEquals("PROMO_CODE_RETIRED", ex.getCode());
    }
}
