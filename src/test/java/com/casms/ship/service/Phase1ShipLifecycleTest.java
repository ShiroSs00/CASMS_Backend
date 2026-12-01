package com.casms.ship.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.casms.common.exception.BusinessException;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.notification.service.NotificationService;
import com.casms.ship.dto.request.CabinCreateRequest;
import com.casms.ship.dto.request.CabinUpdateRequest;
import com.casms.ship.dto.request.ShipCreateRequest;
import com.casms.ship.dto.request.ShipOperationalProfile;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.ShipModelObjectRepository;
import com.casms.ship.repository.ShipRepository;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

class Phase1ShipLifecycleTest {

    @Test
    void shipCreateDefaultsToReadyAndRejectsDraft() {
        ShipRepository shipRepository = mock(ShipRepository.class);
        BusinessCodeGenerator codes = mock(BusinessCodeGenerator.class);
        when(codes.next("SH")).thenReturn("SH-0001");
        when(shipRepository.save(any(Ship.class))).thenAnswer(inv -> inv.getArgument(0));

        ShipService service =
                new ShipService(shipRepository, null, null, null, null, null, codes, null, null);

        ShipCreateRequest req = new ShipCreateRequest();
        req.setShipName("OceVie Horizon");
        req.setTotalCapacity(200);
        req.setTotalDecks(10);

        var created = service.create(req);
        assertThat(created.getStatus()).isEqualTo(ShipStatus.READY);

        ShipCreateRequest draftReq = new ShipCreateRequest();
        draftReq.setShipName("OceVie Draft");
        draftReq.setTotalCapacity(100);
        draftReq.setTotalDecks(10);
        draftReq.setStatus(ShipStatus.DRAFT);

        assertThatThrownBy(() -> service.create(draftReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo("INVALID_SHIP_STATUS"));
    }

    @Test
    void shipChangeStatusEnforcesRg01Matrix() {
        ShipRepository shipRepository = mock(ShipRepository.class);
        CruiseRepository cruiseRepository = mock(CruiseRepository.class);
        ShipService service =
                new ShipService(shipRepository, cruiseRepository, null, null, null, null, null, null, null);

        UUID shipId = UUID.randomUUID();
        Ship readyShip = new Ship();
        readyShip.setShipId(shipId);
        readyShip.setStatus(ShipStatus.READY);
        when(shipRepository.findByIdForUpdate(shipId)).thenReturn(Optional.of(readyShip));

        // Manual IN_SERVICE is forbidden (system-managed)
        assertThatThrownBy(() -> service.changeStatus(shipId, ShipStatus.IN_SERVICE))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getCode()).isEqualTo("SYSTEM_MANAGED_STATUS");
                });

        // RETIRED is terminal
        readyShip.setStatus(ShipStatus.RETIRED);
        assertThatThrownBy(() -> service.changeStatus(shipId, ShipStatus.READY))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo("INVALID_SHIP_STATUS_TRANSITION"));
    }

    @Test
    void expiredClassificationAutoTransitionsToMaintenanceAndNotifiesShipManager() {
        ShipRepository shipRepository = mock(ShipRepository.class);
        CruiseRepository cruiseRepository = mock(CruiseRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        NotificationService notifications = mock(NotificationService.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);

        UUID shipId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();

        Ship ship = new Ship();
        ship.setShipId(shipId);
        ship.setShipCode("SH-EXP");
        ship.setShipName("OceVie Expiry");
        ship.setStatus(ShipStatus.READY);
        ship.setCreatedByShipManagerId(managerId);
        ship.setOperationalProfile(
                new ShipOperationalProfile(
                        null, null, null, null, null, null, null, null,
                        "Lloyd's Register",
                        LocalDate.now().minusYears(2),
                        LocalDate.now().minusDays(1),
                        List.of("CERT-1"), List.of("WAR-1"), List.of("MNT-1")));

        User manager = new User();
        manager.setUserId(managerId);
        manager.setUsername("ship_manager");
        manager.setStatus(UserStatus.ACTIVE);
        manager.setRoles(Set.of(Role.SHIP_MANAGER));

        when(shipRepository.findByIdForUpdate(shipId)).thenReturn(Optional.of(ship));
        when(cruiseRepository.existsByShip_ShipIdAndStatus(eq(shipId), any())).thenReturn(false);
        when(userRepository.findById(managerId)).thenReturn(Optional.of(manager));
        when(jdbc.queryForList(anyString(), eq(UUID.class), eq(managerId), eq(shipId), eq(managerId)))
                .thenReturn(List.of(managerId));
        when(jdbc.update(anyString(), eq(shipId), eq(ship.getOperationalProfile().classificationExpiryDate())))
                .thenReturn(1);

        ShipClassificationExpiryService expiry =
                new ShipClassificationExpiryService(shipRepository, cruiseRepository, userRepository, notifications, jdbc);

        expiry.process(shipId, LocalDate.now());
        assertThat(ship.getStatus()).isEqualTo(ShipStatus.MAINTENANCE);
        // process holds the row lock; JPA dirty checking persists the state, not a repository.save call.
        verify(shipRepository).findByIdForUpdate(shipId);
        verify(notifications).notifyUser(eq(manager), eq(ShipClassificationExpiryService.NOTIFICATION_TYPE),
                eq("Đăng kiểm tàu đã hết hạn"), contains("Tàu đã được đưa vào bảo trì"), isNull());
    }

    @Test
    void operationalProfileExpiryMustBeStrictlyAfterLastClassificationDate() {
        LocalDate sameDay = LocalDate.of(2026, 5, 1);
        ShipOperationalProfile sameDateProfile =
                new ShipOperationalProfile(
                        null, null, null, null, null, null, null, null,
                        "DNV", sameDay, sameDay, null, null, null);
        assertThat(sameDateProfile.isExpiryNotBeforeLastClassification()).isFalse();

        ShipOperationalProfile validProfile =
                new ShipOperationalProfile(
                        null, null, null, null, null, null, null, null,
                        "DNV", sameDay, sameDay.plusDays(1), null, null, null);
        assertThat(validProfile.isExpiryNotBeforeLastClassification()).isTrue();
    }

    @Test
    void cabinBlocksCreateOccupiedAndUpdateWhenOccupied() {
        CabinRepository cabinRepository = mock(CabinRepository.class);
        ShipRepository shipRepository = mock(ShipRepository.class);
        DeckRepository deckRepository = mock(DeckRepository.class);
        CabinAssignmentRepository assignmentRepo = mock(CabinAssignmentRepository.class);
        ShipModelObjectRepository modelObjRepo = mock(ShipModelObjectRepository.class);

        CabinService service =
                new CabinService(cabinRepository, shipRepository, deckRepository, assignmentRepo, modelObjRepo);

        UUID shipId = UUID.randomUUID();
        UUID deckId = UUID.randomUUID();
        Ship ship = new Ship();
        ship.setShipId(shipId);
        Deck deck = new Deck();
        deck.setDeckId(deckId);
        deck.setShip(ship);
        when(shipRepository.findById(shipId)).thenReturn(Optional.of(ship));
        when(deckRepository.findById(deckId)).thenReturn(Optional.of(deck));

        CabinCreateRequest createReq = new CabinCreateRequest();
        createReq.setShipId(shipId);
        createReq.setDeckId(deckId);
        createReq.setCabinNumber("101");
        createReq.setCapacity(2);
        createReq.setStatus(CabinStatus.OCCUPIED);

        assertThatThrownBy(() -> service.create(createReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo("CABIN_OCCUPANCY_REQUIRES_ASSIGNMENT"));

        UUID cabinId = UUID.randomUUID();
        Cabin occupied = new Cabin();
        occupied.setCabinId(cabinId);
        occupied.setShip(ship);
        occupied.setDeck(deck);
        occupied.setCapacity(2);
        occupied.setIsAccessible(false);
        occupied.setStatus(CabinStatus.OCCUPIED);
        when(cabinRepository.findById(cabinId)).thenReturn(Optional.of(occupied));

        CabinUpdateRequest updateReq = new CabinUpdateRequest();
        updateReq.setCapacity(4);
        assertThatThrownBy(() -> service.update(cabinId, updateReq))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo("CABIN_OCCUPIED_IMMUTABLE"));
    }
}
