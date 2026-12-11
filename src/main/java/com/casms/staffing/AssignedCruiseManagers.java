package com.casms.staffing;

/** SQL predicates for task assignment, independent of vessel catalogue ownership. */
public final class AssignedCruiseManagers {
    private AssignedCruiseManagers() {}

    public static String exists(String cruiseId, String userId, String role) {
        return """
                EXISTS (SELECT 1 FROM "CruiseStaff" selected
                    JOIN "User" active_user ON active_user.user_id=selected.user_id AND active_user.status='ACTIVE'
                    JOIN "Employee" active_employee ON active_employee.user_id=selected.user_id AND active_employee.status='ACTIVE'
                    JOIN "UserRole" active_user_role ON active_user_role.user_id=selected.user_id AND active_user_role.role='%s'
                    WHERE selected.cruise_id=%s AND selected.user_id=%s
                      AND selected.status='ACTIVE' AND selected.role_in_cruise='%s'
                      AND NOT EXISTS (SELECT 1 FROM "UserRole" adm WHERE adm.user_id=selected.user_id AND adm.role='ADMIN'))
                """.formatted(role, cruiseId, userId, role);
    }

    /** Canonical workflow dossiers require the assigned OPERATIONS_MANAGER. */
    public static String reviewScope(String cruiseId, String userId) {
        return """
                (NOT EXISTS (SELECT 1 FROM "StaffingRequest" assigned_workflow
                    WHERE assigned_workflow.cruise_id=%s AND assigned_workflow.workflow_version='V3'
                      AND assigned_workflow.status NOT IN ('CANCELLED','RETURNED'))
                 OR %s)
                """.formatted(cruiseId, exists(cruiseId, userId, "OPERATIONS_MANAGER"));
    }

    public static boolean mayReadReceivedDossier(org.springframework.jdbc.core.JdbcTemplate jdbc,
            java.util.UUID cruiseId, java.util.UUID actorId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "CruisePlanReview" r WHERE r.cruise_id=?
                    AND r.submitted_at IS NOT NULL
                    AND r.status IN ('SUBMITTED','APPROVED','REJECTED','REVISION_REQUESTED') AND %s)
                """.formatted(reviewScope("r.cruise_id", "?")), Boolean.class, cruiseId, actorId));
    }

    public static boolean isCruiseCoordinator(org.springframework.jdbc.core.JdbcTemplate jdbc,
            java.util.UUID cruiseId, java.util.UUID actorId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "Cruise" WHERE cruise_id=? AND preparation_coordinator_id=?)
                """, Boolean.class, cruiseId, actorId));
    }
}
