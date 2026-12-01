package com.casms.servicepackage.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.casms.identity.entity.User;
import com.casms.servicepackage.entity.ServiceRequest;
import com.casms.servicepackage.enums.ServiceRequestStatus;
import com.casms.servicepackage.repository.ServiceRequestRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

@ExtendWith(MockitoExtension.class)
class AssignedServiceRequestTest {
    @Mock ServiceRequestRepository requests;
    @InjectMocks ServiceRequestService service;
    UUID actor = UUID.randomUUID(), id = UUID.randomUUID();
    ServiceRequest task;
    @BeforeEach void prepare() {
        var user = new User(); user.setUserId(actor);
        task = new ServiceRequest(); task.setServiceRequestId(id);
        task.setAssignedUser(user); task.setStatus(ServiceRequestStatus.ACCEPTED);
    }

    @Test void staffListUsesAssignmentQueryWithoutLoadingGlobalRequests() {
        when(requests.findAssignedWork(actor)).thenReturn(List.of(task));
        assertEquals(List.of(task), service.listForActor(actor, true, true));
        verify(requests, never()).findAll();
    }

    @Test void readOutsideAssignmentFailsBeforeReturningCustomerData() {
        when(requests.isAssignedWork(id, actor)).thenReturn(false);
        assertThrows(AccessDeniedException.class, () -> service.getForActor(id, actor, true, true));
        verify(requests, never()).findById(any());
    }

    @Test void assignedStartChecksPersistedScopeAfterRowLock() {
        when(requests.lockById(id)).thenReturn(Optional.of(task));
        when(requests.isAssignedWork(id, actor)).thenReturn(true);
        service.transitionAssignedRequest(id, actor, "start", null, null);
        assertEquals(ServiceRequestStatus.IN_PROGRESS, task.getStatus());
        var order = inOrder(requests);
        order.verify(requests).lockById(id);
        order.verify(requests).isAssignedWork(id, actor);
    }

    @Test void reassignedOrRemovedWorkCannotBeStarted() {
        when(requests.lockById(id)).thenReturn(Optional.of(task));
        when(requests.isAssignedWork(id, actor)).thenReturn(false);
        assertThrows(AccessDeniedException.class, () -> service.transitionAssignedRequest(id, actor, "start", null, null));
        assertEquals(ServiceRequestStatus.ACCEPTED, task.getStatus());
    }

    @Test void employeeCannotStealAssignmentOrCancelCustomerRequest() {
        when(requests.lockById(id)).thenReturn(Optional.of(task));
        when(requests.isAssignedWork(id, actor)).thenReturn(true);
        for (String action : List.of("assign", "cancel"))
            assertThrows(AccessDeniedException.class, () -> service.transitionAssignedRequest(id, actor, action, null, null));
        assertEquals(actor, task.getAssignedUser().getUserId());
        assertEquals(ServiceRequestStatus.ACCEPTED, task.getStatus());
    }

    @Test void duplicateCompletionReturnsPersistedResultWithoutRecordingUsageAgain() {
        task.setStatus(ServiceRequestStatus.COMPLETED);
        when(requests.lockById(id)).thenReturn(Optional.of(task));
        when(requests.isAssignedWork(id, actor)).thenReturn(true);
        assertSame(task, service.transitionAssignedRequest(id, actor, "complete", null, null));
        assertEquals(ServiceRequestStatus.COMPLETED, task.getStatus());
    }
}
