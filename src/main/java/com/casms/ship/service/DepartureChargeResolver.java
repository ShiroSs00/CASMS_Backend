package com.casms.ship.service;

import com.casms.common.exception.ResourceNotFoundException;
import com.casms.ship.service.PassengerChargeCatalogService.Event;
import com.casms.ship.service.PassengerChargeCatalogService.Fee;
import com.casms.ship.service.PassengerChargeCatalogService.Passenger;
import com.casms.ship.service.PassengerChargeCatalogService.Tax;
import com.casms.ship.service.PassengerChargeCatalogService.SourceKind;
import com.casms.ship.service.PassengerChargeCatalogService.Traffic;
import com.casms.ship.util.PortTimeZoneHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DepartureChargeResolver {
    public static final String SUPPORTED_TAX = "VAT_CRUISE_FARE_EXCLUSIVE";
    public static final String SUPPORTED_INTERNATIONAL_TAX = "VAT_CRUISE_INTL_FARE_EXCLUSIVE";
    private static final String INTERNAL_FEE_VAT = "VAT_STANDARD";
    static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private final JdbcTemplate jdbc;
    private final PassengerChargeCatalogService catalog;

    record Passage(UUID stopId, UUID portId, String portCode, String portName, String countryCode, String timeZone,
            Event event, OffsetDateTime time, String source) {
        LocalDate date() {
            return time.atZoneSameInstant(PortTimeZoneHelper.resolveZone(timeZone)).toLocalDate();
        }
    }
    public record FeeLine(UUID stopId, UUID portId, String portCode, String portName, Event event, LocalDate effectiveOn,
            Fee tariff, BigDecimal feeTaxAmount, BigDecimal payableAmount) {}
    public record Blocker(String code, UUID portId, String portCode, String portName, Event event,
            LocalDate effectiveOn, String reason) {}
    public record Resolution(Traffic trafficScope, Passenger passengerScope, String currency, Tax tax, Tax internalFeeTax,
            List<FeeLine> fees, BigDecimal totalFeePerPassenger, List<Blocker> blockers) {
        public boolean ready() { return blockers.isEmpty(); }
    }

    @Transactional(readOnly=true)
    public Resolution resolve(UUID cruiseId) {
        return resolve(cruiseId, LocalDate.now(VIETNAM));
    }

    @Transactional(readOnly=true)
    public Resolution resolve(UUID cruiseId, LocalDate asOfDate) {
        var movements = jdbc.query("""
                WITH voyage AS (SELECT * FROM "Cruise" WHERE cruise_id=?), stops AS (
                    SELECT s.* FROM "CruiseStop" s JOIN "Itinerary" i USING(itinerary_id)
                    JOIN voyage c ON c.cruise_id=i.cruise_id
                    WHERE s.status NOT IN ('OMITTED','SUBSTITUTED')
                ), passages AS (
                    SELECT NULL::uuid stop_id,c.departure_port_id port_id,'DEPARTURE' event,
                        c.departure_datetime occurred,'START' source,c.sale_currency currency
                    FROM voyage c
                    UNION ALL
                    SELECT NULL::uuid,c.return_port_id,'ARRIVAL',c.return_datetime,'END',c.sale_currency FROM voyage c
                    UNION ALL
                    SELECT s.cruise_stop_id,s.port_id,'ARRIVAL',COALESCE(s.actual_arrival,s.planned_arrival),'CALL',c.sale_currency
                    FROM stops s CROSS JOIN voyage c
                    WHERE NOT (s.port_id=c.departure_port_id AND s.planned_arrival<=c.departure_datetime
                                AND s.planned_departure>=c.departure_datetime)
                      AND NOT (s.port_id=c.return_port_id AND s.planned_arrival<=c.return_datetime
                                AND s.planned_departure>=c.return_datetime)
                    UNION ALL
                    SELECT s.cruise_stop_id,s.port_id,'DEPARTURE',COALESCE(s.actual_departure,s.planned_departure),'CALL',c.sale_currency
                    FROM stops s CROSS JOIN voyage c
                    WHERE NOT (s.port_id=c.departure_port_id AND s.planned_arrival<=c.departure_datetime
                                AND s.planned_departure>=c.departure_datetime)
                      AND NOT (s.port_id=c.return_port_id AND s.planned_arrival<=c.return_datetime
                                AND s.planned_departure>=c.return_datetime)
                )
                SELECT v.*,p.port_code,p.port_name,trim(p.country_code) country_code,p.time_zone_id
                FROM passages v JOIN "Port" p USING(port_id)
                ORDER BY v.occurred,v.source,v.stop_id,v.event
                """, (rs,n)->new Movement(new Passage(rs.getObject("stop_id",UUID.class),rs.getObject("port_id",UUID.class),
                rs.getString("port_code"),rs.getString("port_name"),rs.getString("country_code"),
                rs.getString("time_zone_id"),Event.valueOf(rs.getString("event")),
                rs.getObject("occurred",OffsetDateTime.class),rs.getString("source")),rs.getString("currency")),cruiseId);
        if (movements.isEmpty()) throw new ResourceNotFoundException("Cruise",cruiseId);
        String currency=movements.getFirst().currency();
        var passages=movements.stream().map(Movement::passage).toList();
        String country=passages.stream().filter(p->"START".equals(p.source())).findFirst().orElseThrow().countryCode();
        var traffic=passages.stream().allMatch(p->country.equals(p.countryCode()))?Traffic.DOMESTIC:Traffic.INTERNATIONAL;
        var blockers=new ArrayList<Blocker>();
        var fees=new ArrayList<FeeLine>();
        var date = asOfDate != null ? asOfDate : LocalDate.now(VIETNAM);
        Tax tax=null;
        if ("VN".equals(country)) {
            String farePolicy = traffic==Traffic.DOMESTIC ? SUPPORTED_TAX : SUPPORTED_INTERNATIONAL_TAX;
            var matches=catalog.taxes(country,farePolicy,date,true);
            if (matches.size()==1) tax=matches.getFirst();
        }
        Tax internalFeeTax=null;
        if (tax==null) blockers.add(new Blocker("TAX_CATALOG_POLICY_MISSING",null,null,null,null,date,
                "Cần chính sách thuế có căn cứ cho biểu giá trọn gói chưa bao gồm VAT. " +
                "Không suy ra thuế suất từ hành trình quốc tế hoặc danh mục thuế suất tham chiếu."));
        BigDecimal total=BigDecimal.ZERO;
        boolean allFeesResolved=true;
        for (var passage:passages) {
            var matches=catalog.fees(passage.portId(),null,traffic,Passenger.CRUISE_PASSENGER,passage.event(),
                    passage.date(),true);
            if (matches.size()!=1) {
                allFeesResolved=false;
                blockers.add(blocker(passage,matches.isEmpty()?"PORT_PASSENGER_FEE_MISSING":"PORT_PASSENGER_FEE_AMBIGUOUS",
                        "Thiếu một biểu phí có hiệu lực đúng cảng, lượt qua cảng và đối tượng khách cruise."));
                continue;
            }
            var fee=matches.getFirst();
            BigDecimal feeTax=null;
            BigDecimal payable=null;
            if (!currency.equals(fee.data().currencyCode())) {
                blockers.add(blocker(passage,"PORT_FEE_CURRENCY_UNSUPPORTED",
                        "Biểu phí không cùng đơn vị tiền tệ của chuyến và chưa có tỷ giá được phép áp dụng."));
            } else if (fee.data().vatIncluded() || fee.data().amount().signum()==0) {
                feeTax=BigDecimal.ZERO;
                payable=fee.data().amount();
            } else if (fee.data().sourceKind()==SourceKind.INTERNAL_POLICY && "VN".equals(country)) {
                if (internalFeeTax==null) {
                    var applicable=catalog.taxes("VN",INTERNAL_FEE_VAT,date,true);
                    if (applicable.size()==1) internalFeeTax=applicable.getFirst();
                }
                if (internalFeeTax==null) {
                    blockers.add(blocker(passage,"INTERNAL_PORT_FEE_TAX_POLICY_MISSING",
                            "Chưa có thuế VAT mức chuẩn hiệu lực để tính khoản thu nội bộ CASMS."));
                } else {
                    feeTax=fee.data().amount().multiply(internalFeeTax.data().rate())
                            .setScale("VND".equals(currency)?0:4,RoundingMode.HALF_UP);
                    payable=fee.data().amount().add(feeTax);
                }
            } else {
                blockers.add(blocker(passage,"PORT_FEE_VAT_UNSUPPORTED",
                        "Biểu phí chưa gồm VAT cần căn cứ và phương pháp tính thuế riêng."));
            }
            fees.add(new FeeLine(passage.stopId(),passage.portId(),passage.portCode(),passage.portName(),
                    passage.event(),passage.date(),fee,feeTax,payable));
            if (payable==null) allFeesResolved=false;
            else total=total.add(payable);
        }
        return new Resolution(traffic,Passenger.CRUISE_PASSENGER,currency,tax,internalFeeTax,List.copyOf(fees),
                allFeesResolved?total:null,List.copyOf(blockers));
    }

    private static Blocker blocker(Passage passage,String code,String reason) {
        return new Blocker(code,passage.portId(),passage.portCode(),passage.portName(),passage.event(),passage.date(),reason);
    }

    private record Movement(Passage passage,String currency) {}
}
