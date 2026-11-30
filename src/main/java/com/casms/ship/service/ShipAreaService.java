package com.casms.ship.service;

import com.casms.ship.dto.response.ShipAreaResponse;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.ship.entity.ShipModel;
import com.casms.ship.enums.ShipModelObjectType;
import com.casms.ship.enums.ShipModelStatus;
import com.casms.ship.repository.ShipModelObjectRepository;
import com.casms.ship.repository.ShipModelRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import com.fasterxml.jackson.core.JsonProcessingException;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ShipAreaService {
    private final ShipModelRepository models;
    private final ShipModelObjectRepository objects;
    private final ObjectMapper json;

    private Optional<ShipModel> selectedModel(UUID shipId) {
        var versions = models.findByShipShipIdOrderByCreatedAtDesc(shipId);
        return versions.stream()
                .filter(m -> m.getStatus() == ShipModelStatus.READY)
                .findFirst()
                .or(
                        () ->
                                versions.stream()
                                        .filter(m -> m.getStatus() == ShipModelStatus.DRAFT)
                                        .findFirst());
    }

    public long count(UUID shipId) {
        return selectedModel(shipId)
                .map(
                        m ->
                                objects.countByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(
                                        m.getShipModelId(), ShipModelObjectType.FACILITY))
                .orElse(0L);
    }

    public List<ShipAreaResponse> list(UUID shipId) {
        return list(shipId, null);
    }

    public List<ShipAreaResponse> list(UUID shipId, UUID shipModelId) {
        if (shipModelId != null) {
            if (!models.existsByShipModelIdAndShip_ShipId(shipModelId, shipId)) {
                throw new ResourceNotFoundException("Ship model", shipModelId);
            }
            return areasForModel(shipId, shipModelId);
        }
        return selectedModel(shipId)
                .map(m -> areasForModel(shipId, m.getShipModelId()))
                .orElseGet(List::of);
    }

    private List<ShipAreaResponse> areasForModel(UUID shipId, UUID shipModelId) {
        return objects
                .findByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(
                        shipModelId, ShipModelObjectType.FACILITY)
                .stream()
                .filter(o -> shipId.equals(o.getDeck().getShip().getShipId()))
                .map(o -> new ShipAreaResponse(
                        shipId, o.getShipModelObjectId(), o.getDisplayName(),
                        kind(o.getMetadataJson()), o.getDeck().getDeckId(),
                        o.getDeck().getDeckName(), o.getDeck().getDeckNumber()))
                .sorted(Comparator.comparing(ShipAreaResponse::deckNumber)
                        .thenComparing(a -> Objects.toString(a.name(), "")))
                .toList();
    }

    private String kind(String metadata) {
        if (metadata == null) return null;
        try {
            return json.readTree(metadata).path("kind").asText(null);
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
