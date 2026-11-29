package com.casms.ship.entity;

import com.casms.ship.dto.PortFacts;
import com.casms.ship.dto.PortWindowContract.Check;
import com.casms.ship.enums.CruiseStopArrivalMethod;
import com.casms.ship.enums.CruiseStopCallType;
import com.casms.ship.enums.CruiseStopStatus;

import jakarta.persistence.*;

import lombok.Getter;
import lombok.Setter;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(
        name = "\"CruiseStop\"",
        uniqueConstraints = @UniqueConstraint(columnNames = {"itinerary_id", "stop_order"}))
public class CruiseStop {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "cruise_stop_id")
    private UUID cruiseStopId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "port_facts", columnDefinition = "jsonb")
    private PortFacts portFacts;

    @Column(name = "source_stop_id")
    private UUID sourceStopId;

    @OneToMany(mappedBy = "stop", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sequence ASC")
    private List<CruiseDestinationVisit> visits = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "port_window_evidence", columnDefinition = "jsonb")
    private List<Check> portWindowEvidence;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "itinerary_id", nullable = false)
    private Itinerary itinerary;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "arrival_itinerary_day_id", nullable = false)
    private ItineraryDay arrivalItineraryDay;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "departure_itinerary_day_id", nullable = false)
    private ItineraryDay departureItineraryDay;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "port_id", nullable = false)
    private Port port;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "destination_id")
    private Destination destination;

    @Column(name = "stop_order", nullable = false)
    private Integer stopOrder;

    @Column(name = "planned_arrival", nullable = false)
    private Instant plannedArrival;

    @Column(name = "planned_departure", nullable = false)
    private Instant plannedDeparture;

    @Column(name = "disembarkation_starts_at")
    private Instant disembarkationStartsAt;

    @Column(name = "disembarkation_minutes")
    private Integer disembarkationMinutes;

    @Column(name = "disembarkation_planned_arrival")
    private Instant disembarkationPlannedArrival;

    @Column(name = "disembarkation_revision", nullable = false)
    private long disembarkationRevision;

    public Instant validDisembarkationStart() {
        return disembarkationStartsAt != null && plannedArrival != null && plannedDeparture != null
                && plannedArrival.equals(disembarkationPlannedArrival)
                && disembarkationMinutes != null && disembarkationMinutes > 0
                && !disembarkationStartsAt.isBefore(plannedArrival)
                && !disembarkationStartsAt.plusSeconds(disembarkationMinutes * 60L).isAfter(plannedDeparture)
                ? disembarkationStartsAt : null;
    }

    @Column(name = "actual_arrival")
    private Instant actualArrival;

    @Column(name = "actual_departure")
    private Instant actualDeparture;

    @Enumerated(EnumType.STRING)
    @Column(name = "call_type", nullable = false)
    private CruiseStopCallType callType;

    @Enumerated(EnumType.STRING)
    @Column(name = "arrival_method")
    private CruiseStopArrivalMethod arrivalMethod;

    @Column(name = "all_aboard_time")
    private Instant allAboardTime;

    @Column(name = "tender_transfer_minutes")
    private Integer tenderTransferMinutes;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private CruiseStopStatus status;

    @Column(name = "cancellation_reason", length = 500)
    private String cancellationReason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "substituted_by_stop_id")
    private CruiseStop substitutedByStop;

    @Column(name = "port_agency_name", length = 200)
    private String portAgencyName;

    @Column(name = "berth_identifier", length = 100)
    private String berthIdentifier;

    @Column(name = "port_contact_name", length = 200)
    private String portContactName;

    @Column(name = "port_contact_role", length = 100)
    private String portContactRole;

    @Column(name = "port_contact_phone", length = 50)
    private String portContactPhone;

    @Column(name = "port_contact_email", length = 255)
    private String portContactEmail;

    @Column(name = "port_contact_responsibility", length = 500)
    private String portContactResponsibility;

    @Column(name = "notes", length = 1000)
    private String notes;

    @Column(name = "coordination_status", length = 50)
    private String coordinationStatus = "NOT_STARTED";

    @Column(name = "coordination_deadline")
    private Instant coordinationDeadline;

    @Column(name = "dossier_reference", length = 100)
    private String dossierReference;

    @Column(name = "official_clearance_reference", length = 100)
    private String officialClearanceReference;

    @Column(name = "clearance_authority", length = 150)
    private String clearanceAuthority;

    @Column(name = "sequence_change_reason", length = 500)
    private String sequenceChangeReason;
}
