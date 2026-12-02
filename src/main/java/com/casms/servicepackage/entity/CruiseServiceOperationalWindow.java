package com.casms.servicepackage.entity;

import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruiseStop;

import jakarta.persistence.*;

import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * OQ-09 Option B (PO APPROVED): Separate persistence entity for Cruise Service Operational Windows.
 * Represents when a service (scheduled or walk-in) operates during a cruise without requiring
 * physical location/area placement or creating Reservation Slots in ServiceSchedule.
 */
@Getter
@Setter
@Entity
@Table(name = "\"CruiseServiceOperationalWindow\"")
public class CruiseServiceOperationalWindow {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "operational_window_id")
    private UUID operationalWindowId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "cruise_id", nullable = false)
    private Cruise cruise;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "service_id", nullable = false)
    private Service service;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cruise_stop_id")
    private CruiseStop cruiseStop;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Column(name = "required_staff_count", nullable = false)
    private Integer requiredStaffCount = 1;

    @Column(name = "status", nullable = false, length = 20)
    private String status = "ACTIVE";

    @Column(name = "notes", columnDefinition = "text")
    private String notes;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    protected void prePersist() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
        if (status == null) status = "ACTIVE";
        if (requiredStaffCount == null) requiredStaffCount = 1;
    }

    @PreUpdate
    protected void preUpdate() {
        updatedAt = Instant.now();
    }
}
