package com.casms.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingRepository;
import com.casms.identity.entity.User;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Port;
import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.PortRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@EnabledIfEnvironmentVariable(named="CASMS_TEST_POSTGRES_URL", matches="jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms_booking_finance_20261128.*")
@SpringBootTest(properties={"spring.datasource.url=${CASMS_TEST_POSTGRES_URL}","spring.flyway.url=${CASMS_TEST_POSTGRES_URL}"})
@Transactional
class InvoiceAdjustmentPostgresTest {
    @Autowired BookingRepository bookings;
    @Autowired UserRepository users;
    @Autowired CruiseRepository cruises;
    @Autowired PortRepository ports;
    @Autowired InvoiceService invoices;
    @Autowired JdbcTemplate jdbc;
    UUID invoiceId;

    @BeforeEach void seed() {
        var port=new Port(); port.setPortCode("QA"+UUID.randomUUID().toString().substring(0,6));
        port.setPortName("QA invoice adjustment"); port.setCountryCode("VN");
        port.setTimeZoneId("Asia/Ho_Chi_Minh"); port.setStatus(PortStatus.ACTIVE); port=ports.save(port);
        var cruise=new Cruise(); cruise.setCruiseCode("QA"+UUID.randomUUID().toString().substring(0,8));
        cruise.setCruiseName("Isolated invoice QA"); cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDepartureDatetime(Instant.now().plusSeconds(864000)); cruise.setReturnDatetime(Instant.now().plusSeconds(1036800));
        cruise.setDeparturePort(port); cruise.setReturnPort(port); cruise.setStatus(CruiseStatus.DRAFT); cruise=cruises.save(cruise);
        var user=new User(); user.setUsername("qa-invoice-"+UUID.randomUUID()); user.setPasswordHash("test-only-unused"); user.setStatus(UserStatus.ACTIVE); user=users.save(user);
        var booking=new Booking(); booking.setCruise(cruise); booking.setBookedByUser(user);
        booking.setBookingReference("QA-INVOICE-"+UUID.randomUUID()); booking.setBookingStatus(BookingStatus.Confirmed);
        booking.setCurrency("VND"); booking.setAgreedFareAmount(new BigDecimal("1000000")); booking.setRequiredDepositAmount(new BigDecimal("1000000"));
        booking=bookings.saveAndFlush(booking); invoiceId=invoices.generateBookingInvoice(booking.getBookingId()).getInvoiceId();
    }

    @Test void refundAdjustmentPersistsSignedLineAndBalancedSnapshot() {
        var result=invoices.generateAdjustmentInvoice(invoiceId,new BigDecimal("250000"),"Local QA refund");
        assertEquals(0,result.getSnapshotTotalAmount().compareTo(new BigDecimal("750000")));
        assertEquals(2,result.getLines().size());
        assertEquals(0,jdbc.queryForObject("SELECT sum(total_amount_snapshot) FROM \"InvoiceLine\" WHERE invoice_id=?",BigDecimal.class,result.getInvoiceId()).compareTo(result.getSnapshotTotalAmount()));
    }

    @Test void ordinaryInvoiceCannotContainAReversal() {
        assertThrows(DataIntegrityViolationException.class,()->jdbc.update("""
                INSERT INTO "InvoiceLine"(invoice_line_id,invoice_id,line_no,description_snapshot,quantity_snapshot,
                    base_amount_snapshot,tax_amount_snapshot,total_amount_snapshot)
                VALUES (gen_random_uuid(),?,2,'invalid ordinary reversal',1,-1,0,-1)
                """,invoiceId));
    }

    @Test void reversalCannotBeReclassifiedAsOrdinaryInvoice() {
        var result=invoices.generateAdjustmentInvoice(invoiceId,new BigDecimal("250000"),"Local QA refund");
        assertThrows(DataIntegrityViolationException.class,()->jdbc.update(
                "UPDATE \"Invoice\" SET document_type='BookingInvoice' WHERE invoice_id=?",result.getInvoiceId()));
    }
}
