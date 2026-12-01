package com.casms.ship.service;

import com.casms.activity.entity.OnboardActivity;
import com.casms.activity.service.ActivityService;
import com.casms.activity.service.ShoreExcursionService;
import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.service.ServiceScheduleManagementService;
import jakarta.persistence.EntityManager;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProgramHandoffMutationGuardTest {
    private final UUID cruise = UUID.randomUUID(), activity = UUID.randomUUID(), assignee = UUID.randomUUID();
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CruiseMainflowService plans = mock(CruiseMainflowService.class);
    private final EntityManager em = mock(EntityManager.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final CruiseWorkHandoffService handoffs = new CruiseWorkHandoffService(jdbc, mock(ItineraryProgramPolicy.class));
    private final CruisePlanMutationGuard guard = new CruisePlanMutationGuard(plans, jdbc, transactions, em, handoffs);
    private String status = "IN_PROGRESS";
    private UUID actorId = assignee;
    private CasmsPrincipal actor;

    @BeforeEach void setup() {
        actor = mock(CasmsPrincipal.class);
        when(actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER)).thenReturn(true);
        when(actor.hasAuthority("TOUR_PACKAGE_MANAGE")).thenReturn(true);
        when(actor.getUserId()).thenAnswer(call -> actorId);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, List.of()));
        when(transactions.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(jdbc.queryForList(anyString(), eq(UUID.class), any())).thenReturn(List.of(cruise));
        when(jdbc.queryForObject(contains("FROM \"CruiseWorkHandoff\""), eq(Boolean.class), eq(cruise), any(), eq(true)))
                .thenAnswer(call -> "IN_PROGRESS".equals(status) && assignee.equals(actorId));
        when(jdbc.queryForMap(anyString(), eq(activity))).thenReturn(Map.of());
        when(plans.planSnapshot(cruise)).thenReturn("unchanged");
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    private ProceedingJoinPoint call(Object target, String method, Object... args) {
        var call = mock(ProceedingJoinPoint.class);
        var signature = mock(Signature.class);
        when(call.getTarget()).thenReturn(target);
        when(call.getSignature()).thenReturn(signature);
        when(signature.getName()).thenReturn(method);
        when(call.getArgs()).thenReturn(args);
        return call;
    }
    private void denied(ProceedingJoinPoint call) throws Throwable {
        assertEquals("PROGRAM_HANDOFF_READ_ONLY", assertThrows(BusinessException.class, () -> guard.guard(call)).getCode());
        verify(call, never()).proceed();
    }
    @Test void completedPendingReturnedAndUnassignedCannotUseLegacyUpdate() throws Throwable {
        for (String state : List.of("PENDING", "COMPLETED", "RETURNED", "MISSING")) {
            status = state;
            denied(call(mock(ActivityService.class), "updateActivity", activity, new OnboardActivity()));
        }
        status = "IN_PROGRESS"; actorId = UUID.randomUUID();
        denied(call(mock(ActivityService.class), "updateActivity", activity, new OnboardActivity()));
        verifyNoInteractions(em);
        verify(plans, never()).planSnapshot(any());
    }
    @Test void acceptedAssigneeCanWriteAndReturningThenAcceptingRestoresAccess() throws Throwable {
        var call = call(mock(ActivityService.class), "updateActivity", activity, new OnboardActivity());
        guard.guard(call);
        status = "COMPLETED";
        denied(call(mock(ActivityService.class), "updateActivity", activity, new OnboardActivity()));
        status = "PENDING";
        denied(call(mock(ActivityService.class), "updateActivity", activity, new OnboardActivity()));
        status = "IN_PROGRESS";
        guard.guard(call);
        verify(call, times(2)).proceed();
    }
    @Test void excursionAndServiceWritersAlsoDenyBeforeAnyMutation() throws Throwable {
        status = "COMPLETED";
        for (String method : List.of("update", "updateCommercial", "deleteDraft"))
            denied(call(mock(ShoreExcursionService.class), method, activity, null));
        for (String method : List.of("create", "update"))
            denied(call(mock(ServiceScheduleManagementService.class), method, activity, cruise, null));
        denied(call(mock(ServiceScheduleManagementService.class), "remove", activity, cruise));
        verifyNoInteractions(em);
    }
    @Test void createAndDeleteAndScheduleCannotBypassThroughLegacyActivityRoutes() throws Throwable {
        status = "COMPLETED";
        denied(call(mock(ActivityService.class), "createActivity", new OnboardActivity(), cruise));
        denied(call(mock(ActivityService.class), "scheduleCatalog", cruise, null));
        denied(call(mock(ActivityService.class), "deleteActivity", activity));
    }
    @Test void independentCatalogueAndOnboardLifecycleDoNotRequireHandoff() throws Throwable {
        status = "COMPLETED";
        for (String method : List.of("saveCatalog", "createDefinition", "lifecycle", "attendance")) {
            var call = call(mock(ActivityService.class), method, activity, null);
            guard.guard(call);
            verify(call).proceed();
        }
        when(jdbc.queryForList(contains("FROM \"OnboardActivity\""), eq(UUID.class), eq(activity)))
                .thenReturn(java.util.Collections.singletonList(null));
        when(jdbc.queryForObject(contains("SELECT catalog_entry"), eq(Boolean.class), eq(activity))).thenReturn(true);
        var catalogDelete = call(mock(ActivityService.class), "deleteActivity", activity);
        guard.guard(catalogDelete);
        verify(catalogDelete).proceed();
    }
    @Test void nonAsmActorsKeepExistingChecksWithoutNewHandoffRestriction() throws Throwable {
        when(actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER)).thenReturn(false);
        status = "COMPLETED";
        var call = call(mock(ActivityService.class), "updateActivity", activity, new OnboardActivity());
        guard.guard(call);
        verify(call).proceed();
    }
    @Test void actualServiceProxyInterceptsLegacyUpdateBeforeTargetExecutes() {
        var target = mock(ActivityService.class);
        var factory = new AspectJProxyFactory(target);
        factory.addAspect(guard);
        ActivityService proxy = factory.getProxy();
        status = "COMPLETED";
        var input = new OnboardActivity();
        assertEquals("PROGRAM_HANDOFF_READ_ONLY", assertThrows(BusinessException.class, () -> proxy.updateActivity(activity, input)).getCode());
        verify(target, never()).updateActivity(any(), any());
        status = "IN_PROGRESS";
        proxy.updateActivity(activity, input);
        verify(target).updateActivity(activity, input);
    }
}
