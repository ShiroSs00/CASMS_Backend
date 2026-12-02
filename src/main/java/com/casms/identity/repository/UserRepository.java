package com.casms.identity.repository;

import com.casms.identity.entity.User;
import com.casms.identity.enums.UserStatus;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.Collection;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID> {
    interface EmployeeNameProjection {
        UUID getUserId();
        String getFullName();
    }

    Optional<User> findByUsername(String username);

    Optional<User> findByEmail(String email);

    @Query("select u from User u where lower(trim(u.email)) = :email")
    Optional<User> findByNormalizedEmail(@Param("email") String email);

    boolean existsByUsername(String username);

    boolean existsByEmail(String email);

    @Query(value = "SELECT user_id FROM \"User\" WHERE user_id = :id FOR NO KEY UPDATE", nativeQuery = true)
    Optional<UUID> lockForStaffAssignment(@Param("id") UUID id);

    List<User> findByStatus(UserStatus status);

    @Query(value = "SELECT user_id AS \"userId\", full_name AS \"fullName\" FROM \"Employee\" WHERE user_id IN (:ids)", nativeQuery = true)
    List<EmployeeNameProjection> findEmployeeNames(@Param("ids") Collection<UUID> ids);

    @Query(value = "SELECT full_name FROM \"Employee\" WHERE user_id = :id", nativeQuery = true)
    Optional<String> findEmployeeName(@Param("id") UUID id);
}
