package com.casms.trip.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.security.jwt.JwtService;
import com.casms.ship.entity.Port;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.repository.PortRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.*;

@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
@SpringBootTest(
        properties = {
            "spring.datasource.url=${CASMS_TEST_POSTGRES_URL}",
            "spring.datasource.username=${CASMS_TEST_POSTGRES_USERNAME:casms}",
            "spring.datasource.password=${CASMS_TEST_POSTGRES_PASSWORD:casms}",
            "jwt.secret=r07-test-jwt-secret-key-2026-32bytes-minimum-padding",
            "casms.booking-email.enabled=false",
            "sepay.enabled=false",
            "casms.hold-expiry.enabled=false"
        })
@AutoConfigureMockMvc
class ShoreExcursionTimingConsistencyPostgresTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private JwtService jwt;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private PortRepository portRepository;

    private User crmUser;
    private String crmToken;
    private Port portA;
    private Port portB;
    private UUID destinationId;
    private UUID supplierId;
    private UUID sourceExcursionId;

    @BeforeEach
    void setUp() {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        User u = new User();
        u.setUsername("r07_crm_" + tag);
        u.setEmail("r07_crm_" + tag + "@casms.local");
        u.setPasswordHash("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummy");
        u.setStatus(UserStatus.ACTIVE);
        u.setRoles(Set.of(Role.CRUISE_MANAGER));
        crmUser = userRepository.saveAndFlush(u);
        crmToken = jwt.generateToken(crmUser.getUsername(), crmUser.getUserId());

        portA = createActivePort("R7A-" + tag, "Saigon Port " + tag);
        portB = createActivePort("R7B-" + tag, "Other Port " + tag);

        destinationId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Destination" (destination_id, destination_name, country_code, status, created_at, updated_at)
                VALUES (?, ?, 'VN', 'ACTIVE', now(), now())
                """, destinationId, "Independence Palace " + tag);

        supplierId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Supplier" (supplier_id, supplier_name, contact_name, status, verification_status, created_at, updated_at)
                VALUES (?, ?, 'Guide Lead', 'ACTIVE', 'VERIFIED', now(), now())
                """, supplierId, "Saigon Tour Co " + tag);

        // Source excursion catalog definition linked to portB, destinationId, 240 min duration (tests planned shore transfer to portA!)
        sourceExcursionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShoreExcursion" (
                  shore_excursion_id, excursion_code, excursion_name, destination_id, port_id, supplier_id,
                  meeting_point, estimated_duration_minutes, maximum_capacity, price, currency_code,
                  status, definition_status, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, 'Gate 1', 240, 40, 1200000, 'VND', 'PLANNED', 'ACTIVE', now(), now())
                """, sourceExcursionId, "EXC-" + tag, "City Heritage " + tag,
                destinationId, portB.getPortId(), supplierId);
    }

    private Port createActivePort(String code, String name) {
        Port p = new Port();
        p.setPortCode(code);
        p.setPortName(name);
        p.setCountryCode("VN");
        p.setTimeZoneId("Asia/Ho_Chi_Minh");
        p.setStatus(PortStatus.ACTIVE);
        return portRepository.saveAndFlush(p);
    }

    private UUID createDraftVersion(int days) {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID tripId = jdbc.queryForObject("""
                INSERT INTO "Trip" (trip_code, name, duration_days, duration_nights, trip_type, planned_scope, country_codes, created_by_user_id)
                VALUES (?, 'R07 Trip', ?, ?, 'ROUND_TRIP', 'DOMESTIC', 'VN', ?) RETURNING trip_id
                """, UUID.class, "TR7-" + tag, days, Math.max(0, days - 1), crmUser.getUserId());
        return jdbc.queryForObject("""
                INSERT INTO "TripScheduleVersion" (trip_id, version_number, status, revision)
                VALUES (?, 1, 'DRAFT', 0) RETURNING version_id
                """, UUID.class, tripId);
    }

    private Map<String, Object> buildContentPayload(
            long expectedRevision,
            int totalDays,
            String stopCallType,
            int arrDay, String arrTime,
            int depDay, String depTime,
            int allAboardDay, String allAboardTime,
            List<Map<String, Object>> entries) {
        List<Map<String, Object>> days = new ArrayList<>();
        for (int d = 1; d <= totalDays; d++) {
            Map<String, Object> day = new LinkedHashMap<>();
            day.put("dayNumber", d);
            day.put("dayType", "PORT_DAY");
            day.put("title", "Day " + d);
            if (d == 1) {
                day.put("departurePortId", portA.getPortId().toString());
                day.put("plannedDepartureTime", "07:00:00");
            }
            days.add(day);
        }
        Map<String, Object> visit = Map.of(
                "clientKey", "visit-1",
                "destinationId", destinationId.toString(),
                "sequence", 1);
        Map<String, Object> stop = new LinkedHashMap<>();
        stop.put("clientKey", "stop-1");
        stop.put("portId", portA.getPortId().toString());
        stop.put("stopOrder", 1);
        stop.put("callType", stopCallType);
        stop.put("arrivalMethod", "BERTH");
        stop.put("arrivalDayNumber", arrDay);
        stop.put("plannedArrivalTime", arrTime);
        stop.put("departureDayNumber", depDay);
        stop.put("plannedDepartureTime", depTime);
        stop.put("allAboardDayNumber", allAboardDay);
        stop.put("allAboardTime", allAboardTime);
        stop.put("isEmbarkation", false);
        stop.put("isDisembarkation", false);
        stop.put("visits", List.of(visit));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("expectedRevision", expectedRevision);
        body.put("days", days);
        body.put("stops", List.of(stop));
        body.put("entries", entries);
        return body;
    }

    @Test
    void r07_t01_t09_t11_t20_t44_catalogTransferDerivedDurationStrictCutoffAndSnapshotPreservation() throws Exception {
        // T01 & T09: Planned shore transfer catalog query returns sourceExcursionId for active portA + destinationId
        mvc.perform(get("/trip-planning/catalogs/sources/excursions")
                        .param("portId", portA.getPortId().toString())
                        .param("destinationId", destinationId.toString())
                        .header("Authorization", "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].sourceExcursionId").value(sourceExcursionId.toString()))
                .andExpect(jsonPath("$.data[0].estimatedDurationMinutes").value(240));

        UUID versionId = createDraftVersion(3);

        // T20: Ending EXACTLY at allAboardTime (13:00 with 09:00 + 240m when allAboard=13:00) is REJECTED consistently!
        Map<String, Object> exactCutoffEntry = new LinkedHashMap<>();
        exactCutoffEntry.put("clientKey", "exc-exact");
        exactCutoffEntry.put("kind", "SHORE_EXCURSION");
        exactCutoffEntry.put("stopClientKey", "stop-1");
        exactCutoffEntry.put("sourceExcursionId", sourceExcursionId.toString());
        exactCutoffEntry.put("destinationId", destinationId.toString());
        exactCutoffEntry.put("startDayNumber", 2);
        exactCutoffEntry.put("plannedStartTime", "09:00:00");
        exactCutoffEntry.put("timeZoneId", "Asia/Ho_Chi_Minh");

        var exactCutoffPayload = buildContentPayload(
                0L, 3, "NORMAL", 2, "08:00:00", 2, "18:00:00", 2, "13:00:00", List.of(exactCutoffEntry));
        mvc.perform(put("/trip-schedule-versions/{id}/content", versionId)
                        .header("Authorization", "Bearer " + crmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(exactCutoffPayload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SHORE_EXCURSION_OUTSIDE_PORT_WINDOW"));

        // T11: 09:00 + 240m derives same-day 13:00 when allAboard=17:00 (< cutoff) -> 200 OK!
        var validPayload = buildContentPayload(
                0L, 3, "NORMAL", 2, "08:00:00", 2, "18:00:00", 2, "17:00:00", List.of(exactCutoffEntry));
        var saveRes = mvc.perform(put("/trip-schedule-versions/{id}/content", versionId)
                        .header("Authorization", "Bearer " + crmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(validPayload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.entries[0].plannedStartTime").value("09:00:00"))
                .andExpect(jsonPath("$.data.entries[0].plannedEndTime").value("13:00:00"))
                .andExpect(jsonPath("$.data.entries[0].endDayNumber").value(2))
                .andReturn();
        long revAfterSave = mapper.readTree(saveRes.getResponse().getContentAsString()).path("data").path("revision").asLong();

        // T44: Catalog duration changes from 240 -> 300 min; re-saving existing entry with its saved end 13:00 preserves 13:00,
        // while a newly added derived entry starting at 09:00 derives 14:00!
        jdbc.update("UPDATE \"ShoreExcursion\" SET estimated_duration_minutes=300 WHERE shore_excursion_id=?", sourceExcursionId);

        Map<String, Object> existingSaved = new LinkedHashMap<>(exactCutoffEntry);
        existingSaved.put("title", "City Heritage Preserved");
        existingSaved.put("endDayNumber", 2);
        existingSaved.put("plannedEndTime", "13:00:00");

        Map<String, Object> newDerived = new LinkedHashMap<>();
        newDerived.put("clientKey", "exc-new-300");
        newDerived.put("kind", "SHORE_EXCURSION");
        newDerived.put("stopClientKey", "stop-1");
        newDerived.put("sourceExcursionId", sourceExcursionId.toString());
        newDerived.put("destinationId", destinationId.toString());
        newDerived.put("startDayNumber", 2);
        newDerived.put("plannedStartTime", "09:00:00");
        newDerived.put("timeZoneId", "Asia/Ho_Chi_Minh");

        var secondPayload = buildContentPayload(
                revAfterSave, 3, "NORMAL", 2, "08:00:00", 2, "18:00:00", 2, "17:00:00",
                List.of(existingSaved, newDerived));
        var secondRes = mvc.perform(put("/trip-schedule-versions/{id}/content", versionId)
                        .header("Authorization", "Bearer " + crmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(secondPayload)))
                .andExpect(status().isOk())
                .andReturn();
        var entriesNode = mapper.readTree(secondRes.getResponse().getContentAsString()).path("data").path("entries");
        Map<String, String> endByKey = new HashMap<>();
        entriesNode.forEach(n -> endByKey.put(n.path("clientKey").asText(), n.path("plannedEndTime").asText()));
        assertThat(endByKey.get("exc-exact")).isEqualTo("13:00:00");
        assertThat(endByKey.get("exc-new-300")).isEqualTo("14:00:00");
    }

    @Test
    void r07_t12_overnightDerivedEndRollsIntoNextDay() throws Exception {
        UUID versionId = createDraftVersion(3);
        // Set duration to 180 minutes: 22:00 + 180m = Day 3 01:00
        jdbc.update("UPDATE \"ShoreExcursion\" SET estimated_duration_minutes=180 WHERE shore_excursion_id=?", sourceExcursionId);

        Map<String, Object> overnightEntry = new LinkedHashMap<>();
        overnightEntry.put("clientKey", "exc-overnight");
        overnightEntry.put("kind", "SHORE_EXCURSION");
        overnightEntry.put("stopClientKey", "stop-1");
        overnightEntry.put("sourceExcursionId", sourceExcursionId.toString());
        overnightEntry.put("destinationId", destinationId.toString());
        overnightEntry.put("startDayNumber", 2);
        overnightEntry.put("plannedStartTime", "22:00:00");
        overnightEntry.put("timeZoneId", "Asia/Ho_Chi_Minh");

        var payload = buildContentPayload(
                0L, 3, "OVERNIGHT", 2, "18:00:00", 3, "10:00:00", 3, "09:00:00", List.of(overnightEntry));
        mvc.perform(put("/trip-schedule-versions/{id}/content", versionId)
                        .header("Authorization", "Bearer " + crmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.entries[0].startDayNumber").value(2))
                .andExpect(jsonPath("$.data.entries[0].plannedStartTime").value("22:00:00"))
                .andExpect(jsonPath("$.data.entries[0].endDayNumber").value(3))
                .andExpect(jsonPath("$.data.entries[0].plannedEndTime").value("01:00:00"));
    }
}
