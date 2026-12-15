package com.casms.coreiam;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.springframework.stereotype.Component;
import static com.casms.coreiam.CatalogStore.error;
import static org.springframework.http.HttpStatus.CONFLICT;

@Component
final class CatalogTime {
    static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final Clock clock;

    CatalogTime(Clock clock) {
        this.clock = clock;
    }

    LocalDate today() {
        return clock.instant().atZone(BUSINESS_ZONE).toLocalDate();
    }

    void requireUnexpired(LocalDate end, LocalDate today) {
        if (today.isAfter(end)) {
            throw error(CONFLICT);
        }
    }

    void requireCurrent(LocalDate start, LocalDate end, LocalDate today) {
        if (today.isBefore(start) || today.isAfter(end)) {
            throw error(CONFLICT);
        }
    }

    LocalDate date(Map<String, Object> record, String field) {
        return switch (record.get(field)) {
            case Date value -> value.toLocalDate();
            case LocalDate value -> value;
            default -> throw new IllegalStateException("Unexpected catalog date field: " + field);
        };
    }
}

