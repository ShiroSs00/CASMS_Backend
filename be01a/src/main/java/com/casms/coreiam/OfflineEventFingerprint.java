package com.casms.coreiam;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static com.casms.coreiam.TripOpsDtos.UsageItemInput;

/**
 * R05: Single canonical event fingerprint utility shared by online & offline execution paths.
 * Deliberately excludes sessionId/snapshotId so renewed sessions preserve original event identity.
 */
final class OfflineEventFingerprint {
    private OfflineEventFingerprint() {}

    static String serviceUsage(
            UUID clientEventId, UUID cruiseId, UUID deviceId, Instant occurredAt,
            UUID cruiseOfferingId, String qrTokenHash, List<UsageItemInput> items, String note) {
        return compute("SERVICE_USAGE", clientEventId, cruiseId, "DEVICE", deviceId, null,
                occurredAt, cruiseOfferingId, null, null, qrTokenHash, items, note);
    }

    static String attendance(
            UUID clientEventId, UUID cruiseId, UUID actorUserId, Instant occurredAt,
            UUID cruiseOfferingId, UUID offeringWindowId, String qrTokenHash, String note) {
        return compute("ACTIVITY_ATTENDANCE", clientEventId, cruiseId, "HUMAN", null, actorUserId,
                occurredAt, cruiseOfferingId, offeringWindowId, null, qrTokenHash, null, note);
    }

    static String checkIn(
            UUID clientEventId, UUID cruiseId, UUID actorUserId, Instant occurredAt,
            UUID bookingPassengerId, String note) {
        return compute("CHECK_IN", clientEventId, cruiseId, "HUMAN", null, actorUserId,
                occurredAt, null, null, bookingPassengerId, null, null, note);
    }

    static String reversal(
            UUID clientReversalId, UUID usageEventId, UUID cruiseId,
            UUID deviceId, UUID actorUserId, String reason) {
        String normReason = normalizeText(reason);
        String raw = "REVERSAL|" + clientReversalId + "|" + usageEventId + "|" + cruiseId + "|"
                + deviceId + "|" + actorUserId + "|" + (normReason == null ? "<null>" : normReason);
        return sha256Hex(raw);
    }

    static String compute(
            String eventType, UUID clientEventId, UUID cruiseId,
            String actorType, UUID deviceId, UUID actorUserId,
            Instant occurredAt, UUID cruiseOfferingId, UUID offeringWindowId,
            UUID bookingPassengerId, String qrTokenHash,
            List<UsageItemInput> items, String note) {
        StringBuilder sb = new StringBuilder(256);
        sb.append(eventType).append('|')
                .append(clientEventId).append('|')
                .append(cruiseId).append('|')
                .append(actorType).append('|')
                .append(deviceId).append('|')
                .append(actorUserId).append('|')
                .append(occurredAt == null ? "<null>" : occurredAt.toString()).append('|')
                .append(cruiseOfferingId).append('|')
                .append(offeringWindowId).append('|')
                .append(bookingPassengerId).append('|')
                .append(qrTokenHash == null || qrTokenHash.isBlank() ? "<null>" : qrTokenHash.trim()).append('|');

        // Distinguish null items list, empty list, null item elements, and valid items cleanly
        if (items == null) {
            sb.append("ITEMS:<null>");
        } else if (items.isEmpty()) {
            sb.append("ITEMS:[]");
        } else {
            sb.append("ITEMS:[");
            List<String> encoded = items.stream()
                    .map(it -> it == null ? "<null_item>"
                            : (it.productId() == null ? "<null_prod>" : it.productId().toString())
                              + ":" + (it.quantity() == null ? "<null_qty>" : it.quantity().toString()))
                    .sorted(Comparator.naturalOrder())
                    .toList();
            sb.append(String.join(",", encoded)).append(']');
        }

        String normNote = normalizeText(note);
        sb.append("|NOTE:").append(normNote == null ? "<null>" : normNote);
        return sha256Hex(sb.toString());
    }

    static String normalizeText(String s) {
        if (s == null) return null;
        String trimmed = s.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static String sha256Hex(String input) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : d) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
