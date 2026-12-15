package com.casms.coreiam;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import static com.casms.coreiam.CatalogStore.error;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

final class CatalogInput {
    enum SupplierKind { SERVICE_ACTIVITY, CREW }
    enum Capability { ONBOARD_SERVICE, ONBOARD_ACTIVITY, SHORE_ACTIVITY, SHIP_CREW, HOUSEKEEPING_CREW }
    enum OfferingKind { SERVICE, ACTIVITY }
    enum Location { ONBOARD, ONSHORE }
    enum ProductStatus { ACTIVE, INACTIVE }
    enum TeamType { SHIP_CREW, HOUSEKEEPING_CREW }

    record Revision(Long revision) {}
    record Profile(String code, String name, SupplierKind kind, String contactName,
                   String contactEmail, String contactPhone) {}
    record ProfileEdit(String name, SupplierKind kind, String contactName,
                       String contactEmail, String contactPhone, Long revision) {}
    record Capabilities(List<Capability> capabilities, Long revision) {}
    record Contract(String code, LocalDate validFrom, LocalDate validTo, LocalDate signedOn,
                    String documentRef, String terms) {}
    record ContractEdit(LocalDate validFrom, LocalDate validTo, LocalDate signedOn,
                        String documentRef, String terms, Long revision) {}
    record Rate(UUID offeringId, BigDecimal priceVnd, BigDecimal commissionRate,
                LocalDate effectiveFrom, LocalDate effectiveTo) {}
    record Offering(String code, String name, String description, OfferingKind kind,
                    Location locationType, Integer capacity, Integer durationMinutes, Boolean requiresReservation) {}
    record OfferingEdit(String name, String description, OfferingKind kind,
                        Location locationType, Integer capacity, Integer durationMinutes,
                        Boolean requiresReservation, Long revision) {}
    record Product(String code, String name, String description, String unit) {}
    record ProductEdit(String name, String description, String unit, ProductStatus status, Long revision) {}
    record Menu(UUID offeringId, String name, LocalDate effectiveFrom, LocalDate effectiveTo) {}
    record MenuEdit(String name, LocalDate effectiveFrom, LocalDate effectiveTo, Long revision) {}
    record Items(Long revision, List<Item> items) {}
    record Item(UUID productId, String displayName, String portionDescription, Integer sortOrder, Boolean enabled) {}
    record Team(UUID contractId, String code, String name, TeamType teamType, Integer headcount,
                String contactName, BigDecimal pricePerDayVnd, UUID previousTeamId) {}

    static <T> T required(T value) {
        if (value == null) {
            throw error(BAD_REQUEST);
        }
        return value;
    }

    static String text(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) {
            throw error(BAD_REQUEST);
        }
        return value.strip();
    }

    static String optional(String value, int max) {
        return value == null || value.isBlank() ? null : text(value, max);
    }

    static String code(String input) {
        String code = text(input, 60).toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9][A-Z0-9_.-]{0,59}")) {
            throw error(BAD_REQUEST);
        }
        return code;
    }

    static BigDecimal amount(BigDecimal value) {
        if (value == null || value.signum() < 0 || value.stripTrailingZeros().scale() > 0
                || value.compareTo(new BigDecimal("9999999999999999999")) > 0) {
            throw error(BAD_REQUEST);
        }
        return value;
    }

    static BigDecimal commission(BigDecimal value) {
        if (value == null || value.signum() < 0 || value.compareTo(BigDecimal.ONE) > 0
                || value.stripTrailingZeros().scale() > 6) {
            throw error(BAD_REQUEST);
        }
        return value;
    }

    static void dateRange(LocalDate from, LocalDate to) {
        if (from == null || to == null || from.isAfter(to) || from.getYear() < 1 || to.getYear() > 9999) {
            throw error(BAD_REQUEST);
        }
    }

    static void contractDates(LocalDate from, LocalDate to) {
        dateRange(from, to);
        if (!to.isAfter(from.plusMonths(3))) {
            throw error(BAD_REQUEST);
        }
    }

    static int positive(Integer value) {
        if (value == null || value < 1) {
            throw error(BAD_REQUEST);
        }
        return value;
    }

    static Integer optionalPositive(Integer value) {
        return value == null ? null : positive(value);
    }

    private CatalogInput() {}
}

