package com.casms.ship.repository;

import com.casms.ship.entity.PortCallWindow;

import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PortCallWindowRepository
        extends JpaRepository<PortCallWindow, UUID> {
    List<PortCallWindow> findByPortPortIdOrderByValidFromAsc(UUID portId);
}
