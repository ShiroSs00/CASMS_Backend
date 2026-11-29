package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class ShipDesignValidationTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private ObjectNode manifest() throws Exception {
        return (ObjectNode)mapper.readTree("""
                {"passengerCapacity":20,"decks":[{"id":"d1","number":1,"name":"Deck","elevationMetres":0}],
                "cabins":[{"id":"c1","deckId":"d1","cabinNumber":"101","cabinType":"SUITE","capacity":2,
                "isAccessible":true,"size":[1,2,3]}]}
                """);
    }
    private ObjectNode glb() throws Exception {
        return (ObjectNode)mapper.readTree("""
                {"nodes":[{"extras":{"modelId":"d1","entityType":"deck","deckNumber":1,"deckName":"Deck","elevation":0}},
                {"extras":{"modelId":"c1","entityType":"cabin","deckId":"d1","cabinNumber":"101","cabinType":"SUITE","capacity":2},
                "translation":[0,0,0]}]}
                """);
    }
    @Test
    void acceptsMatchingPhysicalDesign() throws Exception {
        assertDoesNotThrow(()->ShipModelImportService.validateProvisioningDesign(manifest(),glb()));
    }
    @ParameterizedTest
    @ValueSource(strings={"cabinType","capacity","isAccessible","size","deckId","cabinNumber"})
    void rejectsMissingCabinMetadataBeforeCreatingAType(String field) throws Exception {
        var manifest=manifest();
        ((ObjectNode)manifest.path("cabins").get(0)).remove(field);
        assertThrows(RuntimeException.class,()->ShipModelImportService.validateProvisioningDesign(manifest,glb()));
    }
    @Test
    void rejectsUnsupportedCabinTypeAndMismatchedGlb() throws Exception {
        var invalid=manifest();
        ((ObjectNode)invalid.path("cabins").get(0)).put("cabinType","UNSUPPORTED");
        assertEquals("SHIP_MODEL_IMPORT_REJECTED",assertThrows(BusinessException.class,
                ()->ShipModelImportService.validateProvisioningDesign(invalid,glb())).getCode());
        var glb=glb();
        ((ObjectNode)glb.path("nodes").get(1).path("extras")).put("capacity",3);
        assertEquals("SHIP_MODEL_IMPORT_REJECTED",assertThrows(BusinessException.class,
                ()->ShipModelImportService.validateProvisioningDesign(manifest(),glb)).getCode());
    }
    @Test
    void rejectsCabinCapacityAboveDesignCapacity() throws Exception {
        var invalid=manifest().put("passengerCapacity",1);
        assertEquals("SHIP_MODEL_IMPORT_REJECTED",assertThrows(BusinessException.class,
                ()->ShipModelImportService.validateProvisioningDesign(invalid,glb())).getCode());
    }
}
