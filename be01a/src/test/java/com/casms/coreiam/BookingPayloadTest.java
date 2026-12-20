package com.casms.coreiam;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static com.casms.coreiam.BookingDtos.*;
import static org.junit.jupiter.api.Assertions.*;

class BookingPayloadTest {
    private static final UUID CRUISE = UUID.randomUUID(), PACKAGE = UUID.randomUUID();
    private static final UUID CABIN = UUID.randomUUID(), OTHER = UUID.randomUUID();
    private static final LocalDate DOB = LocalDate.of(1995, 5, 15);
    private static final LocalDate TODAY = LocalDate.of(2027, 5, 1);

    private BookingCreateRequest request(PassengerInput p, String email) {
        return new BookingCreateRequest(CRUISE, PACKAGE,
                List.of(new BookingRoomRequest(CABIN, List.of(p))), email);
    }

    @Test
    void canonicalizesOptionalFieldsAndDetectsEveryContactChange() {
        var p = new PassengerInput("Passenger A", DOB, "vn", "PASSPORT", "A123", "0912345678");
        String fp = BookingPayload.fingerprint(request(p, "a@example.invalid"));
        assertTrue(fp.startsWith("v2:"));
        assertTrue(fp.length() <= 64);
        assertEquals(fp, BookingPayload.fingerprint(request(new PassengerInput(" Passenger A ", DOB, " VN ",
                " PASSPORT ", " A123 ", "+84 912345678"), " A@EXAMPLE.INVALID ")));
        assertNotEquals(fp, BookingPayload.fingerprint(request(p, "b@example.invalid")));
        for (var changed : List.of(
                new PassengerInput("Passenger A", DOB, "vn", "PASSPORT", "A123", "0987654321"),
                new PassengerInput("Passenger A", DOB, "vn", "OTHER", "A123", "0912345678"),
                new PassengerInput("Passenger A", DOB, "vn", "PASSPORT", "A124", "0912345678"))) {
            assertNotEquals(fp, BookingPayload.fingerprint(request(changed, "a@example.invalid")));
        }
        assertEquals(BookingPayload.fingerprint(request(new PassengerInput("Child B", DOB, "VN", null, null, null), null)),
                BookingPayload.fingerprint(request(new PassengerInput("Child B", DOB, "VN", " ", "", " "), "")));
    }

    @Test
    void preservesRoomMembershipAndMultiplicityButNotPresentationOrder() {
        var a = new PassengerInput("A", DOB, "VN", null, null, null);
        var b = new PassengerInput("B", DOB, "VN", null, null, null);
        var one = new BookingRoomRequest(CABIN, List.of(a, b));
        var two = new BookingRoomRequest(OTHER, List.of(a));
        String fp = BookingPayload.fingerprint(new BookingCreateRequest(CRUISE, PACKAGE, List.of(one, two)));
        assertEquals(fp, BookingPayload.fingerprint(new BookingCreateRequest(CRUISE, PACKAGE,
                List.of(two, new BookingRoomRequest(CABIN, List.of(b, a))))));
        assertNotEquals(fp, BookingPayload.fingerprint(new BookingCreateRequest(CRUISE, PACKAGE,
                List.of(two, new BookingRoomRequest(CABIN, List.of(b, b))))));
        assertNotEquals(fp, BookingPayload.fingerprint(new BookingCreateRequest(CRUISE, PACKAGE,
                List.of(new BookingRoomRequest(CABIN, List.of(a)),
                new BookingRoomRequest(OTHER, List.of(a, b))))));
    }

    @Test
    void validatesFieldsWithoutInventingRequiredIdOrPhone() {
        String field = "rooms[1].passengers[0]";
        assertDoesNotThrow(() -> BookingPayload.validatePassenger(
                new PassengerInput("Child", TODAY, "VN", null, null, null), TODAY, field));
        var ex = assertThrows(BookingRuleViolation.class, () -> BookingPayload.validatePassenger(
                new PassengerInput("Child", TODAY.plusDays(1), "VN", null, null, null), TODAY, field));
        assertEquals("PASSENGER_INVALID", ex.code());
        assertEquals(field + ".dateOfBirth", ex.field());
        assertEquals(field + ".identityDocumentNumber", assertThrows(BookingRuleViolation.class,
                () -> BookingPayload.validatePassenger(new PassengerInput("A", DOB, "VN", null, "x".repeat(81), null),
                TODAY, field)).field());
        assertEquals(field + ".contactPhone", assertThrows(BookingRuleViolation.class,
                () -> BookingPayload.validatePassenger(new PassengerInput("A", DOB, "VN", null, null, "x".repeat(41)),
                TODAY, field)).field());
    }

    @Test
    void qrIssuanceAllowedOnlyOnActiveVoyage() {
        assertTrue(PassengerQrPolicy.activeVoyage("APPROVED"));
        assertTrue(PassengerQrPolicy.activeVoyage("IN_PROGRESS"));
        for (var status : List.of("DRAFT", "PENDING_APPROVAL", "COMPLETED", "CANCELLED")) {
            assertFalse(PassengerQrPolicy.activeVoyage(status));
        }
        assertFalse(PassengerQrPolicy.activeVoyage(null));
    }

    @Test
    void sepayWebhookResponseSerializesSuccessAndPreservesExistingContract() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        UUID eventId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        var accepted = new SepayWebhookResponse(true, "MATCHED_CONFIRMED", eventId, bookingId, "OK");
        var node = mapper.readTree(mapper.writeValueAsString(accepted));
        assertTrue(node.path("success").asBoolean());
        assertTrue(node.path("accepted").asBoolean());
        assertEquals("MATCHED_CONFIRMED", node.path("processingStatus").asText());
        assertEquals(eventId.toString(), node.path("eventId").asText());
        assertEquals(bookingId.toString(), node.path("bookingId").asText());
        assertEquals("OK", node.path("message").asText());

        var rejected = new SepayWebhookResponse(false, "REJECTED", eventId, null, "Denied");
        var rejectedNode = mapper.readTree(mapper.writeValueAsString(rejected));
        assertFalse(rejectedNode.path("success").asBoolean());
        assertFalse(rejectedNode.path("accepted").asBoolean());
    }
}
