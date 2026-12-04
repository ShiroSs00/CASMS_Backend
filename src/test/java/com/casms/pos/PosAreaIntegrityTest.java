package com.casms.pos;

import com.casms.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PosAreaIntegrityTest {
    @Mock PosRepository repository;
    @Mock PasswordEncoder encoder;
    @InjectMocks PosService service;
    private final UUID ship = UUID.randomUUID(), area = UUID.randomUUID(), deck = UUID.randomUUID();

    private void area(String status, String usage) {
        when(repository.area(ship, area, true)).thenReturn(Optional.of(new PosRepository.Area(area, ship, deck, status, usage)));
    }
    private PosDtos.TerminalInput input() {
        return new PosDtos.TerminalInput(area, "ASM02", "Service POS", Set.of(PosPermission.SERVICE_READ), true);
    }
    private void rejects(String code) {
        assertEquals(code, assertThrows(BusinessException.class, () -> service.create(ship, input())).getCode());
        verify(repository, never()).createDevice(any(), any());
    }
    @Test void draftRejectsPosAndServicePlacement() {
        area("DRAFT", "SERVICE");
        rejects("POS_AREA_NOT_PUBLISHED");
        assertEquals("POS_AREA_NOT_PUBLISHED", assertThrows(BusinessException.class,
                () -> service.enableAreaServiceForPlacement(ship, area, UUID.randomUUID())).getCode());
    }
    @Test void readyUnclassifiedAreaCannotBeUsedOrPromoted() {
        area("READY", "OTHER");
        rejects("POS_AREA_CLASSIFICATION_REQUIRED");
        assertEquals("POS_AREA_CLASSIFICATION_REQUIRED", assertThrows(BusinessException.class,
                () -> service.assign(ship, area, UUID.randomUUID(), new PosDtos.AssignmentInput(Set.of(), true))).getCode());
        verify(repository, never()).assign(any(), any(), any());
    }
    @Test void activitySpaceRejectsServicePos() {
        area("READY", "ACTIVITY_SPACE");
        rejects("ACTIVITY_AREA_SERVICE_POS_CONFLICT");
    }
    @Test void readyServiceAreaAllowsPosCreation() {
        area("READY", "SERVICE");
        when(encoder.encode(any())).thenReturn("encoded-test-secret");
        var result = service.create(ship, input());
        assertEquals(area, result.terminal().areaId());
        verify(repository).createDevice(result.terminal(), "encoded-test-secret");
    }
}
