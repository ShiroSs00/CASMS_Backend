package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.repository.*;
import com.casms.ship.dto.request.OperationalRegulationRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import java.time.Instant;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class CruisePrivateRegulationTest {
    @Mock CruiseRegulationRepository cruiseRegulationRepository;
    @Mock CruiseRepository cruiseRepository;
    @Mock ShipRegulationRepository shipRegulationRepository;
    @Mock OperationalRegulationRepository operationalRegulationRepository;
    @Mock OperationalRegulationService operationalRegulationService;
    @Mock CruiseMainflowService mainflow;
    @InjectMocks CruiseRegulationService service;
    UUID cruiseId=UUID.randomUUID(),actorId=UUID.randomUUID();
    Cruise cruise;
    @BeforeEach void setup(){
        cruise=new Cruise();cruise.setCruiseId(cruiseId);cruise.setStatus(CruiseStatus.DRAFT);
        var owner=new User();owner.setUserId(actorId);cruise.setPreparationCoordinator(owner);
        var actor=mock(CasmsPrincipal.class);
        lenient().when(actor.getUserId()).thenReturn(actorId);
        lenient().when(actor.hasRole(Role.CRUISE_MANAGER)).thenReturn(true);
        lenient().when(actor.hasAuthority("CRUISE_REGULATION_ASSIGN")).thenReturn(true);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor,null,List.of()));
        lenient().when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    @Test void nonCoordinatorCannotCreatePrivateRegulation(){
        cruise.getPreparationCoordinator().setUserId(UUID.randomUUID());
        assertEquals("PREPARATION_SCOPE_FORBIDDEN",assertThrows(BusinessException.class,()->service.createPrivate(cruiseId,new OperationalRegulationRequest())).getCode());
        verifyNoInteractions(operationalRegulationService,cruiseRegulationRepository);
    }
    @Test void frozenDossierCannotCreateRegulation(){
        doThrow(new BusinessException("PLAN_FROZEN","Frozen")).when(mainflow).assertEditable(cruiseId);
        assertThrows(BusinessException.class,()->service.createPrivate(cruiseId,new OperationalRegulationRequest()));
        verifyNoInteractions(operationalRegulationService,cruiseRegulationRepository);
    }
    @Test void createsAndLinksDraftBeforeRecordingAudit(){
        var input=new OperationalRegulationRequest();var regulation=new OperationalRegulation();regulation.setOwningCruiseId(cruiseId);
        when(operationalRegulationService.createPrivateDraft(cruiseId,input)).thenReturn(regulation);
        service.createPrivate(cruiseId,input);
        var link=ArgumentCaptor.forClass(CruiseRegulation.class);verify(cruiseRegulationRepository).saveAndFlush(link.capture());
        assertSame(cruise,link.getValue().getCruise());assertSame(regulation,link.getValue().getRegulation());
        var order=inOrder(cruiseRegulationRepository,mainflow);order.verify(cruiseRegulationRepository).saveAndFlush(any());
        order.verify(mainflow).recordOperationalEvent(cruiseId,"CREATE_PRIVATE_REGULATION",actorId);
    }
    @Test void otherCruiseCannotEditPrivateRegulation(){
        var id=UUID.randomUUID();var regulation=new OperationalRegulation();regulation.setOwningCruiseId(UUID.randomUUID());
        when(operationalRegulationRepository.findById(id)).thenReturn(Optional.of(regulation));
        assertEquals("REGULATION_SCOPE_MISMATCH",assertThrows(BusinessException.class,()->service.updatePrivate(cruiseId,id,0L,new OperationalRegulationRequest())).getCode());
        verifyNoInteractions(operationalRegulationService);
    }
    @Test void activePrivateRegulationCannotBeEditedOrDeleted(){
        var id=UUID.randomUUID();var regulation=new OperationalRegulation();regulation.setOwningCruiseId(cruiseId);regulation.setStatus(RegulationStatus.ACTIVE);
        when(operationalRegulationRepository.findById(id)).thenReturn(Optional.of(regulation));
        assertThrows(BusinessException.class,()->service.updatePrivate(cruiseId,id,0L,new OperationalRegulationRequest()));
        assertThrows(BusinessException.class,()->service.deletePrivate(cruiseId,id,0L));
        verify(operationalRegulationRepository,never()).delete(any());
    }
    @Test void activationRespectsEffectiveDate(){
        var id=UUID.randomUUID();var regulation=new OperationalRegulation();regulation.setOwningCruiseId(cruiseId);
        regulation.setStatus(RegulationStatus.DRAFT);regulation.setEffectiveFrom(Instant.now().plusSeconds(3600));
        when(operationalRegulationRepository.findById(id)).thenReturn(Optional.of(regulation));
        assertEquals("REGULATION_ACTIVATION_INVALID",assertThrows(BusinessException.class,()->service.activatePrivate(cruiseId,id,0L)).getCode());
        verify(operationalRegulationRepository,never()).saveAndFlush(any());
    }

    @Test void staleRevisionRejectsEveryPrivateMutationBeforeWriteOrAudit(){
        var id=UUID.randomUUID();
        var regulation=new OperationalRegulation();
        regulation.setOwningCruiseId(cruiseId);
        regulation.setStatus(RegulationStatus.DRAFT);
        regulation.setRevision(3L);
        when(operationalRegulationRepository.findById(id)).thenReturn(Optional.of(regulation));

        assertEquals("STALE_REVISION",assertThrows(BusinessException.class,
                ()->service.updatePrivate(cruiseId,id,2L,new OperationalRegulationRequest())).getCode());
        assertEquals("STALE_REVISION",assertThrows(BusinessException.class,
                ()->service.activatePrivate(cruiseId,id,2L)).getCode());
        assertEquals("STALE_REVISION",assertThrows(BusinessException.class,
                ()->service.deletePrivate(cruiseId,id,2L)).getCode());

        assertEquals(RegulationStatus.DRAFT,regulation.getStatus());
        verifyNoInteractions(operationalRegulationService,cruiseRegulationRepository);
        verify(operationalRegulationRepository,never()).saveAndFlush(any());
        verify(operationalRegulationRepository,never()).delete(any());
        verify(mainflow,never()).recordOperationalEvent(any(),any(),any());
    }
}
