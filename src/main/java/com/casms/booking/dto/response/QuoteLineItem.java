package com.casms.booking.dto.response;

import com.casms.booking.enums.CabinSelectionMode;
import com.casms.cruisepackage.dto.CruisePackagePurchaseSelection;
import com.casms.ship.enums.CabinType;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QuoteLineItem {
    private UUID cabinId;
    private String cabinNumber;
    private CabinType cabinType;
    private Integer deckNumber;
    private BigDecimal baseFare;
    private BigDecimal priceMultiplier;
    private BigDecimal cabinPrice;

    private UUID tourPackageId;
    private String packageName;
    private BigDecimal packagePrice;

    private BigDecimal itemTotal;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private CabinSelectionMode cabinSelectionMode;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String cabinGroupKey;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private CruisePackagePurchaseSelection fareSelection;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long roomRateApprovalRevision;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private UUID servicePackageId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long servicePackageRevision;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private BigDecimal servicePackageGrossPrice;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private BigDecimal servicePackageDiscountAmount;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String servicePackageVoucherCode;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private UUID optionalInsuranceSelectionId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private BigDecimal optionalInsuranceAmount;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private BigDecimal cabinTaxAmount;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private BigDecimal packageTaxAmount;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String cabinTaxCode;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private BigDecimal cabinTaxRate;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String packageTaxCode;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private BigDecimal packageTaxRate;
}
