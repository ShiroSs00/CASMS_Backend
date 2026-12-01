package com.casms.servicepackage.entity;

import com.casms.activity.entity.ShoreExcursion;
import com.casms.servicepackage.enums.BenefitType;

import jakarta.persistence.*;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Setter;

import java.io.Serializable;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "\"TourPackageExcursion\"")
@IdClass(TourPackageExcursion.TourPackageExcursionId.class)
public class TourPackageExcursion {

    @Id
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tour_package_id", nullable = false)
    private TourPackage tourPackage;

    @Id
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shore_excursion_id", nullable = false)
    private ShoreExcursion shoreExcursion;

    @Enumerated(EnumType.STRING)
    @Column(name = "benefit_type", nullable = false)
    private BenefitType benefitType;

    @Column(name = "quantity_limit")
    private Integer quantityLimit;

    @Column(name = "unit_code", length = 30)
    private String unitCode;

    @Column(name = "owner_scope", nullable = false, length = 20)
    private String ownerScope = "PASSENGER";

    @Column(name = "usage_period", nullable = false, length = 20)
    private String usagePeriod = "PER_PACKAGE";

    @Column(name = "overage_policy", nullable = false, length = 30)
    private String overagePolicy = "BLOCK";

    @Getter
    @Setter
    @EqualsAndHashCode
    public static class TourPackageExcursionId implements Serializable {
        private UUID tourPackage;
        private UUID shoreExcursion;
    }
}
