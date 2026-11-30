package com.casms.ship.service;

import com.casms.audit.AuditLog;
import com.casms.audit.AuditRepository;
import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Permission;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.ShipModel;
import com.casms.ship.entity.ShipModelObject;
import com.casms.ship.enums.*;
import com.casms.ship.repository.ShipModelObjectRepository;
import com.casms.ship.repository.ShipModelRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/** UX70-DEC-01. Internal readiness, operational usage and public consent are separate. */
@Service
@RequiredArgsConstructor
public class ShipModelPublicDisclosureService {
    private final ShipModelRepository models;
    private final ShipModelObjectRepository objects;
    private final ShipModelAssetStore assets;
    private final AuditRepository audits;
    private final ObjectMapper mapper;

    public record Area(UUID id, String nodeName, String originalName, String deck,
                       ShipModelPublicVisibility visibility, String publicLabel, boolean inCurrentManifest) {}
    public record View(UUID shipId, UUID modelId, ShipModelStatus modelStatus,
                       ShipModelPublicReleaseStatus publicReleaseStatus, long revision,
                       String assetVersion, String assetRevision, String approvedDigest,
                       UUID approvedBy, Instant approvedAt, UUID revokedBy, Instant revokedAt,
                       boolean publicSafeExteriorAvailable, boolean snapshotMatches,
                       List<String> approvalBlockers, List<Area> areas) {}

    @Transactional(readOnly = true)
    public View view(UUID ship, UUID model, CasmsPrincipal actor) {
        require(actor, Permission.SHIP_MODEL_READ, false);
        return describe(owned(ship, model), actor.getUser().getRoles().contains(Role.ADMIN));
    }

    @Transactional
    public View updateArea(UUID ship, UUID model, UUID areaId, long expected,
                           ShipModelPublicVisibility visibility, String label, CasmsPrincipal actor) {
        require(actor, Permission.SHIP_MODEL_PUBLIC_VISIBILITY_UPDATE, true);
        ShipModel current = locked(ship, model, expected);
        ShipModelObject area = rows(current).stream().filter(o -> o.getShipModelObjectId().equals(areaId)
                && o.getObjectType() == ShipModelObjectType.FACILITY).findFirst().orElseThrow(ShipModelPublicDisclosureService::missing);
        if (visibility == null || visibility == ShipModelPublicVisibility.PUBLIC && (label == null || label.isBlank())
                || visibility != ShipModelPublicVisibility.PUBLIC && label != null)
            throw invalid("PUBLIC_LABEL_REQUIRED", "Khu vực công khai cần tên hiển thị; khu vực khác phải để tên công khai trống.");
        if (label != null && label.length() > 200) throw invalid("PUBLIC_LABEL_INVALID", "Tên công khai tối đa 200 ký tự.");
        JsonNode manifest = manifest(current);
        if (visibility == ShipModelPublicVisibility.PUBLIC && !validArea(areaNodes(manifest).get(area.getNodeKey()), manifest))
            throw invalid("PUBLIC_AREA_NOT_IN_MANIFEST", "Khu vực không thuộc manifest hiện tại.");
        String normalized = label == null ? null : label.strip();
        if (visibility == area.getPublicVisibility() && Objects.equals(normalized, area.getPublicLabel())) return describe(current);
        var before = snapshot(current, area);
        area.setPublicVisibility(visibility);
        area.setPublicLabel(normalized);
        clearApproval(current);
        current.setPublicDisclosureRevision(current.getPublicDisclosureRevision() + 1);
        objects.save(area);
        models.save(current);
        audit(actor.getUserId(), "SHIP_MODEL_PUBLIC_AREA_UPDATE", current, areaId,
                Permission.SHIP_MODEL_PUBLIC_VISIBILITY_UPDATE.name(), before, snapshot(current, area), null);
        return describe(current);
    }

    @Transactional
    public View approve(UUID ship, UUID model, long expected, String reason, CasmsPrincipal actor) {
        require(actor, Permission.SHIP_MODEL_PUBLIC_REVIEW, true);
        ShipModel current = locked(ship, model, expected);
        var blockers = blockers(current);
        if (!blockers.isEmpty()) throw new BusinessException(HttpStatus.CONFLICT, "PUBLIC_RELEASE_NOT_READY",
                "Chưa đủ điều kiện phê duyệt công khai.", Map.of("blockers", blockers));
        var before = snapshot(current, null);
        current.setPublicDisclosureRevision(current.getPublicDisclosureRevision() + 1);
        current.setPublicReleaseStatus(ShipModelPublicReleaseStatus.APPROVED);
        current.setPublicReleaseAssetVersion(current.getAssetVersion());
        current.setPublicReleaseAssetRevision(current.getAssetRevision());
        current.setPublicReleaseApprovedBy(actor.getUserId());
        current.setPublicReleaseApprovedAt(Instant.now());
        current.setPublicReleaseRevokedBy(null);
        current.setPublicReleaseRevokedAt(null);
        current.setPublicReleaseDigest(digest(current));
        models.save(current);
        audit(actor.getUserId(), "SHIP_MODEL_PUBLIC_APPROVE", current, null,
                Permission.SHIP_MODEL_PUBLIC_REVIEW.name(), before, snapshot(current, null), reason);
        return describe(current);
    }

    @Transactional
    public View revoke(UUID ship, UUID model, long expected, String reason, CasmsPrincipal actor) {
        require(actor, Permission.SHIP_MODEL_PUBLIC_REVIEW, true);
        ShipModel current = locked(ship, model, expected);
        if (current.getPublicReleaseStatus() == ShipModelPublicReleaseStatus.REVOKED) return describe(current);
        if (current.getPublicReleaseStatus() != ShipModelPublicReleaseStatus.APPROVED)
            throw invalid("PUBLIC_RELEASE_NOT_APPROVED", "Mô hình chưa có bản công khai được duyệt để thu hồi.");
        var before = snapshot(current, null);
        current.setPublicReleaseStatus(ShipModelPublicReleaseStatus.REVOKED);
        current.setPublicReleaseRevokedBy(actor.getUserId());
        current.setPublicReleaseRevokedAt(Instant.now());
        current.setPublicDisclosureRevision(current.getPublicDisclosureRevision() + 1);
        models.save(current);
        audit(actor.getUserId(), "SHIP_MODEL_PUBLIC_REVOKE", current, null,
                Permission.SHIP_MODEL_PUBLIC_REVIEW.name(), before, snapshot(current, null), reason);
        return describe(current);
    }

    /** Caller holds the model lock and the import transaction; never a separate audit transaction. */
    public void invalidateImport(ShipModel model, String nextVersion, String nextRevision, UUID actor) {
        if (Objects.equals(model.getAssetVersion(), nextVersion) && Objects.equals(model.getAssetRevision(), nextRevision)) return;
        var areas = rows(model).stream().filter(o -> o.getObjectType() == ShipModelObjectType.FACILITY).toList();
        boolean configured = model.getPublicReleaseStatus() != ShipModelPublicReleaseStatus.UNREVIEWED
                || areas.stream().anyMatch(o -> o.getPublicVisibility() != ShipModelPublicVisibility.UNREVIEWED || o.getPublicLabel() != null);
        if (configured && actor == null) throw new AccessDeniedException("An authenticated import actor is required");
        var before = snapshot(model, null);
        for (var area : areas) { area.setPublicVisibility(ShipModelPublicVisibility.UNREVIEWED); area.setPublicLabel(null); }
        objects.saveAll(areas);
        clearApproval(model);
        model.setPublicDisclosureRevision(model.getPublicDisclosureRevision() + 1);
        if (configured) {
            var after = snapshot(model, null);
            after.put("nextAssetVersion", nextVersion); after.put("nextAssetRevision", nextRevision);
            audit(actor, "SHIP_MODEL_PUBLIC_IMPORT_INVALIDATED", model, null,
                    Permission.SHIP_MODEL_UPDATE.name(), before, after, "Asset bundle identity changed");
        }
    }

    @Transactional(readOnly = true)
    public ShipModel requirePublic(UUID ship, UUID model) {
        try {
            ShipModel current = latest(ship);
            if (model != null && !model.equals(current.getShipModelId())
                    || current.getStatus() != ShipModelStatus.READY
                    || !ShipStatus.isOperational(current.getShip().getStatus())
                    || current.getPublicReleaseStatus() != ShipModelPublicReleaseStatus.APPROVED
                    || !Objects.equals(current.getAssetVersion(), current.getPublicReleaseAssetVersion())
                    || !Objects.equals(current.getAssetRevision(), current.getPublicReleaseAssetRevision())
                    || !publicAssets(current).contains(manifest(current).path("publicAssets").path("exterior").asText())
                    || !Objects.equals(current.getPublicReleaseDigest(), digest(current))) throw missing();
            return current;
        } catch (ResponseStatusException | IllegalArgumentException ex) { throw missing(); }
    }

    public ObjectNode publicManifest(ShipModel model) {
        JsonNode raw = manifest(model);
        ObjectNode result = mapper.createObjectNode();
        result.putObject("assets").put("exterior", raw.path("publicAssets").path("exterior").asText());
        var decks = result.putArray("decks");
        var byDeck = new HashMap<String, JsonNode>();
        assets.decks(raw).forEach(deck -> byDeck.put(deck.path("id").asText(), deck));
        for (var asset : raw.path("publicAssets").path("decks")) {
            var original = byDeck.get(asset.path("deckId").asText());
            if (original == null) throw missing();
            var deck = decks.addObject(); copy(original, deck, "id", "number", "name");
            deck.put("asset", asset.path("asset").asText());
        }
        var cabins = result.putArray("cabins");
        for (var cabin : raw.path("cabins")) {
            var safe = cabins.addObject(); copy(cabin, safe, "id", "deckId", "deckNumber", "cabinNumber", "cabinType", "nodeName", "capacity");
        }
        var areas = result.putArray("areas");
        var nodes = areaNodes(raw);
        for (var area : rows(model).stream().sorted(Comparator.comparing(ShipModelObject::getNodeKey)).toList()) {
            if (area.getObjectType() != ShipModelObjectType.FACILITY || area.getPublicVisibility() != ShipModelPublicVisibility.PUBLIC
                    || area.getPublicLabel() == null || area.getPublicLabel().isBlank()) continue;
            JsonNode original = nodes.get(area.getNodeKey());
            if (original == null) continue; // Retained historical mappings never become current public content.
            var safe = areas.addObject(); copy(original, safe, "id", "nodeName", "deckId", "deckNumber");
            safe.put("publicLabel", area.getPublicLabel());
        }
        return result;
    }

    public Set<String> publicAssets(ShipModel model) { return assets.publicAssets(manifest(model)); }

    private View describe(ShipModel model) {
        return describe(model, true);
    }
    private View describe(ShipModel model, boolean originalNames) {
        JsonNode manifest = manifest(model);
        var nodes = areaNodes(manifest);
        List<String> blockers = blockers(model);
        boolean matches = model.getPublicReleaseStatus() == ShipModelPublicReleaseStatus.APPROVED
                && Objects.equals(model.getPublicReleaseAssetVersion(), model.getAssetVersion())
                && Objects.equals(model.getPublicReleaseAssetRevision(), model.getAssetRevision())
                && Objects.equals(model.getPublicReleaseDigest(), digest(model));
        return new View(model.getShip().getShipId(), model.getShipModelId(), model.getStatus(), model.getPublicReleaseStatus(),
                model.getPublicDisclosureRevision(), model.getAssetVersion(), model.getAssetRevision(), model.getPublicReleaseDigest(),
                model.getPublicReleaseApprovedBy(), model.getPublicReleaseApprovedAt(), model.getPublicReleaseRevokedBy(), model.getPublicReleaseRevokedAt(),
                !blockers.contains("PUBLIC_SAFE_ASSET_REQUIRED"), matches, blockers,
                rows(model).stream().filter(o -> o.getObjectType() == ShipModelObjectType.FACILITY)
                        .sorted(Comparator.comparing(o -> Objects.toString(o.getDisplayName(), o.getNodeKey())))
                        .map(o -> new Area(o.getShipModelObjectId(), o.getNodeKey(), originalNames ? o.getDisplayName() : null,
                                o.getDeck() == null ? null : o.getDeck().getDeckName(), o.getPublicVisibility(), o.getPublicLabel(), nodes.containsKey(o.getNodeKey()))).toList());
    }

    private List<String> blockers(ShipModel model) {
        var result = new ArrayList<String>();
        if (model.getStatus() != ShipModelStatus.READY) result.add("MODEL_NOT_READY");
        if (!ShipStatus.isOperational(model.getShip().getStatus())) result.add("SHIP_NOT_OPERATIONAL");
        if (model.getAssetVersion() == null || model.getAssetRevision() == null || model.getAssetRevision().isBlank()) result.add("ASSET_IDENTITY_REQUIRED");
        try { assets.validatePublicAssets(model.getModelKey(), model.getAssetVersion(), manifest(model)); }
        catch (ResponseStatusException | IllegalArgumentException ex) { result.add("PUBLIC_SAFE_ASSET_REQUIRED"); }
        var raw = manifest(model);
        var currentNodes = areaNodes(raw);
        if (rows(model).stream().anyMatch(o -> o.getObjectType() == ShipModelObjectType.FACILITY
                && o.getPublicVisibility() == ShipModelPublicVisibility.PUBLIC
                && (o.getPublicLabel() == null || o.getPublicLabel().isBlank() || !validArea(currentNodes.get(o.getNodeKey()), raw)))) result.add("PUBLIC_AREA_INVALID");
        return result;
    }

    private String digest(ShipModel model) {
        try {
            var value = mapper.createObjectNode();
            value.put("modelId", model.getShipModelId().toString()); value.put("modelKey", model.getModelKey());
            value.put("assetVersion", model.getAssetVersion()); value.put("assetRevision", model.getAssetRevision());
            value.put("disclosureRevision", model.getPublicDisclosureRevision());
            var files = value.putArray("publicAssets");
            for (String path : new TreeSet<>(publicAssets(model))) {
                var file = files.addObject(); file.put("path", path);
                file.put("sha256", assets.asset(model.getModelKey(), model.getAssetVersion(), path).sha256());
            }
            // Bind the whole immutable manifest and disclosure configuration, never live availability.
            value.set("manifest", manifest(model));
            var areas = value.putArray("areas");
            for (var area : rows(model).stream().filter(o -> o.getObjectType() == ShipModelObjectType.FACILITY)
                    .sorted(Comparator.comparing(o -> o.getShipModelObjectId().toString())).toList()) {
                var configuration = areas.addObject(); configuration.put("areaId", area.getShipModelObjectId().toString());
                configuration.put("nodeName", area.getNodeKey()); configuration.put("visibility", area.getPublicVisibility().name());
                configuration.put("publicLabel", area.getPublicLabel());
            }
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    private ObjectNode snapshot(ShipModel model, ShipModelObject area) {
        var value = mapper.createObjectNode();
        value.put("modelId", model.getShipModelId().toString()); value.put("status", model.getPublicReleaseStatus().name());
        value.put("revision", model.getPublicDisclosureRevision()); value.put("assetVersion", model.getAssetVersion());
        value.put("assetRevision", model.getAssetRevision());
        value.put("approvedDigest", model.getPublicReleaseDigest());
        value.put("approvedBy", model.getPublicReleaseApprovedBy() == null ? null : model.getPublicReleaseApprovedBy().toString());
        value.put("approvedAt", model.getPublicReleaseApprovedAt() == null ? null : model.getPublicReleaseApprovedAt().toString());
        value.put("revokedBy", model.getPublicReleaseRevokedBy() == null ? null : model.getPublicReleaseRevokedBy().toString());
        value.put("revokedAt", model.getPublicReleaseRevokedAt() == null ? null : model.getPublicReleaseRevokedAt().toString());
        if (area != null) { value.put("areaId", area.getShipModelObjectId().toString()); value.put("nodeName", area.getNodeKey());
            value.put("visibility", area.getPublicVisibility().name()); value.put("publicLabel", area.getPublicLabel()); }
        return value;
    }

    private void audit(UUID actor, String action, ShipModel model, UUID area, String permission, JsonNode before, JsonNode after, String reason) {
        var detail = mapper.createObjectNode(); detail.put("actor", actor.toString()); detail.put("permission", permission);
        detail.put("modelId", model.getShipModelId().toString()); if (area != null) detail.put("areaId", area.toString());
        detail.put("assetVersion", model.getAssetVersion()); detail.put("assetRevision", model.getAssetRevision());
        detail.put("digest", model.getPublicReleaseDigest()); detail.put("reason", reason); detail.set("before", before); detail.set("after", after);
        var log = new AuditLog(); log.setActorUserId(actor); log.setAction(action); log.setEntityType("ShipModel");
        log.setEntityId(model.getShipModelId()); log.setResult("SUCCESS"); log.setDetail(detail.toString()); log.setOccurredAt(Instant.now());
        audits.saveAndFlush(log); // A persistence failure rolls back the same business transaction.
    }

    private ShipModel locked(UUID ship, UUID model, long expected) {
        models.lockShip(ship).orElseThrow(ShipModelPublicDisclosureService::missing);
        var current = models.lockModelForShip(ship, model).orElseThrow(ShipModelPublicDisclosureService::missing);
        if (expected != current.getPublicDisclosureRevision()) throw new BusinessException(HttpStatus.CONFLICT,
                "PUBLIC_DISCLOSURE_STALE", "Thông tin công khai đã thay đổi. Tải lại trước khi lưu.");
        return current;
    }
    private ShipModel owned(UUID ship, UUID model) {
        return models.findById(model).filter(m -> m.getShip().getShipId().equals(ship)).orElseThrow(ShipModelPublicDisclosureService::missing);
    }
    private ShipModel latest(UUID ship) {
        return models.findByShipShipIdAndStatusOrderByCreatedAtDesc(ship, ShipModelStatus.READY).stream().findFirst()
                .filter(m -> m.getModelKey() != null).orElseThrow(ShipModelPublicDisclosureService::missing);
    }
    private List<ShipModelObject> rows(ShipModel model) { return objects.findByShipModelShipModelIdAndObjectType(model.getShipModelId(), ShipModelObjectType.FACILITY); }
    private JsonNode manifest(ShipModel model) {
        return model.getModelKey() == null || model.getAssetVersion() == null ? mapper.createObjectNode()
                : assets.manifest(model.getModelKey(), model.getAssetVersion());
    }
    private Map<String, JsonNode> areaNodes(JsonNode manifest) {
        var result = new HashMap<String, JsonNode>();
        // Import persists the manifest object's id as nodeKey; GLB nodeName may differ.
        for (var area : manifest.path("areas")) result.put(area.path("id").asText(), area);
        return result;
    }
    private boolean validArea(JsonNode area, JsonNode manifest) {
        return area != null && area.path("id").isTextual() && !area.path("id").asText().isBlank()
                && area.path("nodeName").isTextual() && !area.path("nodeName").asText().isBlank()
                && area.path("deckId").isTextual() && area.path("deckNumber").isNumber()
                && assets.decks(manifest).stream().anyMatch(deck -> deck.path("id").asText().equals(area.path("deckId").asText())
                    && deck.path("number").asDouble() == area.path("deckNumber").asDouble());
    }
    private static void copy(JsonNode from, ObjectNode to, String... fields) { for (String field : fields) if (from.hasNonNull(field)) to.set(field, from.get(field).deepCopy()); }
    private static void clearApproval(ShipModel model) {
        model.setPublicReleaseStatus(ShipModelPublicReleaseStatus.UNREVIEWED);
        model.setPublicReleaseAssetVersion(null); model.setPublicReleaseAssetRevision(null); model.setPublicReleaseDigest(null);
        model.setPublicReleaseApprovedBy(null); model.setPublicReleaseApprovedAt(null);
        model.setPublicReleaseRevokedBy(null); model.setPublicReleaseRevokedAt(null);
    }
    private static void require(CasmsPrincipal actor, Permission permission, boolean admin) {
        if (actor == null || !actor.isEnabled() || !actor.isAccountNonLocked() || !actor.hasPermission(permission)
                || admin && !actor.getUser().getRoles().contains(Role.ADMIN)) throw new AccessDeniedException("Public disclosure access denied");
    }
    private static BusinessException invalid(String code, String message) { return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, code, message); }
    private static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND, "Model unavailable"); }
}
