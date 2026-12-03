package com.casms.servicepackage.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import com.casms.cruisepackage.service.CruisePackageEntitlementService;
import com.casms.activity.entity.OnboardActivity;
import com.casms.activity.entity.ShoreExcursion;
import com.casms.servicepackage.entity.Service;
import com.casms.servicepackage.entity.TourPackage;
import com.casms.servicepackage.entity.TourPackageActivity;
import com.casms.servicepackage.entity.TourPackageExcursion;
import com.casms.servicepackage.entity.TourPackageService;
import com.casms.servicepackage.enums.BenefitType;
import com.casms.servicepackage.enums.TourPackageStatus;
import com.casms.servicepackage.repository.ServiceCategoryRepository;
import com.casms.servicepackage.service.ServiceCatalogReadService;
import com.casms.servicepackage.service.ServiceRequestService;
import com.casms.servicepackage.service.ServiceScheduleManagementService;
import com.casms.servicepackage.service.ServicepackageService;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.util.UUID;

@ExtendWith(MockitoExtension.class)
class ServicepackageControllerTest {
    @Mock ServicepackageService service;
    @Mock ServiceRequestService serviceRequests;
    @Mock com.casms.servicepackage.service.ServiceRequestScope requestScope;
    @Mock ServiceCatalogReadService catalogReads;
    @Mock ServiceScheduleManagementService scheduleManagement;
    @Mock ServiceCategoryRepository categoryRepository;
    @Mock CruisePackageEntitlementService fareEntitlements;

    @Test
    void packageBenefits_doesNotExposeDraftPackageToPublic() {
        UUID packageId = UUID.randomUUID();
        TourPackage draft = new TourPackage();
        draft.setStatus(TourPackageStatus.DRAFT);
        when(service.tourPackage(packageId)).thenReturn(draft);

        ServicepackageController controller =
                new ServicepackageController(
                        service,
                        serviceRequests,
                        requestScope,
                        catalogReads,
                        scheduleManagement,
                        categoryRepository,
                        fareEntitlements);

        assertThrows(
                AccessDeniedException.class, () -> controller.packageBenefits(packageId, null));
        verify(service, never()).packageServices(packageId);
        verify(service, never()).packageActivities(packageId);
        verify(service, never()).packageExcursions(packageId);
    }

    @Test
    void packageServiceView_includesQuotaPeriodAndOveragePolicy() {
        var packageId = UUID.randomUUID();
        var serviceId = UUID.randomUUID();
        var tourPackage = new TourPackage();
        tourPackage.setTourPackageId(packageId);
        var catalogService = new Service();
        catalogService.setServiceId(serviceId);

        var mapping = new TourPackageService();
        mapping.setTourPackage(tourPackage);
        mapping.setService(catalogService);
        mapping.setBenefitType(BenefitType.INCLUDED);
        mapping.setQuantityLimit(3);
        mapping.setUnitCode("DAY");
        mapping.setOwnerScope("PASSENGER");
        mapping.setUsagePeriod("PER_PACKAGE");
        mapping.setOveragePolicy("CHARGE_CATALOG_PRICE");

        var view = ServicepackageController.PackageServiceView.of(mapping);

        assertEquals(packageId, view.packageId());
        assertEquals(serviceId, view.serviceId());
        assertEquals(BenefitType.INCLUDED, view.benefitType());
        assertEquals(3, view.quantityLimit());
        assertEquals("DAY", view.unitCode());
        assertEquals("PASSENGER", view.ownerScope());
        assertEquals("PER_PACKAGE", view.usagePeriod());
        assertEquals("CHARGE_CATALOG_PRICE", view.overagePolicy());
    }

    @Test
    void packageActivityAndExcursionViews_includeUsageRules() {
        var packageId = UUID.randomUUID();
        var tourPackage = new TourPackage();
        tourPackage.setTourPackageId(packageId);
        var activity = new OnboardActivity();
        var excursion = new ShoreExcursion();

        var activityMapping = new TourPackageActivity();
        activityMapping.setTourPackage(tourPackage);
        activityMapping.setOnboardActivity(activity);
        activityMapping.setBenefitType(BenefitType.INCLUDED);
        activityMapping.setQuantityLimit(2);
        activityMapping.setUnitCode("PARTICIPATION");
        activityMapping.setOwnerScope("PASSENGER");
        activityMapping.setUsagePeriod("PER_PACKAGE");
        activityMapping.setOveragePolicy("BLOCK");

        var excursionMapping = new TourPackageExcursion();
        excursionMapping.setTourPackage(tourPackage);
        excursionMapping.setShoreExcursion(excursion);
        excursionMapping.setBenefitType(BenefitType.INCLUDED);
        excursionMapping.setQuantityLimit(1);
        excursionMapping.setUnitCode("PARTICIPATION");
        excursionMapping.setOwnerScope("PASSENGER");
        excursionMapping.setUsagePeriod("PER_PACKAGE");
        excursionMapping.setOveragePolicy("BLOCK");

        var activityView = ServicepackageController.PackageActivityView.of(activityMapping);
        var excursionView = ServicepackageController.PackageExcursionView.of(excursionMapping);

        assertEquals(2, activityView.quantityLimit());
        assertEquals("PARTICIPATION", activityView.unitCode());
        assertEquals("PER_PACKAGE", activityView.usagePeriod());
        assertEquals("BLOCK", activityView.overagePolicy());
        assertEquals(1, excursionView.quantityLimit());
        assertEquals("PARTICIPATION", excursionView.unitCode());
        assertEquals("PER_PACKAGE", excursionView.usagePeriod());
        assertEquals("BLOCK", excursionView.overagePolicy());
    }
}
