package com.casms.ship.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.casms.common.service.BusinessCodeGenerator;
import com.casms.identity.repository.UserRepository;
import com.casms.ship.entity.OperationalIssue;
import com.casms.ship.enums.OperationalIssueStatus;
import com.casms.ship.repository.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.*;
import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.ship.dto.request.OperationalIssueAssignRequest;

@ExtendWith(MockitoExtension.class)
class OperationalIssueServiceTest {
    @Mock OperationalIssueRepository issueRepository;
    @Mock ShipRepository shipRepository;
    @Mock CruiseRepository cruiseRepository;
    @Mock CabinRepository cabinRepository;
    @Mock UserRepository userRepository;
    @Mock BusinessCodeGenerator businessCodeGenerator;
    @InjectMocks OperationalIssueService service;

    @Test
    void detail_missingIssue_throws() {
        UUID id = UUID.randomUUID();
        when(issueRepository.findById(id)).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> service.detail(id));
    }

    @Test
    void startHandling_nonOpenIssue_throws() {
        UUID id = UUID.randomUUID();
        OperationalIssue issue = new OperationalIssue();
        issue.setStatus(OperationalIssueStatus.IN_PROGRESS);
        when(issueRepository.findById(id)).thenReturn(Optional.of(issue));
        assertThrows(IllegalStateException.class, () -> service.startHandling(id));
        verify(issueRepository, never()).save(issue);
    }

    @Test
    void startHandling_unassignedIssue_throws() {
        UUID id = UUID.randomUUID();
        OperationalIssue issue = new OperationalIssue();
        issue.setStatus(OperationalIssueStatus.OPEN);
        issue.setAssignedTo(null);
        when(issueRepository.findById(id)).thenReturn(Optional.of(issue));
        assertThrows(IllegalStateException.class, () -> service.startHandling(id));
        verify(issueRepository, never()).save(issue);
    }

    @Test
    void close_nonResolvedIssue_throws() {
        UUID id = UUID.randomUUID();
        OperationalIssue issue = new OperationalIssue();
        issue.setStatus(OperationalIssueStatus.OPEN);
        when(issueRepository.findById(id)).thenReturn(Optional.of(issue));
        assertThrows(IllegalStateException.class, () -> service.close(id));
    }

    @Test
    void verifyResolution_withoutResolution_throws() {
        UUID id = UUID.randomUUID();
        OperationalIssue issue = new OperationalIssue();
        issue.setStatus(OperationalIssueStatus.IN_PROGRESS);
        issue.setResolution(null);
        when(issueRepository.findById(id)).thenReturn(Optional.of(issue));
        assertThrows(
                IllegalStateException.class, () -> service.verifyResolution(id, UUID.randomUUID()));
        verifyNoInteractions(userRepository);
    }

    @Test
    void reopen_openIssue_throws() {
        UUID id = UUID.randomUUID();
        OperationalIssue issue = new OperationalIssue();
        issue.setStatus(OperationalIssueStatus.OPEN);
        when(issueRepository.findById(id)).thenReturn(Optional.of(issue));
        assertThrows(IllegalStateException.class, () -> service.reopen(id));
    }

    @Test
    void validateIssue_missingRequiredFields_throws() {
        UUID id = UUID.randomUUID();
        when(issueRepository.findById(id)).thenReturn(Optional.of(new OperationalIssue()));
        assertThrows(IllegalStateException.class, () -> service.validateIssue(id));
    }

    @Test
    void assignHandler_ineligibleUser_throwsHandlerNotEligible() {
        UUID issueId = UUID.randomUUID();
        UUID handlerId = UUID.randomUUID();
        OperationalIssue issue = new OperationalIssue();
        issue.setStatus(OperationalIssueStatus.OPEN);

        User passengerUser = new User();
        passengerUser.setUserId(handlerId);
        passengerUser.setStatus(UserStatus.ACTIVE);
        passengerUser.addRole(Role.PASSENGER);

        when(issueRepository.findById(issueId)).thenReturn(Optional.of(issue));
        when(userRepository.findById(handlerId)).thenReturn(Optional.of(passengerUser));

        OperationalIssueAssignRequest req =
                new OperationalIssueAssignRequest();
        req.setAssignedToId(handlerId);

        BusinessException ex =
                assertThrows(
                        BusinessException.class,
                        () -> service.assignHandler(issueId, req));
        assertEquals("HANDLER_NOT_ELIGIBLE", ex.getCode());
    }

    @Test
    void assignHandler_inactiveUser_throwsHandlerNotActive() {
        UUID issueId = UUID.randomUUID();
        UUID handlerId = UUID.randomUUID();
        OperationalIssue issue = new OperationalIssue();
        issue.setStatus(OperationalIssueStatus.OPEN);

        User inactiveUser = new User();
        inactiveUser.setUserId(handlerId);
        inactiveUser.setStatus(UserStatus.DISABLED);

        when(issueRepository.findById(issueId)).thenReturn(Optional.of(issue));
        when(userRepository.findById(handlerId)).thenReturn(Optional.of(inactiveUser));

        OperationalIssueAssignRequest req =
                new OperationalIssueAssignRequest();
        req.setAssignedToId(handlerId);

        BusinessException ex =
                assertThrows(
                        BusinessException.class,
                        () -> service.assignHandler(issueId, req));
        assertEquals("HANDLER_NOT_ACTIVE", ex.getCode());
    }

    @Test
    void assignHandler_eligibleStaff_succeeds() {
        UUID issueId = UUID.randomUUID();
        UUID handlerId = UUID.randomUUID();
        OperationalIssue issue = new OperationalIssue();
        issue.setStatus(OperationalIssueStatus.OPEN);

        User opsUser = new User();
        opsUser.setUserId(handlerId);
        opsUser.setStatus(UserStatus.ACTIVE);
        opsUser.addRole(Role.OPERATIONS_MANAGER);

        when(issueRepository.findById(issueId)).thenReturn(Optional.of(issue));
        when(userRepository.findById(handlerId)).thenReturn(Optional.of(opsUser));
        when(issueRepository.save(any(OperationalIssue.class))).thenAnswer(i -> i.getArgument(0));

        OperationalIssueAssignRequest req =
                new OperationalIssueAssignRequest();
        req.setAssignedToId(handlerId);

        var res = service.assignHandler(issueId, req);
        assertNotNull(res);
        assertEquals(handlerId, res.getAssignedToId());
        assertEquals(opsUser, issue.getAssignedTo());
    }
}
