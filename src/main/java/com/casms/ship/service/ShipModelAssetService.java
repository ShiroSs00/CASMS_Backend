package com.casms.ship.service;

import com.casms.ship.ShipDeckCount;

import com.casms.common.exception.ResourceNotFoundException;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.ship.dto.request.ShipCreateRequest;
import com.casms.ship.dto.request.ShipModelCabinMappingRequest;
import com.casms.ship.dto.request.ShipModelDeckMappingRequest;
import com.casms.ship.dto.response.PublicShipModelResponse;
import com.casms.ship.dto.response.ShipModelAssetResponse;
import com.casms.ship.dto.response.ShipModelAssetUploadResponse;
import com.casms.ship.dto.response.ShipDesignReference;
import com.casms.ship.dto.response.ShipModelManifestRegistrationResponse;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.Ship;
import com.casms.ship.entity.ShipModel;
import com.casms.ship.entity.ShipModelObject;
import com.casms.ship.enums.ShipModelObjectType;
import com.casms.ship.enums.ShipModelStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.ShipModelObjectRepository;
import com.casms.ship.repository.ShipModelRepository;
import com.casms.ship.repository.ShipRepository;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import com.casms.common.exception.BusinessException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.stream.StreamSupport;

@Service
@RequiredArgsConstructor
public class ShipModelAssetService {
    private final ShipRepository ships;
    private final ShipModelRepository models;
    private final ShipModelObjectRepository objects;
    private final DeckRepository decks;
    private final CabinRepository cabins;
    private final ShipModelAssetStore assets;
    private final BusinessCodeGenerator businessCodes;
    private final ShipModelPublicDisclosureService disclosure;
    @Autowired(required = false)
    private JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public JsonNode previewStoredBundle(String modelKey) {
        return bundlePreview(assets.manifest(modelKey, assets.latestVersion(modelKey)));
    }

    @Transactional(readOnly = true)
    public JsonNode previewStoredBundle(String modelKey, String assetVersion) {
        return bundlePreview(assets.manifest(modelKey, assetVersion));
    }

    @Transactional(readOnly = true)
    public AssetDownload storedAsset(String modelKey, String version, String name) {
        return new AssetDownload(modelKey, version, name, assets.asset(modelKey, version, name));
    }

    ShipDesignReference designReference(String modelKey, String assetVersion) {
        var metadata = ShipManufacturingMetadata.read(assets.manifest(modelKey, assetVersion));
        return new ShipDesignReference(modelKey, assetVersion, metadata.response());
    }

    private static JsonNode bundlePreview(JsonNode manifest) {
        var preview = manifestForClient(manifest);
        var issues = preview.putArray("shipTypeManufacturingIssues");
        ShipManufacturingMetadata.read(manifest).invalidFields().forEach(issues::add);
        return preview;
    }

    private static ObjectNode manifestForClient(JsonNode manifest) {
        var preview = (ObjectNode) manifest.deepCopy();
        preview.remove("revision");
        return preview;
    }

    @Transactional(readOnly = true)
    public List<ShipModelAssetStore.StoredBundle> listStoredBundles() {
        return assets.listBundles();
    }

    @Transactional
    public ShipModelAssetUploadResponse uploadBundle(
            String modelKey, MultipartFile bundle) {
        if (bundle == null || bundle.isEmpty() || bundle.getSize() > 2L * 1024 * 1024 * 1024) {
            throw bad("A non-empty ZIP up to 2 GiB is required");
        }
        try {
            String version = assets.storeImportZip(modelKey, bundle);
            assets.validateStoredGlbs(modelKey, version, assets.manifest(modelKey, version));
            var result = assets.bundleStats(modelKey, version);
            return new ShipModelAssetUploadResponse(modelKey, result.files(), result.bytes(), version);
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Model asset bundle could not be stored", ex);
        } catch (IOException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Cannot read the uploaded model ZIP", ex);
        }
    }

    @Transactional
    public UUID register(UUID shipId, String modelKey, String assetVersion) {
        if (!assets.bundleExists(modelKey, assetVersion)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Model asset bundle is not uploaded to the database");
        }
        JsonNode manifest = assets.manifest(modelKey, assetVersion);
        lockShip(shipId);
        if (models.existsByShipShipIdAndModelKeyAndAssetVersion(
                shipId, modelKey, assetVersion)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Model asset version is already registered on this ship");
        }

        Ship ship =
                ships.findById(shipId)
                        .orElseThrow(() -> new ResourceNotFoundException("Ship", shipId));
        requirePinnedDesign(ship, modelKey, assetVersion);
        if (ship.getShipType() == null) {
            syncShipFromManifest(ship, manifest, false);
        } else if (!Objects.equals(ship.getManifestModelId(), manifest.path("modelId").asText("").trim())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Model belongs to a different ship type design");
        }
        ShipModel model = new ShipModel();
        model.setShip(ship);
        configureBundle(model, modelKey, assetVersion, manifest);
        model.setStatus(ShipModelStatus.DRAFT);
        try {
            return models.save(model).getShipModelId();
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Model asset version is already registered on this ship",
                    ex);
        }
    }

    void updateImportedBundle(ShipModel model, String modelKey, String assetVersion) {
        requirePinnedDesign(model.getShip(), modelKey, assetVersion);
        JsonNode manifest = assets.manifest(modelKey, assetVersion);
        if (model.getShip().getShipType() == null) {
            syncShipFromManifest(model.getShip(), manifest, false);
        } else if (!Objects.equals(model.getShip().getManifestModelId(), manifest.path("modelId").asText("").trim())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Model belongs to a different ship type design");
        }
        configureBundle(model, modelKey, assetVersion, manifest);
    }

    private static void requirePinnedDesign(Ship ship, String modelKey, String version) {
        if (ship.getShipType() != null && (!Objects.equals(ship.getDesignModelKey(), modelKey)
                || !Objects.equals(ship.getDesignAssetVersion(), version))) {
            throw new BusinessException(HttpStatus.CONFLICT,
                    "SHIP_TYPE_DESIGN_LOCKED", "Không thể thay phiên bản thiết kế của tàu đã tạo.");
        }
    }

    private void configureBundle(ShipModel model, String modelKey, String assetVersion,
            JsonNode manifest) {
        model.setModelKey(modelKey);
        model.setAssetVersion(assetVersion);
        model.setShipManufacturerName(optionalManifestText(manifest, "shipManufacturerName"));
        model.setModelProvider(optionalManifestText(manifest, "modelProvider"));
        model.setAssetRevision(manifest.path("revision").asText());
        model.setVersion(modelKey + "@" + assetVersion);
        model.setFileUri(
                "database://model-assets/"
                        + modelKey
                        + "/"
                        + assetVersion
                        + "/manifest.json");
        model.setFileFormat("glb");
        model.setCoordinateSystem("GLTF");
        model.setCoordinateUnit("metre");
        model.setModelUnitsPerMeter(1.0);
    }

    @Transactional
    public ShipModelManifestRegistrationResponse createShipFromManifest(
            String modelKey, ShipCreateRequest supplements) {
        String assetVersion = assets.latestVersion(modelKey);
        JsonNode manifest = assets.manifest(modelKey, assetVersion);
        Ship ship = new Ship();
        ship.setShipCode(businessCodes.next("SH"));
        ship.setStatus(
                supplements == null || supplements.getStatus() == null
                        ? ShipStatus.DRAFT
                        : supplements.getStatus());
        if (supplements != null) {
            ship.setShipName(supplements.getShipName());
            ship.setTotalCapacity(supplements.getTotalCapacity());
            ship.setTotalDecks(supplements.getTotalDecks());
            ship.setLengthMeters(supplements.getLengthMeters());
            ship.setBeamMeters(supplements.getBeamMeters());
            ship.setCommissionDate(supplements.getCommissionDate());
            ship.setManufacturerName(supplements.getManufacturerName());
            ship.setOrigin(supplements.getOrigin());
            ship.setProductionYear(supplements.getProductionYear());
            ship.setEngineType(supplements.getEngineType());
        }
        syncShipFromManifest(ship, manifest, true);
        ship = ships.saveAndFlush(ship);
        UUID shipModelId =
                register(ship.getShipId(), modelKey, assetVersion);
        return new ShipModelManifestRegistrationResponse(ship.getShipId(), shipModelId, true);
    }

    private void syncShipFromManifest(
            Ship ship, JsonNode manifest, boolean requireCompleteMetadata) {
        String manifestModelId = manifest.path("modelId").asText("").trim();
        if (manifestModelId.isEmpty()) {
            if (requireCompleteMetadata)
                throw bad("Manifest modelId is required to provision a Ship");
            return;
        }
        if (ship.getManifestModelId() != null
                && !ship.getManifestModelId().equals(manifestModelId)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Ship is already linked to a different manifest identity");
        }

        if (requireCompleteMetadata && (ship.getShipName() == null || ship.getShipName().isBlank())) {
            if (manifest.hasNonNull("name") && !manifest.path("name").isTextual())
                throw bad("Manifest name must be text");
            ship.setShipName(manifest.path("name").asText("").trim());
        }
        int listedPassengerDecks = manifest.path("decks").size();
        Integer deckCount = manifestInt(manifest, "deckCount");
        if (manifest.hasNonNull("deckCount") && (deckCount == null || deckCount < 1))
            throw bad(ShipDeckCount.MESSAGE);
        Integer currentCount = ship.getTotalDecks();
        Integer passengerDeckCount = deckCount != null ? deckCount : currentCount;
        if (passengerDeckCount == null && listedPassengerDecks > 0)
            passengerDeckCount = listedPassengerDecks;
        if (passengerDeckCount == null || passengerDeckCount < 1
                || ((requireCompleteMetadata || !passengerDeckCount.equals(currentCount))
                        && !ShipDeckCount.isValid(passengerDeckCount)))
            throw bad(ShipDeckCount.MESSAGE);
        if (passengerDeckCount < listedPassengerDecks)
            throw bad("Passenger deck count is lower than the number of passenger decks in the manifest");
        Integer passengerCapacity = positiveManifestInt(manifest, "passengerCapacity");
        Double length = positiveManifestDouble(manifest, "length");
        Double beam = positiveManifestDouble(manifest, "beam");
        ship.setTotalDecks(passengerDeckCount);
        if (passengerCapacity != null) ship.setTotalCapacity(passengerCapacity);
        if (length != null) ship.setLengthMeters(length);
        if (beam != null) ship.setBeamMeters(beam);
        String commission = manifest.path("commissionDate").asText("").trim();
        if (!commission.isEmpty()) {
            try {
                ship.setCommissionDate(LocalDate.parse(commission));
            } catch (DateTimeParseException ex) {
                throw bad("Manifest commissionDate must be an ISO date");
            }
        }
        int maximumDeckNumber =
                manifest.path("decks").isArray()
                        ? StreamSupport.stream(
                                        manifest.path("decks").spliterator(), false)
                                .mapToInt(deck -> deck.path("number").asInt(0))
                                .max()
                                .orElse(0)
                        : 0;
        if (ship.getShipName() == null
                || ship.getShipName().isBlank()
                || ship.getShipName().trim().length() > 100)
            throw bad("Supply shipName when the model has no ship name (maximum 100 characters)");
        if (requireCompleteMetadata) ship.setShipName(ship.getShipName().trim());
        if (ship.getTotalCapacity() == null || ship.getTotalCapacity() < 1)
            throw bad("Supply a positive totalCapacity when the model has no passengerCapacity");
        if (ship.getLengthMeters() != null
                        && (!Double.isFinite(ship.getLengthMeters()) || ship.getLengthMeters() <= 0)
                || ship.getBeamMeters() != null
                        && (!Double.isFinite(ship.getBeamMeters()) || ship.getBeamMeters() <= 0))
            throw bad("Ship dimensions, when supplied, must be finite positive values");
        if (ship.getCommissionDate() != null
                && ship.getCommissionDate().isAfter(LocalDate.now()))
            throw bad("Commission date cannot be in the future");
        ship.setManifestModelId(manifestModelId);

        if (ship.getShipId() != null) {
            Long configuredCabinCapacity = cabins.sumCapacityByShipId(ship.getShipId());
            if (configuredCabinCapacity != null
                    && ship.getTotalCapacity() < configuredCabinCapacity) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Manifest passengerCapacity is lower than the configured cabin capacity");
            }
            long configuredDeckCount =
                    decks.countByShipShipIdAndServiceLevelFalse(ship.getShipId());
            if (ship.getTotalDecks() < configuredDeckCount) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Manifest deckCount is lower than the configured business deck count");
            }
            maximumDeckNumber =
                    Math.max(
                            maximumDeckNumber,
                            ship.getDeckNumberLimit() == null
                                    ? ship.getTotalDecks()
                                    : ship.getDeckNumberLimit());
        }
        ship.setDeckNumberLimit(maximumDeckNumber > 0 ? maximumDeckNumber : ship.getTotalDecks());
    }

    private static Integer positiveManifestInt(JsonNode manifest, String field) {
        if (!manifest.hasNonNull(field)) return null;
        Integer value = manifestInt(manifest, field);
        if (value == null || value < 1)
            throw bad("Manifest " + field + " must be a positive integer");
        return value;
    }

    private static Double positiveManifestDouble(JsonNode manifest, String field) {
        if (!manifest.hasNonNull(field)) return null;
        Double value = manifestDouble(manifest, field);
        if (value == null || value <= 0)
            throw bad("Manifest " + field + " must be a finite positive number");
        return value;
    }

    private static String optionalManifestText(JsonNode manifest, String field) {
        String value = manifest.path(field).asText("").trim();
        return value.isEmpty() ? null : value;
    }

    private static Integer manifestInt(JsonNode manifest, String field) {
        JsonNode value = manifest.path(field);
        return value.isIntegralNumber() && value.canConvertToInt() ? value.asInt() : null;
    }

    private static Double manifestDouble(JsonNode manifest, String field) {
        JsonNode value = manifest.path(field);
        if (!value.isNumber()) return null;
        double number = value.asDouble();
        return Double.isFinite(number) ? number : null;
    }

    @Transactional(readOnly = true)
    public ShipModelAssetResponse detail(UUID shipId, UUID modelId, String contextPath) {
        ShipModel model = model(shipId, modelId);
        JsonNode manifest = manifest(model);
        String base = contextPath + "/ships/" + shipId + "/models/" + modelId + "/assets/";
        List<ShipModelObject> mappings = objects.findByShipModelShipModelId(modelId);
        int mappedCabins =
                (int)
                        mappings.stream()
                                .filter(o -> o.getObjectType() == ShipModelObjectType.CABIN)
                                .count();
        int mappedDecks =
                (int)
                        mappings.stream()
                                .filter(o -> o.getObjectType() == ShipModelObjectType.DECK)
                                .count();
        List<Integer> deckNumbers =
                assets.decks(manifest).stream().map(d -> d.path("number").asInt()).toList();
        return new ShipModelAssetResponse(
                modelId,
                model.getModelKey(),
                apiStatus(model),
                base,
                base + "manifest.json",
                manifest.path("units").asText(),
                manifest.path("gltfAxes").path("up").asText(),
                manifest.path("cabins").size(),
                mappedCabins,
                deckNumbers.size(),
                mappedDecks,
                deckNumbers,
                model.getShipManufacturerName(),
                model.getModelProvider());
    }

    @Transactional(readOnly = true)
    public ShipModelAssetResponse active(UUID shipId, String contextPath) {
        ShipModel model =
                models
                        .findByShipShipIdAndModelKeyIsNotNullAndStatusOrderByCreatedAtDesc(
                                shipId, ShipModelStatus.READY)
                        .stream()
                        .findFirst()
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "No active model on this ship"));
        return detail(shipId, model.getShipModelId(), contextPath);
    }

    @Transactional(readOnly = true)
    public PublicShipModelResponse publicModel(UUID shipId) {
        ShipModel model = disclosure.requirePublic(shipId, null);
        JsonNode safe = disclosure.publicManifest(model);
        Set<String> publicCabins = new HashSet<>();
        safe.path("cabins").forEach(c -> {
            publicCabins.add(c.path("id").asText());
            publicCabins.add(c.path("nodeName").asText());
        });
        return new PublicShipModelResponse(shipId, model.getShipModelId(), safe,
                cabinMappings(shipId, model.getShipModelId()).stream()
                        .filter(mapping -> publicCabins.contains(mapping.modelId())).toList());
    }

    @Transactional(readOnly = true)
    public AssetDownload publicAsset(UUID shipId, UUID modelId, String name) {
        ShipModel model = disclosure.requirePublic(shipId, modelId);
        if (!disclosure.publicAssets(model).contains(name))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Model unavailable");
        return new AssetDownload(model.getModelKey(), model.getAssetVersion(), name,
                assets.asset(model.getModelKey(), model.getAssetVersion(), name));
    }

    /** Called on the streaming thread: do not trust the earlier response-header check. */
    @Transactional(readOnly = true)
    public void writePublicAsset(UUID shipId, UUID modelId, String name, OutputStream output) {
        AssetDownload current = publicAsset(shipId, modelId, name);
        assets.writeAsset(current.modelKey(), current.assetVersion(), current.name(), output);
    }

    @Transactional(readOnly = true)
    public List<ShipModelDeckMappingRequest> deckMappings(UUID shipId, UUID modelId) {
        ShipModel model = model(shipId, modelId);
        return objects.findByShipModelShipModelId(modelId).stream()
                .filter(o -> o.getObjectType() == ShipModelObjectType.DECK && o.getDeck() != null)
                .map(o -> new ShipModelDeckMappingRequest(o.getNodeKey(), o.getDeck().getDeckId()))
                .sorted((a, b) -> a.modelDeckId().compareTo(b.modelDeckId()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ShipModelCabinMappingRequest> cabinMappings(UUID shipId, UUID modelId) {
        model(shipId, modelId);
        return objects.findByShipModelShipModelId(modelId).stream()
                .filter(o -> o.getObjectType() == ShipModelObjectType.CABIN && o.getCabin() != null)
                .map(
                        o ->
                                new ShipModelCabinMappingRequest(
                                        o.getNodeKey(), o.getCabin().getCabinId()))
                .sorted((a, b) -> a.modelId().compareTo(b.modelId()))
                .toList();
    }

    @Transactional
    public void replaceDeckMappings(
            UUID shipId, UUID modelId, List<ShipModelDeckMappingRequest> requests) {
        lockShip(shipId);
        ShipModel model = editableModel(shipId, modelId);
        JsonNode manifest = manifest(model);
        Map<String, Integer> modelDeckNumbers = new HashMap<>();
        for (JsonNode deck : assets.decks(manifest))
            modelDeckNumbers.put(deck.path("id").asText(), deck.path("number").asInt());

        Set<String> seenModelDecks = new HashSet<>();
        Set<UUID> seenDatabaseDecks = new HashSet<>();
        Map<String, Deck> resolved = new HashMap<>();
        for (ShipModelDeckMappingRequest request : requests) {
            Integer expectedNumber = modelDeckNumbers.get(request.modelDeckId());
            if (expectedNumber == null
                    || !seenModelDecks.add(request.modelDeckId())
                    || !seenDatabaseDecks.add(request.deckId())) {
                throw bad("Unknown or duplicate model/deck mapping");
            }
            Deck deck =
                    decks.findById(request.deckId()).orElseThrow(() -> bad("Deck does not exist"));
            if (!deck.getShip().getShipId().equals(shipId)
                    || !Objects.equals(deck.getDeckNumber(), expectedNumber)) {
                throw bad("Deck must belong to this ship and match the model deck number");
            }
            resolved.put(request.modelDeckId(), deck);
        }

        Map<UUID, Integer> proposedNumberByDatabaseDeck = new HashMap<>();
        resolved.values()
                .forEach(
                        deck ->
                                proposedNumberByDatabaseDeck.put(
                                        deck.getDeckId(), deck.getDeckNumber()));
        for (ShipModelObject cabinMapping : cabinMappingObjects(modelId)) {
            int expected = assets.cabinDeckNumber(manifest, cabinMapping.getNodeKey());
            Deck mapped =
                    resolved.values().stream()
                            .filter(
                                    d ->
                                            d.getDeckId()
                                                    .equals(
                                                            cabinMapping
                                                                    .getCabin()
                                                                    .getDeck()
                                                                    .getDeckId()))
                            .findFirst()
                            .orElse(null);
            if (mapped == null
                    || !Objects.equals(
                            proposedNumberByDatabaseDeck.get(mapped.getDeckId()), expected)) {
                throw bad(
                        "Existing cabin mappings would be invalidated; replace or clear them"
                            + " first");
            }
        }

        List<ShipModelObject> old = deckMappingObjects(modelId);
        objects.deleteAll(old);
        objects.flush();
        List<ShipModelObject> saved = new ArrayList<>();
        for (var entry : resolved.entrySet())
            saved.add(
                    mapping(
                            model,
                            entry.getKey(),
                            ShipModelObjectType.DECK,
                            entry.getValue(),
                            null));
        objects.saveAll(saved);
    }

    @Transactional
    public void replaceCabinMappings(
            UUID shipId, UUID modelId, List<ShipModelCabinMappingRequest> requests) {
        lockShip(shipId);
        ShipModel model = editableModel(shipId, modelId);
        JsonNode manifest = manifest(model);
        Set<String> modelCabins = assets.cabinIds(manifest);
        Set<String> seenModelCabins = new HashSet<>();
        Set<UUID> seenDatabaseCabins = new HashSet<>();
        Map<Integer, UUID> mappedDecks = new HashMap<>();
        for (ShipModelObject deckMapping : deckMappingObjects(modelId)) {
            mappedDecks.put(
                    deckMapping.getDeck().getDeckNumber(), deckMapping.getDeck().getDeckId());
        }

        Map<String, Cabin> resolved = new HashMap<>();
        for (ShipModelCabinMappingRequest request : requests) {
            if (!modelCabins.contains(request.modelId())
                    || !seenModelCabins.add(request.modelId())
                    || !seenDatabaseCabins.add(request.cabinId()))
                throw bad("Unknown or duplicate model/cabin mapping");
            Cabin cabin =
                    cabins.findById(request.cabinId())
                            .orElseThrow(() -> bad("Cabin does not exist"));
            int expectedDeck = assets.cabinDeckNumber(manifest, request.modelId());
            UUID mappedDeckId = mappedDecks.get(expectedDeck);
            if (!cabin.getShip().getShipId().equals(shipId)
                    || !Objects.equals(cabin.getDeck().getDeckNumber(), expectedDeck)
                    || !Objects.equals(cabin.getDeck().getDeckId(), mappedDeckId)) {
                throw bad("Cabin must belong to this ship and the mapped model deck");
            }
            resolved.put(request.modelId(), cabin);
        }

        objects.deleteAll(cabinMappingObjects(modelId));
        objects.flush();
        List<ShipModelObject> saved = new ArrayList<>();
        for (var entry : resolved.entrySet()) {
            saved.add(
                    mapping(
                            model,
                            entry.getKey(),
                            ShipModelObjectType.CABIN,
                            entry.getValue().getDeck(),
                            entry.getValue()));
        }
        objects.saveAll(saved);
    }

    @Transactional
    public void activate(UUID shipId, UUID modelId) {
        lockShip(shipId);
        ShipModel model = model(shipId, modelId);
        JsonNode manifest = manifest(model);
        validatePersistedMappings(shipId, model, manifest);

        for (ShipModel other :
                models.findByShipShipIdAndModelKeyIsNotNullAndStatusOrderByCreatedAtDesc(
                        shipId, ShipModelStatus.READY)) {
            if (!other.getShipModelId().equals(modelId)) {
                if (models.countActiveCruiseReferences(other.getShipModelId()) > 0) {
                    throw new BusinessException(
                            HttpStatus.CONFLICT,
                            "SHIP_MODEL_REFERENCED_BY_ACTIVE_CRUISES",
                            "Không thể tự động lưu trữ mô hình tàu hiện hành vì đang được tham chiếu bởi hoạt động hoặc yêu cầu nhân sự của chuyến khởi hành đang hoạt động.");
                }
                other.setStatus(ShipModelStatus.ARCHIVED);
                models.save(other);
            }
        }
        model.setStatus(ShipModelStatus.READY);
        models.save(model);
    }

    @Transactional
    public void reopenDraft(UUID shipId, UUID modelId, UUID actorId) {
        lockShip(shipId);
        ShipModel model = model(shipId, modelId);
        if (model.getStatus() != ShipModelStatus.READY) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "SHIP_MODEL_NOT_READY",
                    "Chỉ có thể mở lại bản nháp từ mô hình đang ở trạng thái Sẵn sàng.");
        }
        if (models.countActiveCruiseReferences(modelId) > 0) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "SHIP_MODEL_REFERENCED_BY_ACTIVE_CRUISES",
                    "Không thể mở lại bản nháp vì mô hình tàu đang được tham chiếu bởi hoạt động hoặc yêu cầu nhân sự của chuyến khởi hành đang hoạt động.");
        }
        boolean hasOtherDraft = models.findByShipShipIdAndModelKeyIsNotNullAndStatusOrderByCreatedAtDesc(
                        shipId, ShipModelStatus.DRAFT).stream()
                .anyMatch(other -> !other.getShipModelId().equals(modelId));
        if (hasOtherDraft) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "SHIP_MODEL_DRAFT_EXISTS",
                    "Tàu đang có một phiên bản mô hình nháp khác. Hãy hoàn tất hoặc xử lý bản nháp hiện có trước khi mở lại.");
        }
        model.setStatus(ShipModelStatus.DRAFT);
        models.save(model);
        if (jdbc != null) {
            String detail = "shipId=" + shipId + "|shipModelId=" + modelId + "|before=READY|after=DRAFT";
            jdbc.update("""
                    INSERT INTO audit_log (audit_id, actor_user_id, action, entity_type, entity_id, result, detail, occurred_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), actorId, "SHIP_MODEL_REOPENED_FOR_CLASSIFICATION", "ShipModel", modelId,
                    "SUCCESS", detail, Timestamp.from(Instant.now()));
        }
    }

    public record AssetDownload(String modelKey, String assetVersion, String name,
            ShipModelAssetStore.AssetMetadata metadata) {}

    @Transactional(readOnly = true)
    public AssetDownload asset(UUID shipId, UUID modelId, String assetName) {
        ShipModel model = model(shipId, modelId);
        return new AssetDownload(model.getModelKey(), model.getAssetVersion(), assetName,
                assets.asset(model.getModelKey(), model.getAssetVersion(), assetName));
    }

    @Transactional(readOnly = true)
    public void writeAsset(AssetDownload download, OutputStream output) {
        assets.writeAsset(download.modelKey(), download.assetVersion(), download.name(), output);
    }

    private void validatePersistedMappings(UUID shipId, ShipModel model, JsonNode manifest) {
        for (ShipModelObject deckMapping : deckMappingObjects(model.getShipModelId())) {
            JsonNode modelDeck =
                    assets.decks(manifest).stream()
                            .filter(
                                    deck ->
                                            deck.path("id")
                                                    .asText()
                                                    .equals(deckMapping.getNodeKey()))
                            .findFirst()
                            .orElseThrow(() -> bad("Unknown model deck mapping"));
            Deck actual = deckMapping.getDeck();
            if (!actual.getShip().getShipId().equals(shipId)
                    || actual.getDeckNumber() != modelDeck.path("number").asInt()) {
                throw bad("A deck mapping no longer matches the model");
            }
        }
        Map<Integer, UUID> mappedDecks = new HashMap<>();
        for (ShipModelObject deckMapping : deckMappingObjects(model.getShipModelId())) {
            mappedDecks.put(
                    deckMapping.getDeck().getDeckNumber(), deckMapping.getDeck().getDeckId());
        }
        for (ShipModelObject cabinMapping : cabinMappingObjects(model.getShipModelId())) {
            Cabin cabin = cabinMapping.getCabin();
            int expected = assets.cabinDeckNumber(manifest, cabinMapping.getNodeKey());
            if (!cabin.getShip().getShipId().equals(shipId)
                    || cabin.getDeck().getDeckNumber() != expected
                    || !Objects.equals(mappedDecks.get(expected), cabin.getDeck().getDeckId())) {
                throw bad("A cabin mapping no longer matches its ship or deck");
            }
        }
    }

    private ShipModelObject mapping(
            ShipModel model, String nodeId, ShipModelObjectType type, Deck deck, Cabin cabin) {
        ShipModelObject object = new ShipModelObject();
        object.setShipModel(model);
        object.setNodeKey(nodeId);
        object.setDisplayName(nodeId);
        object.setObjectType(type);
        object.setDeck(deck);
        object.setCabin(cabin);
        object.setScaleX(1.0);
        object.setScaleY(1.0);
        object.setScaleZ(1.0);
        return object;
    }

    private List<ShipModelObject> deckMappingObjects(UUID modelId) {
        return objects.findByShipModelShipModelId(modelId).stream()
                .filter(o -> o.getObjectType() == ShipModelObjectType.DECK && o.getDeck() != null)
                .toList();
    }

    private List<ShipModelObject> cabinMappingObjects(UUID modelId) {
        return objects.findByShipModelShipModelId(modelId).stream()
                .filter(o -> o.getObjectType() == ShipModelObjectType.CABIN && o.getCabin() != null)
                .toList();
    }

    private ShipModel editableModel(UUID shipId, UUID modelId) {
        ShipModel model = model(shipId, modelId);
        if (model.getStatus() == ShipModelStatus.READY
                || model.getStatus() == ShipModelStatus.ARCHIVED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Mappings can only be edited on a DRAFT model");
        }
        return model;
    }

    private ShipModel model(UUID shipId, UUID modelId) {
        ShipModel model =
                models.findById(modelId)
                        .filter(
                                m ->
                                        m.getShip().getShipId().equals(shipId)
                                                && m.getModelKey() != null)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "Model not found on this ship"));
        manifest(model);
        return model;
    }

    private JsonNode manifest(ShipModel model) {
        JsonNode manifest = assets.manifest(model.getModelKey(), model.getAssetVersion());
        if (!Objects.equals(model.getAssetRevision(), manifest.path("revision").asText())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Stored model metadata changed; import again by model code");
        }
        return manifest;
    }

    private void lockShip(UUID shipId) {
        ships.findById(shipId).orElseThrow(() -> new ResourceNotFoundException("Ship", shipId));
        models.lockShip(shipId).orElseThrow(() -> new ResourceNotFoundException("Ship", shipId));
    }

    private static String apiStatus(ShipModel model) {
        return model.getStatus() == ShipModelStatus.READY ? "ACTIVE" : model.getStatus().name();
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
