package com.casms.ship.service;

import com.casms.audit.AuditLog;
import com.casms.audit.AuditRepository;
import com.casms.common.exception.BusinessException;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PassengerChargeCatalogService {
    public enum Traffic { DOMESTIC, INTERNATIONAL }
    public enum Passenger { CRUISE_PASSENGER, LOCAL_TOURIST_PASSAGE }
    public enum Event { ARRIVAL, DEPARTURE }
    public enum SourceKind { PUBLISHED, CONTRACT, INTERNAL_POLICY }

    public record TaxInput(@NotBlank @Pattern(regexp="[A-Z0-9_]{1,80}") String taxCode,
            @NotBlank @Pattern(regexp="[A-Z]{2}") String countryCode,
            @NotBlank @Size(max=200) String nameVi, @NotBlank @Size(max=200) String nameEn,
            @NotNull @DecimalMin("0") @DecimalMax("1") @Digits(integer=1,fraction=6) BigDecimal rate,
            @NotNull LocalDate effectiveFrom, LocalDate effectiveTo, @NotNull Boolean active,
            @NotBlank @Size(max=1500) String sourceRef,
            @NotBlank @Size(max=1500) @Pattern(regexp="https?://[^\\s]+") String sourceUrl,
            @NotBlank @Size(max=4000) String applicabilityNote) {}

    public record FeeInput(@NotNull UUID portId, @NotBlank @Size(max=80) String feeCode,
            @NotBlank @Size(max=200) String nameVi, @NotBlank @Size(max=200) String nameEn,
            @NotNull Traffic trafficScope, @NotNull Passenger passengerScope, @NotNull Event chargeEvent,
            @NotNull @DecimalMin("0") @Digits(integer=15,fraction=4) BigDecimal amount,
            @NotBlank @Pattern(regexp="VND|USD") String currencyCode, @NotNull Boolean vatIncluded,
            @NotNull LocalDate effectiveFrom, LocalDate effectiveTo, @NotNull Boolean active,
            @NotBlank @Size(max=1500) String sourceRef,
            @Size(max=1500) @Pattern(regexp="https?://[^\\s]+") String sourceUrl,
            @NotBlank @Size(max=4000) String applicabilityNote, @NotNull SourceKind sourceKind) {}

    public record Tax(UUID id, TaxInput data, OffsetDateTime updatedAt) {}
    public record Fee(UUID id, FeeInput data, OffsetDateTime updatedAt) {}

    private final JdbcTemplate jdbc;
    private final AuditRepository audit;

    @Transactional(readOnly=true)
    public List<Tax> taxes(String country, String code, LocalDate date, Boolean active) {
        return jdbc.query("""
                SELECT * FROM "TaxRateCatalog"
                WHERE (?::text IS NULL OR country_code=?) AND (?::text IS NULL OR tax_code=?)
                    AND (?::boolean IS NULL OR active=?)
                    AND (?::date IS NULL OR (effective_from<=? AND (effective_to IS NULL OR ?<effective_to)))
                ORDER BY country_code,tax_code,effective_from DESC,tax_rate_id
                """, (rs,n) -> new Tax(rs.getObject("tax_rate_id", UUID.class), new TaxInput(rs.getString("tax_code"),
                rs.getString("country_code"), rs.getString("name_vi"), rs.getString("name_en"), rs.getBigDecimal("rate"),
                rs.getObject("effective_from", LocalDate.class), rs.getObject("effective_to", LocalDate.class),
                rs.getBoolean("active"), rs.getString("source_ref"), rs.getString("source_url"),
                rs.getString("applicability_note")), rs.getObject("updated_at", OffsetDateTime.class)),
                country,country,code,code,active,active,date,date,date);
    }

    @Transactional(readOnly=true)
    public List<Fee> fees(UUID port, String country, Traffic traffic, Passenger passenger, Event event,
            LocalDate date, Boolean active) {
        return fees(port,country,traffic,passenger,event,date,active,null);
    }

    @Transactional(readOnly=true)
    public List<Fee> fees(UUID port, String country, Traffic traffic, Passenger passenger, Event event,
            LocalDate date, Boolean active, String keyword) {
        String search = keyword == null || keyword.isBlank() ? null : keyword.strip();
        var t=traffic==null?null:traffic.name();
        var p=passenger==null?null:passenger.name();
        var e=event==null?null:event.name();
        return jdbc.query("""
                SELECT f.* FROM "PortPassengerFeeCatalog" f JOIN "Port" port USING(port_id)
                LEFT JOIN trip_geography_catalog geography ON geography.kind='COUNTRY'
                    AND geography.code=port.country_code
                WHERE (?::uuid IS NULL OR f.port_id=?) AND (?::text IS NULL OR port.country_code=?)
                    AND (?::text IS NULL OR traffic_scope=?) AND (?::text IS NULL OR passenger_scope=?)
                    AND (?::text IS NULL OR charge_event=?) AND (?::boolean IS NULL OR f.active=?)
                    AND (?::date IS NULL OR (effective_from<=? AND (effective_to IS NULL OR ?<effective_to)))
                    AND (?::text IS NULL OR strpos(lower(concat_ws(' ', port.port_name,port.port_code,
                            port.country_code,geography.label)), lower(?))>0)
                ORDER BY f.port_id,traffic_scope,passenger_scope,charge_event,effective_from DESC,port_fee_id
                """, (rs,n) -> new Fee(rs.getObject("port_fee_id", UUID.class), new FeeInput(rs.getObject("port_id", UUID.class),
                rs.getString("fee_code"), rs.getString("name_vi"), rs.getString("name_en"),
                Traffic.valueOf(rs.getString("traffic_scope")), Passenger.valueOf(rs.getString("passenger_scope")),
                Event.valueOf(rs.getString("charge_event")), rs.getBigDecimal("amount"), rs.getString("currency_code"),
                rs.getBoolean("vat_included"), rs.getObject("effective_from", LocalDate.class),
                rs.getObject("effective_to", LocalDate.class), rs.getBoolean("active"), rs.getString("source_ref"),
                rs.getString("source_url"), rs.getString("applicability_note"),
                SourceKind.valueOf(rs.getString("source_kind"))), rs.getObject("updated_at", OffsetDateTime.class)),
                port,port,country,country,t,t,p,p,e,e,active,active,date,date,date,search,search);
    }

    @Transactional
    public Tax saveTax(UUID id, TaxInput input, UUID actor) {
        dates(input.effectiveFrom(), input.effectiveTo());
        jdbc.execute("LOCK TABLE \"TaxRateCatalog\" IN ROW EXCLUSIVE MODE");
        UUID key=UUID.randomUUID();
        try {
            if (id!=null) {
                lock("TaxRateCatalog","tax_rate_id",id);
                var old=taxes(input.countryCode(),input.taxCode(),null,null).stream()
                        .filter(row->row.id().equals(id)).map(Tax::data).findFirst()
                        .orElseThrow(PassengerChargeCatalogService::versionRequired);
                if (old.effectiveFrom().equals(input.effectiveFrom())) {
                    if (!sameTax(old,input)) throw versionRequired();
                    changePeriod("TaxRateCatalog","tax_rate_id",id,old.effectiveFrom(),old.effectiveTo(),old.active(),
                            input.effectiveTo(),input.active());
                    log(actor,id,"TaxRateCatalog",false);
                    return tax(input,id);
                }
                closeForReplacement("TaxRateCatalog","tax_rate_id",id,old.effectiveFrom(),old.effectiveTo(),
                        old.active(),input.effectiveFrom());
                log(actor,id,"TaxRateCatalog",false);
            }
            jdbc.update("""
                    INSERT INTO "TaxRateCatalog"(tax_code,country_code,name_vi,name_en,rate,effective_from,
                        effective_to,active,source_ref,source_url,applicability_note,tax_rate_id)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
                    """,input.taxCode(),input.countryCode(),input.nameVi(),input.nameEn(),input.rate(),
                    input.effectiveFrom(),input.effectiveTo(),input.active(),input.sourceRef(),input.sourceUrl(),
                    input.applicabilityNote(),key);
        } catch (DataIntegrityViolationException ex) {
            throw convert(ex);
        }
        log(actor,key,"TaxRateCatalog",true);
        return tax(input,key);
    }

    @Transactional
    public Fee saveFee(UUID id, FeeInput input, UUID actor) {
        dates(input.effectiveFrom(), input.effectiveTo());
        if (input.sourceKind()==SourceKind.PUBLISHED && input.sourceUrl()==null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,"PORT_FEE_PUBLISHED_SOURCE_REQUIRED",
                    "Biểu phí công bố cần URL của nguồn công bố.");
        }
        if ("VND".equals(input.currencyCode()) && input.amount().stripTrailingZeros().scale()>0) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "VND_WHOLE_AMOUNT_REQUIRED",
                    "Phí VND phải là số đồng nguyên.");
        }
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM \"Port\" WHERE port_id=?)",
                Boolean.class,input.portId()))) throw missing();
        jdbc.execute("LOCK TABLE \"PortPassengerFeeCatalog\" IN ROW EXCLUSIVE MODE");
        UUID key=UUID.randomUUID();
        try {
            if (id!=null) {
                lock("PortPassengerFeeCatalog","port_fee_id",id);
                var old=fees(input.portId(),null,input.trafficScope(),input.passengerScope(),input.chargeEvent(),null,null)
                        .stream().filter(row->row.id().equals(id)).map(Fee::data).findFirst()
                        .orElseThrow(PassengerChargeCatalogService::versionRequired);
                if (old.effectiveFrom().equals(input.effectiveFrom())) {
                    if (!sameFee(old,input)) throw versionRequired();
                    changePeriod("PortPassengerFeeCatalog","port_fee_id",id,old.effectiveFrom(),old.effectiveTo(),
                            old.active(),input.effectiveTo(),input.active());
                    log(actor,id,"PortPassengerFeeCatalog",false);
                    var changed = fee(input,id);
                    fillInternalGap(changed.data(),actor);
                    return changed;
                }
                closeForReplacement("PortPassengerFeeCatalog","port_fee_id",id,old.effectiveFrom(),old.effectiveTo(),
                        old.active(),input.effectiveFrom());
                log(actor,id,"PortPassengerFeeCatalog",false);
            }
            jdbc.update("""
                    INSERT INTO "PortPassengerFeeCatalog"(port_id,fee_code,name_vi,name_en,traffic_scope,
                        passenger_scope,charge_event,amount,currency_code,vat_included,effective_from,effective_to,
                        active,source_ref,source_url,applicability_note,source_kind,port_fee_id)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """,input.portId(),input.feeCode(),input.nameVi(),input.nameEn(),input.trafficScope().name(),
                    input.passengerScope().name(),input.chargeEvent().name(),input.amount(),input.currencyCode(),
                    input.vatIncluded(),input.effectiveFrom(),input.effectiveTo(),input.active(),input.sourceRef(),
                    input.sourceUrl(),input.applicabilityNote(),input.sourceKind().name(),key);
        } catch (DataIntegrityViolationException ex) {
            throw convert(ex);
        }
        log(actor,key,"PortPassengerFeeCatalog",true);
        var created = fee(input,key);
        fillInternalGap(created.data(),actor);
        return created;
    }

    private void fillInternalGap(FeeInput ended, UUID actor) {
        LocalDate start=ended.active() ? ended.effectiveTo() : ended.effectiveFrom();
        if (start==null || start.isBefore(LocalDate.now(DepartureChargeResolver.VIETNAM))
                || ended.passengerScope()!=Passenger.CRUISE_PASSENGER
                || ended.sourceKind()==SourceKind.INTERNAL_POLICY) return;
        var history=fees(ended.portId(),null,ended.trafficScope(),ended.passengerScope(),ended.chargeEvent(),null,null);
        if (history.stream().anyMatch(row -> row.data().active() && !start.isBefore(row.data().effectiveFrom())
                && (row.data().effectiveTo()==null || start.isBefore(row.data().effectiveTo())))) return;
        var reference=history.stream().map(Fee::data)
                .filter(option -> option.sourceKind()==SourceKind.INTERNAL_POLICY && option.active()
                        && !option.effectiveFrom().isAfter(start))
                .findFirst().orElse(null);
        if (reference==null) return;
        LocalDate next=history.stream().map(Fee::data).filter(FeeInput::active)
                .map(FeeInput::effectiveFrom).filter(date->date.isAfter(start)).min(LocalDate::compareTo).orElse(null);
        var ids=jdbc.queryForList("""
                INSERT INTO "PortPassengerFeeCatalog"(port_id,fee_code,name_vi,name_en,traffic_scope,
                    passenger_scope,charge_event,amount,currency_code,vat_included,effective_from,effective_to,
                    active,source_ref,source_url,applicability_note,source_kind)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,true,?,?,?,'INTERNAL_POLICY')
                ON CONFLICT (port_id,traffic_scope,passenger_scope,charge_event,effective_from) DO NOTHING
                RETURNING port_fee_id
                """,UUID.class,ended.portId(),reference.feeCode(),reference.nameVi(),reference.nameEn(),
                ended.trafficScope().name(),ended.passengerScope().name(),ended.chargeEvent().name(),reference.amount(),
                reference.currencyCode(),reference.vatIncluded(),start,next,reference.sourceRef(),reference.sourceUrl(),
                reference.applicabilityNote());
        ids.forEach(id -> log(actor,id,"PortPassengerFeeCatalog",true));
    }

    private Tax tax(TaxInput input, UUID id) {
        return taxes(input.countryCode(),input.taxCode(),null,null).stream().filter(row->row.id().equals(id))
                .findFirst().orElseThrow();
    }

    private Fee fee(FeeInput input, UUID id) {
        return fees(input.portId(),null,input.trafficScope(),input.passengerScope(),input.chargeEvent(),null,null)
                .stream().filter(row->row.id().equals(id)).findFirst().orElseThrow();
    }

    private void lock(String table, String key, UUID id) {
        if (jdbc.queryForList("SELECT " + key + " FROM \"" + table + "\" WHERE " + key + "=? FOR UPDATE",
                UUID.class,id).isEmpty()) throw missing();
    }

    private void closeForReplacement(String table, String key, UUID id, LocalDate from, LocalDate oldEnd,
            boolean active, LocalDate nextFrom) {
        if (!nextFrom.isAfter(from) || nextFrom.isBefore(LocalDate.now(DepartureChargeResolver.VIETNAM))) {
            throw versionRequired();
        }
        if (oldEnd==null || nextFrom.isBefore(oldEnd)) updatePeriod(table,key,id,nextFrom,active);
    }

    private void changePeriod(String table, String key, UUID id, LocalDate from, LocalDate before, boolean oldActive,
            LocalDate requestedEnd, boolean active) {
        LocalDate today=LocalDate.now(DepartureChargeResolver.VIETNAM);
        if (!active && oldActive && from.isBefore(today)) {
            if (before==null || today.isBefore(before)) updatePeriod(table,key,id,today,true);
            return;
        }
        if (from.isBefore(today)
                && (active!=oldActive || !java.util.Objects.equals(requestedEnd,before)
                    && (requestedEnd==null || requestedEnd.isBefore(today) || before!=null && before.isBefore(today)))) {
            throw versionRequired();
        }
        if (oldActive!=active || !java.util.Objects.equals(requestedEnd,before)) {
            updatePeriod(table,key,id,requestedEnd,active);
        }
    }

    private void updatePeriod(String table, String key, UUID id, LocalDate end, boolean active) {
        jdbc.update("UPDATE \"" + table + "\" SET effective_to=?,active=?,updated_at=now() WHERE " + key + "=?",
                end,active,id);
    }

    private static boolean sameTax(TaxInput old, TaxInput input) {
        return old.rate().compareTo(input.rate())==0 && old.nameVi().equals(input.nameVi())
                && old.nameEn().equals(input.nameEn()) && old.sourceRef().equals(input.sourceRef())
                && old.sourceUrl().equals(input.sourceUrl()) && old.applicabilityNote().equals(input.applicabilityNote());
    }

    private static boolean sameFee(FeeInput old, FeeInput input) {
        return old.amount().compareTo(input.amount())==0 && old.feeCode().equals(input.feeCode())
                && old.nameVi().equals(input.nameVi()) && old.nameEn().equals(input.nameEn())
                && old.currencyCode().equals(input.currencyCode()) && old.vatIncluded().equals(input.vatIncluded())
                && old.sourceKind()==input.sourceKind() && old.sourceRef().equals(input.sourceRef())
                && java.util.Objects.equals(old.sourceUrl(),input.sourceUrl())
                && old.applicabilityNote().equals(input.applicabilityNote());
    }

    private static BusinessException versionRequired() {
        return new BusinessException(HttpStatus.CONFLICT,"CHARGE_NEW_EFFECTIVE_VERSION_REQUIRED",
                "Tạo phiên bản hiệu lực mới để thay đổi cấu hình đã lưu.");
    }

    private static void dates(LocalDate from, LocalDate to) {
        if (to!=null && !from.isBefore(to)) throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                "CHARGE_EFFECTIVE_PERIOD_INVALID","Ngày hết hiệu lực phải sau ngày bắt đầu.");
    }

    private static BusinessException missing() {
        return new BusinessException(HttpStatus.NOT_FOUND,"CHARGE_CATALOG_RECORD_NOT_FOUND",
                "Không tìm thấy cấu hình hoặc cảng.");
    }

    private static BusinessException convert(DataIntegrityViolationException ex) {
        if (ex.getMostSpecificCause() instanceof java.sql.SQLException sql
                && List.of("23505", "23P01").contains(sql.getSQLState())) {
            return new BusinessException(HttpStatus.CONFLICT,"CHARGE_EFFECTIVE_PERIOD_OVERLAP",
                    "Phạm vi và khoảng hiệu lực trùng cấu hình đã có.");
        }
        throw ex;
    }

    private void log(UUID actor, UUID id, String type, boolean create) {
        var event=new AuditLog();
        event.setActorUserId(actor);
        event.setEntityId(id);
        event.setEntityType(type);
        event.setAction(create?"CREATE":"UPDATE");
        event.setResult("SUCCESS");
        audit.save(event);
    }
}
