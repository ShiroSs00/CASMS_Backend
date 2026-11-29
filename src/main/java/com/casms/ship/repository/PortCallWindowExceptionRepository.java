package com.casms.ship.repository;

import com.casms.ship.entity.PortCallWindowException;

import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PortCallWindowExceptionRepository
        extends JpaRepository<
                PortCallWindowException, UUID> {
    List<PortCallWindowException> findByPortPortIdOrderByValidFromAsc(UUID portId);
}
