package com.casms.booking.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.common.exception.BusinessException;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruisePricingPolicy;
import com.casms.ship.enums.PricingPolicyStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EffectiveCommercialTermsServiceTest {
    private final Cruise cruise = new Cruise();
    private final CruisePricingPolicy pricing = new CruisePricingPolicy();

    EffectiveCommercialTermsServiceTest() {
        cruise.setCruiseId(UUID.randomUUID());
        cruise.setSaleCurrency("VND");
        cruise.setDepartureDatetime(Instant.parse("2027-10-01T10:00:00Z"));
        pricing.setPricingPolicyId(UUID.randomUUID());
        pricing.setStatus(PricingPolicyStatus.APPROVED);
        pricing.setPolicyVersion("PRICE-1");
        pricing.setCurrency("VND");
        pricing.setDepositPercentage(new BigDecimal("0.25"));
        pricing.setFullPaymentCutoffDays(4);
        pricing.setFinalPaymentDueDays(5);
    }

    @Test
    void packageTermsKeepCompatibilityDefaultsUntilApprovedCompositionIsEnabled() {
        var sale = new EffectiveCommercialTermsService.SaleTerms(
                "TERMS-4", "approved-policy-hash", BigDecimal.TEN, BigDecimal.ZERO);
        var compatible = EffectiveCommercialTermsService.resolve(cruise, sale, null, false);
        var approved = EffectiveCommercialTermsService.resolve(cruise, sale, pricing, true);
        assertEquals(new BigDecimal("0.30"), compatible.depositRate());
        assertEquals(7, compatible.cutoffDays());
        assertEquals(pricing.getDepositPercentage(), approved.depositRate());
        assertEquals(4, approved.cutoffDays());
        assertEquals(sale.portFee(), approved.portFee());
        assertNotEquals(compatible.fingerprint(), approved.fingerprint());
    }

    @Test
    void fingerprintsChangeForPolicyOrDepartureChangesButNotDecimalScale() {
        var original = EffectiveCommercialTermsService.resolve(cruise, null, pricing, false);
        pricing.setDepositPercentage(new BigDecimal("0.2500"));
        assertEquals(original.fingerprint(),
                EffectiveCommercialTermsService.resolve(cruise, null, pricing, false).fingerprint());
        pricing.setRevision(pricing.getRevision() + 1);
        assertNotEquals(original.fingerprint(),
                EffectiveCommercialTermsService.resolve(cruise, null, pricing, false).fingerprint());
    }

    @Test
    void rejectsMissingApprovalAndMismatchedCurrencyForStrictPackageTerms() {
        var sale = new EffectiveCommercialTermsService.SaleTerms(
                "TERMS-4", "approved-policy-hash", BigDecimal.ZERO, BigDecimal.ZERO);
        assertEquals("PRICING_POLICY_MISSING", assertThrows(BusinessException.class,
                () -> EffectiveCommercialTermsService.resolve(cruise, sale, null, true)).getCode());
        pricing.setCurrency("USD");
        assertEquals("CURRENCY_MISMATCH", assertThrows(BusinessException.class,
                () -> EffectiveCommercialTermsService.resolve(cruise, sale, pricing, true)).getCode());
    }
}
