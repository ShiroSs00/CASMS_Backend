package com.casms.ship.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import com.casms.common.exception.ResourceNotFoundException;

import java.util.*;

class ShipAreaServiceTest {
    final ShipModelRepository models = mock(ShipModelRepository.class);
    final ShipModelObjectRepository objects = mock(ShipModelObjectRepository.class);
    final ShipAreaService service = new ShipAreaService(models, objects, new ObjectMapper());

    ShipModel model(ShipModelStatus status) {
        var m = new ShipModel();
        m.setShipModelId(UUID.randomUUID());
        m.setStatus(status);
        return m;
    }

    ShipModelObject area(UUID shipId, String name, int deckNumber) {
        var ship = new Ship(); ship.setShipId(shipId);
        var deck = new Deck(); deck.setShip(ship); deck.setDeckId(UUID.randomUUID());
        deck.setDeckNumber(deckNumber); deck.setDeckName("Main");
        var object = new ShipModelObject(); object.setShipModelObjectId(UUID.randomUUID());
        object.setDeck(deck); object.setDisplayName(name); object.setMetadataJson("{\"kind\":\"library\"}");
        return object;
    }

    @ParameterizedTest
    @EnumSource(ShipModelStatus.class)
    void explicitOwnedModelReadsExactVersionWithoutStatusRestriction(ShipModelStatus status) {
        UUID ship = UUID.randomUUID(); var selected = model(status);
        var expected = area(ship, "Same name", 2);
        when(models.existsByShipModelIdAndShip_ShipId(selected.getShipModelId(), ship)).thenReturn(true);
        when(objects.findByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(
                selected.getShipModelId(), ShipModelObjectType.FACILITY)).thenReturn(List.of(expected));
        var rows = service.list(ship, selected.getShipModelId());
        assertEquals(List.of(expected.getShipModelObjectId()), rows.stream().map(r -> r.id()).toList());
        verify(models, never()).findByShipShipIdOrderByCreatedAtDesc(any());
        verify(objects).findByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(
                selected.getShipModelId(), ShipModelObjectType.FACILITY);
        verifyNoMoreInteractions(objects);
    }

    @Test
    void explicitEmptyModelDoesNotFallBackEvenWhenAnotherReadyExists() {
        UUID ship = UUID.randomUUID(), selected = UUID.randomUUID();
        when(models.existsByShipModelIdAndShip_ShipId(selected, ship)).thenReturn(true);
        when(objects.findByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(
                selected, ShipModelObjectType.FACILITY)).thenReturn(List.of());
        assertTrue(service.list(ship, selected).isEmpty());
        verify(models, never()).findByShipShipIdOrderByCreatedAtDesc(any());
    }

    @Test
    void foreignAndMissingModelsFailBeforeReadingObjectsWithSameNotFoundContract() {
        UUID ship = UUID.randomUUID();
        for (UUID id : List.of(UUID.randomUUID(), UUID.randomUUID())) {
            var error = assertThrows(ResourceNotFoundException.class, () -> service.list(ship, id));
            assertEquals("RESOURCE_NOT_FOUND", error.getCode());
            assertEquals(404, error.getStatus().value());
            assertEquals("Ship model not found with id: " + id, error.getMessage());
        }
        verifyNoInteractions(objects);
    }

    @Test
    void defaultSelectionKeepsNewestReadyDespiteNewerDraftAndSameAreaNames() {
        UUID ship = UUID.randomUUID();
        var draft = model(ShipModelStatus.DRAFT); var ready = model(ShipModelStatus.READY);
        var oldReady = model(ShipModelStatus.READY); var expected = area(ship, "Same name", 2);
        when(models.findByShipShipIdOrderByCreatedAtDesc(ship)).thenReturn(List.of(draft, ready, oldReady));
        when(objects.findByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(
                ready.getShipModelId(), ShipModelObjectType.FACILITY)).thenReturn(List.of(expected));
        assertEquals(expected.getShipModelObjectId(), service.list(ship).getFirst().id());
        verify(objects, never()).findByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(
                draft.getShipModelId(), ShipModelObjectType.FACILITY);
        verify(models, never()).existsByShipModelIdAndShip_ShipId(any(), any());
    }

    @Test
    void defaultFallsBackToLatestDraftAndPreservesMappingAndOrder() {
        UUID ship = UUID.randomUUID(); var draft = model(ShipModelStatus.DRAFT);
        var other = model(ShipModelStatus.DRAFT);
        var lateDeck = area(ship, "A", 3); var z = area(ship, "Z", 2); var a = area(ship, "A", 2);
        var foreign = area(UUID.randomUUID(), "Foreign", 1);
        when(models.findByShipShipIdOrderByCreatedAtDesc(ship)).thenReturn(List.of(draft, other));
        when(objects.findByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(
                draft.getShipModelId(), ShipModelObjectType.FACILITY)).thenReturn(List.of(lateDeck, z, foreign, a));
        var rows = service.list(ship);
        assertEquals(List.of(a.getShipModelObjectId(), z.getShipModelObjectId(), lateDeck.getShipModelObjectId()),
                rows.stream().map(r -> r.id()).toList());
        assertEquals("library", rows.getFirst().kind());
        assertEquals("Main", rows.getFirst().deckName());
    }

    @Test
    void onlyNonSelectableDefaultStatusesIsEmpty() {
        UUID ship = UUID.randomUUID();
        when(models.findByShipShipIdOrderByCreatedAtDesc(ship)).thenReturn(List.of(
                model(ShipModelStatus.PROCESSING), model(ShipModelStatus.FAILED), model(ShipModelStatus.ARCHIVED)));
        assertTrue(service.list(ship).isEmpty());
        assertEquals(0, service.count(ship));
        verifyNoInteractions(objects);
    }

    @Test
    void absentModelIsEmptyNot422() {
        UUID ship = UUID.randomUUID();
        when(models.findByShipShipIdOrderByCreatedAtDesc(ship)).thenReturn(List.of());
        assertEquals(0, service.count(ship));
        assertTrue(service.list(ship).isEmpty());
        verifyNoInteractions(objects);
    }

    @Test
    void readyVersionWinsWithoutDoubleCountingDraft() {
        UUID ship = UUID.randomUUID();
        var ready = model(ShipModelStatus.READY);
        var draft = model(ShipModelStatus.DRAFT);
        when(models.findByShipShipIdOrderByCreatedAtDesc(ship)).thenReturn(List.of(draft, ready));
        when(objects.countByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(
                        ready.getShipModelId(), ShipModelObjectType.FACILITY))
                .thenReturn(102L);
        assertEquals(102, service.count(ship));
        verify(objects, never())
                .countByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(
                        draft.getShipModelId(), ShipModelObjectType.FACILITY);
    }

    @Test
    void draftMappingsWorkBeforePublicationAndExcludeOtherShips() {
        UUID shipId = UUID.randomUUID();
        var draft = model(ShipModelStatus.DRAFT);
        var archived = model(ShipModelStatus.ARCHIVED);
        when(models.findByShipShipIdOrderByCreatedAtDesc(shipId))
                .thenReturn(List.of(archived, draft));
        var ship = new Ship();
        ship.setShipId(shipId);
        var deck = new Deck();
        deck.setShip(ship);
        deck.setDeckId(UUID.randomUUID());
        deck.setDeckName("Main");
        deck.setDeckNumber(2);
        var area = new ShipModelObject();
        area.setShipModelObjectId(UUID.randomUUID());
        area.setDeck(deck);
        area.setDisplayName("Reading room");
        area.setMetadataJson("{\"kind\":\"library\"}");
        var other = new ShipModelObject();
        var otherDeck = new Deck();
        var otherShip = new Ship();
        otherShip.setShipId(UUID.randomUUID());
        otherDeck.setShip(otherShip);
        other.setDeck(otherDeck);
        when(objects.findByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(
                        draft.getShipModelId(), ShipModelObjectType.FACILITY))
                .thenReturn(List.of(area, other));
        var rows = service.list(shipId);
        assertEquals(1, rows.size());
        assertEquals("library", rows.getFirst().kind());
        assertEquals(deck.getDeckId(), rows.getFirst().deckId());
    }
}
