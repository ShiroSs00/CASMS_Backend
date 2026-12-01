package com.casms.pos;

import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.common.exception.BusinessException;
import com.casms.payment.repository.ChargeRepository;
import com.casms.payment.repository.OnboardAccountRepository;
import com.casms.payment.repository.OnboardTransactionRepository;
import com.casms.servicepackage.repository.ServiceRepository;
import com.casms.servicepackage.repository.ServiceRequestRepository;
import com.casms.servicepackage.repository.ServiceScheduleRepository;
import com.casms.servicepackage.service.ServiceRequestService;
import com.casms.ship.repository.DeckServiceAssignmentRepository;
import com.casms.ship.service.DeckServiceAssignmentService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PosServiceActivityAreaTest {
    private final PosRepository repository = mock(PosRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final PosService service = new PosService(
            repository,
            mock(PosAccessService.class),
            mock(PosDeviceAccountService.class),
            mock(PosStaffResourceService.class),
            mock(ResourceOperationService.class),
            mock(ServiceRepository.class),
            mock(DeckServiceAssignmentRepository.class),
            mock(DeckServiceAssignmentService.class),
            mock(ServiceRequestService.class),
            mock(ServiceRequestRepository.class),
            mock(ServiceScheduleRepository.class),
            mock(BookingPassengerRepository.class),
            mock(OnboardAccountRepository.class),
            mock(ChargeRepository.class),
            mock(PosLedgerService.class),
            mock(OnboardTransactionRepository.class),
            encoder);

    @Test
    void activitySpaceAllowsAttendancePosAndBlocksServicePosAndServiceAssignment() {
        UUID shipId = UUID.randomUUID(), areaId = UUID.randomUUID(), deckId = UUID.randomUUID(), serviceId = UUID.randomUUID();
        var activityArea = new PosRepository.Area(areaId, shipId, deckId, "READY", "ACTIVITY_SPACE");
        when(repository.area(shipId, areaId, true)).thenReturn(Optional.of(activityArea));
        when(encoder.encode(any())).thenReturn("hashed");

        // 1. Attendance-only POS on ACTIVITY_SPACE -> ALLOWED
        var attendanceInput = new PosDtos.TerminalInput(
                areaId, "POS-ACT-01", "Activity Checkin POS",
                Set.of(PosPermission.ACTIVITY_READ, PosPermission.ACTIVITY_ATTENDANCE), true);
        var created = service.create(shipId, attendanceInput);
        assertEquals("POS-ACT-01", created.terminal().code());
        verify(repository).createDevice(any(), eq("hashed"));

        // 2. Service-sale POS on ACTIVITY_SPACE -> REJECTED
        var servicePosInput = new PosDtos.TerminalInput(
                areaId, "POS-SVC-01", "Bar POS",
                Set.of(PosPermission.SERVICE_SALE, PosPermission.ACTIVITY_ATTENDANCE), true);
        BusinessException posError = assertThrows(BusinessException.class, () -> service.create(shipId, servicePosInput));
        assertEquals("ACTIVITY_AREA_SERVICE_POS_CONFLICT", posError.getCode());

        // 3. Updating existing terminal linked to ACTIVITY_SPACE with service permission -> REJECTED
        UUID terminalId = created.terminal().terminalId();
        when(repository.device(terminalId, true)).thenReturn(Optional.of(new PosRepository.Device(created.terminal(), "hashed")));
        when(repository.terminalLinkedToActivitySpace(terminalId)).thenReturn(true);
        var updateInput = new PosDtos.TerminalUpdate(
                "Upgraded POS", Set.of(PosPermission.SERVICE_READ, PosPermission.ACTIVITY_ATTENDANCE), true);
        BusinessException updateError = assertThrows(BusinessException.class, () -> service.update(terminalId, updateInput));
        assertEquals("ACTIVITY_AREA_SERVICE_POS_CONFLICT", updateError.getCode());

        // 4. Assigning a Service to ACTIVITY_SPACE -> REJECTED
        BusinessException assignError = assertThrows(
                BusinessException.class,
                () -> service.assign(shipId, areaId, serviceId, new PosDtos.AssignmentInput(null, true)));
        assertEquals("ACTIVITY_AREA_CONFLICT", assignError.getCode());
    }
}
