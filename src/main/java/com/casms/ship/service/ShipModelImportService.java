package com.casms.ship.service;

import com.casms.common.exception.ResourceNotFoundException;
import com.casms.ship.dto.response.ModelImportIssueResponse;
import com.casms.ship.dto.response.ModelImportJobResponse;
import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.repository.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import com.casms.common.exception.BusinessException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
public class ShipModelImportService {
    private final ShipRepository ships;
    private final ShipModelRepository models;
    private final ShipModelAssetStore assets;
    private final DeckRepository decks;
    private final CabinRepository cabins;
    private final ShipModelObjectRepository objects;
    private final ModelImportJobRepository jobs;
    private final ModelImportIssueRepository issues;
    private final ObjectMapper mapper;
    private final ModelImportJobLifecycle jobLifecycle;
    private final PlatformTransactionManager transactionManager;
    private final ShipModelAssetService assetService;
    private final ShipModelPublicDisclosureService disclosure;

    @Transactional
    public ModelImportJobResponse importByCode(UUID shipId, String modelKey,
            MultipartFile bundle,
            Authentication authentication) {
        if (bundle == null || bundle.isEmpty() || bundle.getSize() > 2L * 1024 * 1024 * 1024)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A non-empty ZIP up to 2 GiB is required");
        return upsertByCode(shipId, modelKey, authentication, () -> {
            try {
                return assets.storeImportZip(modelKey, bundle);
            } catch (IOException ex) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Cannot read the uploaded model ZIP", ex);
            }
        });
    }

    @Transactional
    public ModelImportJobResponse importStoredByCode(UUID shipId, String modelKey,
            Authentication authentication) {
        return upsertByCode(shipId, modelKey, authentication, () -> assets.latestVersion(modelKey));
    }

    private ModelImportJobResponse upsertByCode(UUID shipId, String modelKey,
            Authentication authentication,
            Supplier<String> resolveVersion) {
        models.lockShip(shipId).orElseThrow(() -> new ResourceNotFoundException("Ship", shipId));
        List<ShipModel> matches = models.findByShipShipIdOrderByCreatedAtDesc(shipId).stream()
                .filter(model -> modelKey.equals(model.getModelKey())).toList();
        ShipModel existing = matches.stream().filter(model -> model.getStatus() == ShipModelStatus.READY)
                .findFirst().orElseGet(() -> matches.stream()
                        .filter(model -> model.getStatus() == ShipModelStatus.DRAFT).findFirst().orElse(null));
        if (existing == null && !matches.isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No editable model with this code");
        if (existing == null) requireAuthority(authentication, "SHIP_MODEL_CREATE");
        else {
            requireAuthority(authentication, "SHIP_MODEL_UPDATE");
            if (existing.getStatus() == ShipModelStatus.READY)
                requireAuthority(authentication, "SHIP_MODEL_PUBLISH");
        }
        String version = resolveVersion.get();
        ShipModel model;
        if (existing == null) {
            UUID id = assetService.register(shipId, modelKey, version);
            model = model(shipId, id);
        } else {
            model = models.lockModelForShip(shipId, existing.getShipModelId())
                    .orElseThrow(() -> new ResourceNotFoundException("Ship model", existing.getShipModelId()));
            UUID actor = authentication != null && authentication.getPrincipal() instanceof com.casms.security.principal.CasmsPrincipal principal
                    ? principal.getUserId() : null;
            disclosure.invalidateImport(model, version, assets.manifest(modelKey, version).path("revision").asText(), actor);
            assetService.updateImportedBundle(model, modelKey, version);
        }

        return importRegisteredModel(shipId, model, authentication == null ? null : authentication.getName());
    }

    @Transactional
    public void importForProvisioning(UUID shipId, UUID modelId, String actor) {
        importRegisteredModel(shipId, model(shipId, modelId), actor);
    }

    private ModelImportJobResponse importRegisteredModel(UUID shipId, ShipModel model, String actor) {
        ModelImportJob job = new ModelImportJob();
        job.setShipModel(model);
        job.setRequestedBy(actor);
        job.setStatus(ModelImportStatus.RUNNING);
        jobs.saveAndFlush(job);
        ModelImportJobResponse result = importModelTransaction(shipId, model.getShipModelId(),
                job.getModelImportJobId(), true);
        if (result.objectsFailed() > 0) {
            var errors = issues.findByJobModelImportJobIdOrderByCreatedAt(job.getModelImportJobId())
                    .stream().limit(20)
                    .map(issue -> new ModelImportIssueResponse(issue.getModelImportIssueId(),
                            issue.getObjectIdentifier(), issue.getObjectType(), issue.getErrorCode(),
                            issue.getMessage(), issue.getCreatedAt())).toList();
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "SHIP_MODEL_IMPORT_REJECTED", "Import contains invalid objects", Map.of("issues", errors));
        }
        return result;
    }

    private static void requireAuthority(Authentication authentication,
            String authority) {
        if (authentication == null || authentication.getAuthorities().stream()
                .noneMatch(granted -> authority.equals(granted.getAuthority())))
            throw new AccessDeniedException("Missing required authority: " + authority);
    }

    /**
     * Imports the metadata manifest atomically for each valid object; absent objects are retained.
     */
    public ModelImportJobResponse importModel(UUID shipId, UUID modelId, String requestedBy) {
        ModelImportJob job = jobLifecycle.start(shipId, modelId, requestedBy);
        try {
            TransactionTemplate transaction = new TransactionTemplate(transactionManager);
            return transaction.execute(
                    status -> importModelTransaction(shipId, modelId, job.getModelImportJobId(), false));
        } catch (RuntimeException failure) {
            try {
                jobLifecycle.fail(job.getModelImportJobId(), failure);
            } catch (RuntimeException trackingFailure) {
                failure.addSuppressed(trackingFailure);
            }
            throw failure;
        }
    }

    private ModelImportJobResponse importModelTransaction(UUID shipId, UUID modelId, UUID jobId,
            boolean importByCode) {
        models.lockShip(shipId).orElseThrow(() -> new ResourceNotFoundException("Ship", shipId));
        ShipModel model = model(shipId, modelId);
        if (model.getStatus() != ShipModelStatus.DRAFT
                && !(importByCode && model.getStatus() == ShipModelStatus.READY)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Model structure can only be imported while the model is DRAFT");
        }
        JsonNode manifest = assets.manifest(model.getModelKey(), model.getAssetVersion());
        if (!Objects.equals(model.getAssetRevision(), manifest.path("revision").asText())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Stored model metadata changed; import again by model code");
        }
        String glbPath = manifest.path("assets").path("full").asText();
        JsonNode glb = assets.glbDocument(model.getModelKey(), model.getAssetVersion(), glbPath);
        Map<String, JsonNode> glbNodes = indexAndValidateNodes(manifest, glb);
        validateManifestBusinessIdentities(manifest);
        Map<String, JsonNode> areaSources = new LinkedHashMap<>();
        Map<String, Integer> areaNodes = new LinkedHashMap<>();
        Set<String> businessServiceIds = new HashSet<>();
        for (int i = 0; i < glb.path("nodes").size(); i++) {
            JsonNode node = glb.path("nodes").get(i);
            String id = node.path("extras").path("modelId").asText("");
            if ("service".equals(node.path("extras").path("entityType").asText()))
                businessServiceIds.add(id);
            if (!"area".equals(node.path("extras").path("entityType").asText())) continue;
            if (id.isBlank()
                    || id.length() > 200
                    || glbNodes.containsKey(id)
                    || areaNodes.putIfAbsent(id, i) != null)
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Physical area node has a missing, duplicate or conflicting identity");
        }
        if (manifest.has("areas") && !manifest.path("areas").isArray())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Manifest areas must be an array");
        for (JsonNode area : manifest.path("areas")) {
            String id = area.path("id").asText("");
            // Only physical `area` nodes are imported; business `service` nodes remain ignored.
            if (!areaNodes.containsKey(id)) {
                if (!id.isBlank() && businessServiceIds.contains(id)) continue;
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Manifest physical area has no matching GLB area node: " + id);
            }
            if (areaSources.putIfAbsent(id, area) != null)
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Duplicate physical area in manifest");
        }
        if (!areaNodes.keySet().equals(areaSources.keySet()))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Physical GLB areas require corresponding manifest metadata");
        ModelAreaGeometry areaGeometry;
        try {
            areaGeometry = areaSources.isEmpty() ? null : new ModelAreaGeometry(glb);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }

        ModelImportJob job =
                jobs.findById(jobId)
                        .orElseThrow(() -> new IllegalStateException("Import job disappeared"));
        int total =
                manifest.path("decks").size()
                        + manifest.path("serviceDecks").size()
                        + manifest.path("cabins").size()
                        + areaSources.size();
        job.setTotalObjects(total);

        Ship ship = model.getShip();
        Set<String> deckIds = new HashSet<>();
        Map<String, Deck> resolvedDecks = new HashMap<>();
        for (JsonNode source : manifest.path("decks")) {
            String id = source.path("id").asText("");
            try {
                if (id.isBlank() || !deckIds.add(id))
                    throw new ObjectImportException(
                            "INVALID_DECK_ID", "Deck identifier is missing or duplicated");
                JsonNode glbNode = glbNodes.get(id);
                JsonNode nodeExtras = glbNode.path("extras");
                int number = requiredInt(nodeExtras, "deckNumber");
                String name = requiredText(nodeExtras, "deckName");
                double elevation = requiredDouble(nodeExtras, "elevation");
                if (!source.path("elevationMetres").isNumber()
                        || number != source.path("number").asInt()
                        || !name.equals(source.path("name").asText())
                        || Math.abs(elevation - source.path("elevationMetres").asDouble()) > 0.01) {
                    throw new ObjectImportException(
                            "MANIFEST_GLB_MISMATCH",
                            "Deck metadata differs between the GLB and manifest");
                }
                int deckNumberLimit =
                        ship.getDeckNumberLimit() == null
                                ? ship.getTotalDecks()
                                : ship.getDeckNumberLimit();
                if (number < 1 || number > deckNumberLimit)
                    throw new ObjectImportException(
                            "INVALID_DECK_NUMBER",
                            "Deck number is outside this ship's configured deck range");
                Deck deck =
                        decks.findByShipShipIdAndDeckNumber(shipId, number).orElseGet(Deck::new);
                if (deck.getDeckId() == null) {
                    deck.setShip(ship);
                    deck.setDeckNumber(number);
                    deck.setDeckName(name);
                    deck.setPriceMultiplier(BigDecimal.ONE);
                }
                // Deck number is the stable business identity; the display name and
                // model elevation are model-managed and may change between versions.
                deck.setDeckName(name);
                deck.setModelPositionY(elevation);
                deck.setModelMetadataJson(json(source));
                deck = decks.save(deck);
                resolvedDecks.put(id, deck);
                saveMapping(
                        model,
                        id,
                        name,
                        ShipModelObjectType.DECK,
                        deck,
                        null,
                        source,
                        0.0,
                        elevation,
                        0.0,
                        null,
                        null,
                        null);
                job.setDecksImported(job.getDecksImported() + 1);
                job.setObjectsSucceeded(job.getObjectsSucceeded() + 1);
            } catch (ObjectImportException ex) {
                recordIssue(job, id, "DECK", ex.code, ex.getMessage());
            }
        }

        // Persist technical levels as physical Deck rows; catalogue services remain independent.
        for (JsonNode source : manifest.path("serviceDecks")) {
            String id = source.path("id").asText("");
            try {
                if (id.isBlank() || !deckIds.add(id))
                    throw new ObjectImportException(
                            "INVALID_DECK_ID", "Service deck identifier is missing or duplicated");
                int number = requiredInt(source, "number");
                String name = requiredText(source, "name");
                double elevation = requiredDouble(source, "elevationMetres");
                JsonNode extras = glbNodes.get(id).path("extras");
                if (number > 0)
                    throw new ObjectImportException(
                            "INVALID_DECK_NUMBER",
                            "Service levels must have non-positive deck numbers");
                if (number != requiredInt(extras, "deckNumber")
                        || !name.equals(requiredText(extras, "deckName"))
                        || Math.abs(elevation - requiredDouble(extras, "elevation")) > 0.01) {
                    throw new ObjectImportException(
                            "MANIFEST_GLB_MISMATCH",
                            "Service deck metadata differs between the GLB and manifest");
                }
                Deck deck =
                        decks.findByShipShipIdAndDeckNumber(shipId, number).orElseGet(Deck::new);
                if (deck.getDeckId() == null) {
                    deck.setShip(ship);
                    deck.setDeckNumber(number);
                    deck.setServiceLevel(true);
                    deck.setPriceMultiplier(BigDecimal.ONE);
                } else if (!deck.isServiceLevel()) {
                    throw new ObjectImportException(
                            "DECK_TYPE_CONFLICT",
                            "An existing deck has a different level classification");
                }
                deck.setDeckName(name);
                deck.setModelPositionY(elevation);
                deck.setModelMetadataJson(json(source));
                deck = decks.save(deck);
                resolvedDecks.put(id, deck);
                saveMapping(
                        model,
                        id,
                        name,
                        ShipModelObjectType.DECK,
                        deck,
                        null,
                        source,
                        0.0,
                        elevation,
                        0.0,
                        null,
                        null,
                        null);
                job.setDecksImported(job.getDecksImported() + 1);
                job.setObjectsSucceeded(job.getObjectsSucceeded() + 1);
            } catch (ObjectImportException ex) {
                recordIssue(job, id, "DECK", ex.code, ex.getMessage());
            }
        }

        Set<String> cabinIds = new HashSet<>();
        for (JsonNode source : manifest.path("cabins")) {
            String id = source.path("id").asText("");
            try {
                if (id.isBlank() || !cabinIds.add(id))
                    throw new ObjectImportException(
                            "INVALID_CABIN_ID", "Cabin identifier is missing or duplicated");
                String cabinNumber = requiredText(source, "cabinNumber");
                String sourceDeckId = requiredText(source, "deckId");
                JsonNode glbNode = glbNodes.get(id);
                JsonNode nodeExtras = glbNode.path("extras");
                if (!sourceDeckId.equals(nodeExtras.path("deckId").asText())
                        || !cabinNumber.equals(nodeExtras.path("cabinNumber").asText())
                        || !source.path("cabinType")
                                .asText()
                                .equals(nodeExtras.path("cabinType").asText())
                        || source.path("capacity").asInt(-1)
                                != nodeExtras.path("capacity").asInt(-1)) {
                    throw new ObjectImportException(
                            "MANIFEST_GLB_MISMATCH",
                            "Cabin metadata differs between the GLB and manifest");
                }
                Deck deck = resolvedDecks.get(sourceDeckId);
                if (deck == null)
                    throw new ObjectImportException(
                            "UNKNOWN_DECK", "Cabin refers to a deck that was not imported");
                CabinType type;
                try {
                    type = CabinType.valueOf(requiredText(source, "cabinType"));
                } catch (IllegalArgumentException ex) {
                    throw new ObjectImportException(
                            "INVALID_CABIN_TYPE",
                            "Cabin type is missing or is not supported by CASMS");
                }
                int capacity = requiredInt(source, "capacity");
                if (capacity < 1)
                    throw new ObjectImportException(
                            "INVALID_CAPACITY", "Cabin capacity must be greater than zero");
                if (!source.path("isAccessible").isBoolean()) {
                    throw new ObjectImportException(
                            "MISSING_ACCESSIBILITY",
                            "Cabin accessibility metadata is missing or invalid");
                }
                double[] position = vector(glbNode.path("translation"), "translation", 3);
                double[] size = vector(source.path("size"), "size", 3);
                Cabin cabin =
                        cabins.findByShipShipIdAndCabinNumber(shipId, cabinNumber)
                                .orElseGet(Cabin::new);
                if (cabin.getCabinId() == null) {
                    cabin.setShip(ship);
                    cabin.setDeck(deck);
                    cabin.setCabinNumber(cabinNumber);
                    cabin.setStatus(
                            CabinStatus.AVAILABLE); // Existing CabinService creation default.
                    cabin.setCapacity(capacity);
                    cabin.setIsAccessible(source.path("isAccessible").asBoolean(false));
                } else if (!Objects.equals(cabin.getDeck().getDeckId(), deck.getDeckId())) {
                    throw new ObjectImportException(
                            "CABIN_DECK_CONFLICT",
                            "An existing cabin number is assigned to another deck");
                }
                // Cabin type and 3D geometry are model-managed (CabinService rejects
                // edits to those fields). Capacity/accessibility remain business-owned
                // for existing cabins and are initialized from the manifest only on create.
                cabin.setCabinType(type);
                cabin.setModelPositionX(position[0]);
                cabin.setModelPositionY(position[1]);
                cabin.setModelPositionZ(position[2]);
                cabin.setModelWidth(size[0]);
                cabin.setModelHeight(size[1]);
                cabin.setModelDepth(size[2]);
                JsonNode area = source.path("areaSquareMetres");
                if (area.isNumber()) cabin.setAreaSquareMeters(area.decimalValue());
                JsonNode balcony = source.path("balconySquareMetres");
                if (balcony.isNumber()) {
                    cabin.setBalconyAreaSquareMeters(balcony.decimalValue());
                    cabin.setHasBalcony(balcony.decimalValue().compareTo(BigDecimal.ZERO) > 0);
                }
                cabin = cabins.save(cabin);
                saveMapping(
                        model,
                        id,
                        cabinNumber,
                        ShipModelObjectType.CABIN,
                        deck,
                        cabin,
                        source,
                        position[0],
                        position[1],
                        position[2],
                        size[0],
                        size[1],
                        size[2]);
                job.setCabinsImported(job.getCabinsImported() + 1);
                job.setObjectsSucceeded(job.getObjectsSucceeded() + 1);
            } catch (ObjectImportException ex) {
                recordIssue(job, id, "CABIN", ex.code, ex.getMessage());
            }
        }

        for (var entry : areaSources.entrySet()) {
            String id = entry.getKey();
            JsonNode source = entry.getValue();
            try {
                String name = requiredText(source, "name");
                String kind = requiredText(source, "kind");
                if (name.length() > 200)
                    throw new ObjectImportException(
                            "INVALID_AREA_NAME", "Area name exceeds 200 characters");
                Deck deck = resolvedDecks.get(requiredText(source, "deckId"));
                if (deck == null)
                    throw new ObjectImportException(
                            "UNKNOWN_DECK", "Area refers to a deck that was not imported");
                int index = areaNodes.get(id);
                JsonNode node = glb.path("nodes").get(index), extras = node.path("extras");
                if (!name.equals(extras.path("areaName").asText())
                        || !kind.equals(extras.path("areaKind").asText())
                        || requiredInt(extras, "deckNumber") != deck.getDeckNumber()
                        || (source.has("deckNumber")
                                && requiredInt(source, "deckNumber") != deck.getDeckNumber()))
                    throw new ObjectImportException(
                            "MANIFEST_GLB_MISMATCH",
                            "Area name, kind or deck differs between manifest and GLB");
                double[] size = vector(source.path("size"), "area_size", 3);
                for (double dimension : size)
                    if (dimension <= 0)
                        throw new ObjectImportException(
                                "INVALID_AREA_SIZE", "Area dimensions must be positive");
                double[] world = areaGeometry.world(index);
                double[] scale = ModelAreaGeometry.scale(world),
                        rotation = ModelAreaGeometry.rotation(world, scale);
                var metadata = (ObjectNode) source.deepCopy();
                metadata.set("gltfNode", node);
                metadata.set("worldMatrix", mapper.valueToTree(world));
                metadata.put("sourceNodeIndex", index);
                ShipModelObject object =
                        saveMapping(
                                model,
                                id,
                                name,
                                ShipModelObjectType.FACILITY,
                                deck,
                                null,
                                metadata,
                                world[12],
                                world[13],
                                world[14],
                                size[0],
                                size[1],
                                size[2]);
                object.setScaleX(scale[0]);
                object.setScaleY(scale[1]);
                object.setScaleZ(scale[2]);
                object.setRotationX(rotation == null ? null : rotation[0]);
                object.setRotationY(rotation == null ? null : rotation[1]);
                object.setRotationZ(rotation == null ? null : rotation[2]);
                job.setObjectsSucceeded(job.getObjectsSucceeded() + 1);
            } catch (ObjectImportException ex) {
                recordIssue(job, id, "FACILITY", ex.code, ex.getMessage());
            } catch (IllegalArgumentException ex) {
                recordIssue(job, id, "FACILITY", "INVALID_AREA_TRANSFORM", ex.getMessage());
            }
        }

        job.setFinishedAt(Instant.now());
        job.setStatus(
                job.getObjectsFailed() == 0
                        ? ModelImportStatus.SUCCEEDED
                        : job.getObjectsSucceeded() == 0
                                ? ModelImportStatus.FAILED
                                : ModelImportStatus.PARTIAL);
        if (job.getObjectsFailed() > 0)
            job.setErrorMessage("One or more model objects could not be imported; see job issues");
        return response(jobs.save(job));
    }

    @Transactional(readOnly = true)
    public ModelImportJobResponse job(UUID shipId, UUID jobId) {
        ModelImportJob job =
                jobs.findById(jobId)
                        .filter(j -> j.getShipModel().getShip().getShipId().equals(shipId))
                        .orElseThrow(
                                () -> new ResourceNotFoundException("Model import job", jobId));
        return response(job);
    }

    @Transactional(readOnly = true)
    public List<ModelImportIssueResponse> issues(UUID shipId, UUID jobId) {
        job(shipId, jobId);
        return issues.findByJobModelImportJobIdOrderByCreatedAt(jobId).stream()
                .map(
                        i ->
                                new ModelImportIssueResponse(
                                        i.getModelImportIssueId(),
                                        i.getObjectIdentifier(),
                                        i.getObjectType(),
                                        i.getErrorCode(),
                                        i.getMessage(),
                                        i.getCreatedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ModelImportJobResponse> history(UUID shipId, UUID modelId) {
        model(shipId, modelId);
        return jobs.findByShipModelShipModelIdOrderByStartedAtDesc(modelId).stream()
                .map(ShipModelImportService::response)
                .toList();
    }

    private ShipModelObject saveMapping(
            ShipModel model,
            String id,
            String name,
            ShipModelObjectType type,
            Deck deck,
            Cabin cabin,
            JsonNode metadata,
            double x,
            double y,
            double z,
            Double sx,
            Double sy,
            Double sz) {
        ShipModelObject object =
                objects.findByShipModelShipModelIdAndNodeKey(model.getShipModelId(), id)
                        .orElseGet(ShipModelObject::new);
        if (object.getShipModelObjectId() == null) {
            object.setShipModel(model);
            object.setNodeKey(id);
            object.setScaleX(1.0);
            object.setScaleY(1.0);
            object.setScaleZ(1.0);
        } else if (object.getObjectType() != type) {
            throw new ObjectImportException(
                    "NODE_TYPE_CONFLICT",
                    "Model node identifier is already mapped to another object type");
        }
        object.setDisplayName(name);
        object.setObjectType(type);
        object.setDeck(deck);
        object.setCabin(cabin);
        object.setPositionX(x);
        object.setPositionY(y);
        object.setPositionZ(z);
        // ShipModelObject scale is a transform multiplier, not physical dimensions.
        // The source size remains in metadataJson and Cabin.model_width/height/depth.
        object.setScaleX(1.0);
        object.setScaleY(1.0);
        object.setScaleZ(1.0);
        object.setMetadataJson(json(metadata));
        return objects.save(object);
    }

    private void recordIssue(
            ModelImportJob job, String id, String type, String code, String message) {
        ModelImportIssue issue = new ModelImportIssue();
        issue.setJob(job);
        issue.setObjectIdentifier(id.isBlank() ? null : id);
        issue.setObjectType(type);
        issue.setErrorCode(code);
        issue.setMessage(message);
        issues.save(issue);
        job.setObjectsFailed(job.getObjectsFailed() + 1);
    }

    private ShipModel model(UUID shipId, UUID modelId) {
        return models.findById(modelId)
                .filter(m -> m.getShip().getShipId().equals(shipId) && m.getModelKey() != null)
                .orElseThrow(() -> new ResourceNotFoundException("Ship model", modelId));
    }

    static void validateProvisioningDesign(JsonNode manifest, JsonNode fullModel) {
        var nodes = indexAndValidateNodes(manifest, fullModel);
        validateManifestBusinessIdentities(manifest);
        if (manifest.path("decks").isEmpty() || manifest.path("cabins").isEmpty()) {
            rejectDesign("manifest.json", "SHIP_STRUCTURE_INCOMPLETE", "Thiết kế phải có boong và cabin.");
        }
        for (JsonNode deck : manifest.path("decks")) {
            String id = deck.path("id").asText();
            JsonNode extras = nodes.get(id).path("extras");
            if (deck.path("number").asInt() < 1 || !deck.path("name").isTextual()
                    || deck.path("name").asText().isBlank() || !deck.path("elevationMetres").isNumber()
                    || deck.path("number").asInt() != extras.path("deckNumber").asInt()
                    || !deck.path("name").asText().equals(extras.path("deckName").asText())
                    || !extras.path("elevation").isNumber()
                    || Math.abs(deck.path("elevationMetres").asDouble() - extras.path("elevation").asDouble()) > 0.01) {
                rejectDesign(id, "MANIFEST_GLB_MISMATCH", "Thông tin boong trong GLB không khớp manifest.json.");
            }
        }
        long cabinCapacity = 0;
        for (JsonNode cabin : manifest.path("cabins")) {
            String id = cabin.path("id").asText();
            JsonNode extras = nodes.get(id).path("extras");
            try {
                CabinType.valueOf(requiredText(cabin, "cabinType"));
                if (requiredInt(cabin, "capacity") < 1)
                    rejectDesign(id, "INVALID_CAPACITY", "Sức chứa cabin phải lớn hơn 0.");
                if (!cabin.path("isAccessible").isBoolean())
                    rejectDesign(id, "MISSING_ACCESSIBILITY", "Cabin thiếu thông tin hỗ trợ tiếp cận.");
                double[] size = vector(cabin.path("size"), "size", 3);
                if (size[0] <= 0 || size[1] <= 0 || size[2] <= 0)
                    rejectDesign(id, "INVALID_SIZE", "Kích thước cabin phải lớn hơn 0.");
                cabinCapacity += cabin.path("capacity").asInt();
                vector(nodes.get(id).path("translation"), "translation", 3);
                for (String field : List.of("deckId", "cabinNumber", "cabinType", "capacity")) {
                    if (!cabin.path(field).equals(extras.path(field)))
                        rejectDesign(id, "MANIFEST_GLB_MISMATCH", "Thông tin cabin trong GLB không khớp manifest.json: " + field);
                }
            } catch (ObjectImportException invalid) {
                rejectDesign(id, invalid.code, invalid.getMessage());
            } catch (IllegalArgumentException invalid) {
                rejectDesign(id, "INVALID_CABIN_TYPE", "Hạng cabin chưa được hỗ trợ.");
            }
        }
        if (manifest.path("passengerCapacity").isIntegralNumber()
                && cabinCapacity > manifest.path("passengerCapacity").asLong()) {
            rejectDesign("passengerCapacity", "SHIP_CAPACITY_BELOW_CABIN_CAPACITY",
                    "Sức chứa thiết kế không được thấp hơn tổng sức chứa cabin.");
        }
        validatePhysicalAreaDesign(manifest, fullModel, nodes);
    }

    private static void validatePhysicalAreaDesign(JsonNode manifest, JsonNode glb, Map<String, JsonNode> structure) {
        Map<String, Integer> areas = new HashMap<>();
        Set<String> services = new HashSet<>();
        for (int i = 0; i < glb.path("nodes").size(); i++) {
            var extras = glb.path("nodes").get(i).path("extras");
            String id = extras.path("modelId").asText();
            if ("service".equals(extras.path("entityType").asText())) services.add(id);
            if (!"area".equals(extras.path("entityType").asText())) continue;
            if (id.isBlank() || id.length() > 200 || structure.containsKey(id) || areas.putIfAbsent(id, i) != null)
                rejectDesign(id, "INVALID_AREA_NAME", "Mã khu vực vật lý bị thiếu, trùng hoặc xung đột.");
        }
        if (manifest.has("areas") && !manifest.path("areas").isArray())
            rejectDesign("areas", "MANIFEST_GLB_MISMATCH", "Danh sách khu vực trong manifest.json phải là mảng.");
        Set<String> seen = new HashSet<>();
        List<JsonNode> decks = new ArrayList<>();
        manifest.path("decks").forEach(decks::add);
        manifest.path("serviceDecks").forEach(decks::add);
        var geometry = areas.isEmpty() ? null : new ModelAreaGeometry(glb);
        for (var area : manifest.path("areas")) {
            String id = area.path("id").asText();
            if (!areas.containsKey(id) && services.contains(id)) continue;
            if (!areas.containsKey(id) || !seen.add(id))
                rejectDesign(id, "MANIFEST_GLB_MISMATCH", "Khu vực bị trùng hoặc không có đối tượng tương ứng trong GLB.");
            try {
                String name = requiredText(area, "name"), kind = requiredText(area, "kind");
                if (name.length() > 200) rejectDesign(id, "INVALID_AREA_NAME", "Tên khu vực vượt quá 200 ký tự.");
                var deck = decks.stream().filter(d -> d.path("id").asText().equals(area.path("deckId").asText()))
                        .findFirst().orElse(null);
                if (deck == null) rejectDesign(id, "UNKNOWN_DECK", "Khu vực tham chiếu boong không có trong thiết kế.");
                var extras = glb.path("nodes").get(areas.get(id)).path("extras");
                if (!name.equals(extras.path("areaName").asText()) || !kind.equals(extras.path("areaKind").asText())
                        || requiredInt(extras, "deckNumber") != deck.path("number").asInt()
                        || (area.has("deckNumber") && requiredInt(area, "deckNumber") != deck.path("number").asInt()))
                    rejectDesign(id, "MANIFEST_GLB_MISMATCH", "Tên, loại hoặc boong của khu vực không khớp GLB.");
                double[] size = vector(area.path("size"), "area_size", 3);
                if (size[0] <= 0 || size[1] <= 0 || size[2] <= 0)
                    rejectDesign(id, "INVALID_AREA_SIZE", "Kích thước khu vực phải lớn hơn 0.");
                var world = geometry.world(areas.get(id));
                ModelAreaGeometry.rotation(world, ModelAreaGeometry.scale(world));
            } catch (ObjectImportException invalid) {
                rejectDesign(id, invalid.code, invalid.getMessage());
            } catch (IllegalArgumentException invalid) {
                rejectDesign(id, "INVALID_AREA_TRANSFORM", "Tọa độ khu vực không hợp lệ.");
            }
        }
        if (!seen.equals(areas.keySet()))
            rejectDesign("areas", "MANIFEST_GLB_MISMATCH", "GLB có khu vực vật lý chưa khai báo trong manifest.json.");
    }

    private static void rejectDesign(String id, String code, String message) {
        throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                "SHIP_MODEL_IMPORT_REJECTED", "Thiết kế có đối tượng không hợp lệ.",
                Map.of("issues", List.of(Map.of("objectIdentifier", id, "errorCode", code, "message", message))));
    }

    private static Map<String, JsonNode> indexAndValidateNodes(JsonNode manifest, JsonNode glb) {
        if (!glb.path("nodes").isArray())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "GLB has no node hierarchy");
        Map<String, JsonNode> indexed = new HashMap<>();
        for (JsonNode node : glb.path("nodes")) {
            JsonNode extras = node.path("extras");
            String kind = extras.path("entityType").asText();
            if (!Set.of("deck", "serviceDeck", "cabin").contains(kind)) continue;
            String id = extras.path("modelId").asText("");
            if (id.isBlank() || indexed.putIfAbsent(id, node) != null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "GLB contains a missing or duplicate deck/cabin model identifier");
            }
        }
        Map<String, String> expected = new HashMap<>();
        for (JsonNode deck : manifest.path("decks")) expected.put(deck.path("id").asText(), "deck");
        for (JsonNode deck : manifest.path("serviceDecks"))
            expected.put(deck.path("id").asText(), "serviceDeck");
        for (JsonNode cabin : manifest.path("cabins"))
            expected.put(cabin.path("id").asText(), "cabin");
        if (!expected.keySet().equals(indexed.keySet())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "GLB deck/cabin identifiers do not match the manifest");
        }
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            if (!entry.getValue()
                    .equals(
                            indexed.get(entry.getKey())
                                    .path("extras")
                                    .path("entityType")
                                    .asText())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "GLB object type does not match the manifest for " + entry.getKey());
            }
        }
        return indexed;
    }

    /** Reject ambiguous business identities before any Deck/Cabin or mapping is written. */
    private static void validateManifestBusinessIdentities(JsonNode manifest) {
        Set<Integer> deckNumbers = new HashSet<>();
        Set<String> deckIds = new HashSet<>();
        for (JsonNode deck : manifest.path("decks")) {
            int number = deck.path("number").asInt(Integer.MIN_VALUE);
            String id = deck.path("id").asText("");
            if (number == Integer.MIN_VALUE
                    || !deckNumbers.add(number)
                    || id.isBlank()
                    || !deckIds.add(id)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Manifest contains a missing or duplicate passenger deck identity");
            }
        }
        for (JsonNode deck : manifest.path("serviceDecks")) {
            String id = deck.path("id").asText("");
            if (id.isBlank() || !deckIds.add(id)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Manifest contains a missing or duplicate service deck identity");
            }
        }
        Set<String> cabinNumbers = new HashSet<>();
        Set<String> cabinIds = new HashSet<>();
        for (JsonNode cabin : manifest.path("cabins")) {
            String number = cabin.path("cabinNumber").asText("").trim();
            String id = cabin.path("id").asText("");
            String deckId = cabin.path("deckId").asText("");
            if (number.isBlank()
                    || !cabinNumbers.add(number)
                    || id.isBlank()
                    || !cabinIds.add(id)
                    || deckId.isBlank()
                    || !deckIds.contains(deckId)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Manifest contains a missing, duplicate or invalid cabin identity/deck"
                            + " reference");
            }
        }
    }

    private static int requiredInt(JsonNode object, String field) {
        JsonNode value = object.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToInt())
            throw new ObjectImportException(
                    "INVALID_" + field.toUpperCase(Locale.ROOT),
                    "Required integer field is missing or invalid: " + field);
        return value.asInt();
    }

    private static double requiredDouble(JsonNode object, String field) {
        JsonNode value = object.path(field);
        if (!value.isNumber() || !Double.isFinite(value.asDouble()))
            throw new ObjectImportException(
                    "INVALID_" + field.toUpperCase(Locale.ROOT),
                    "Required numeric field is missing or invalid: " + field);
        return value.asDouble();
    }

    private static String requiredText(JsonNode object, String field) {
        String value = object.path(field).asText("").trim();
        if (value.isEmpty())
            throw new ObjectImportException(
                    "MISSING_" + field.toUpperCase(Locale.ROOT),
                    "Required field is missing: " + field);
        return value;
    }

    private static double[] vector(JsonNode value, String field, int size) {
        if (!value.isArray() || value.size() != size)
            throw new ObjectImportException(
                    "INVALID_" + field.toUpperCase(Locale.ROOT),
                    "Expected " + size + " numeric values for " + field);
        double[] result = new double[size];
        for (int i = 0; i < size; i++) {
            if (!value.get(i).isNumber() || !Double.isFinite(value.get(i).asDouble()))
                throw new ObjectImportException(
                        "INVALID_" + field.toUpperCase(Locale.ROOT),
                        "Invalid numeric value in " + field);
            result[i] = value.get(i).asDouble();
        }
        return result;
    }

    private String json(JsonNode node) {
        try {
            return mapper.writeValueAsString(node);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize validated model metadata", ex);
        }
    }

    private static ModelImportJobResponse response(ModelImportJob job) {
        return new ModelImportJobResponse(
                job.getModelImportJobId(),
                job.getShipModel().getShip().getShipId(),
                job.getShipModel().getShipModelId(),
                job.getStatus(),
                job.getStartedAt(),
                job.getFinishedAt(),
                job.getRequestedBy(),
                job.getTotalObjects(),
                job.getDecksImported(),
                job.getCabinsImported(),
                job.getObjectsSucceeded(),
                job.getObjectsFailed(),
                job.getObjectsSkipped(),
                job.getErrorMessage());
    }

    private static final class ObjectImportException extends RuntimeException {
        private final String code;

        private ObjectImportException(String code, String message) {
            super(message);
            this.code = code;
        }
    }
}
