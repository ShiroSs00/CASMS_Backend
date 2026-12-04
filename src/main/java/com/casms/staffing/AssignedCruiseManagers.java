package com.casms.staffing;

/** SQL predicates for task assignment, independent of vessel catalogue ownership. */
public final class AssignedCruiseManagers {
    private AssignedCruiseManagers() {}

    public static String exists(String cruiseId, String userId, String role) {
        return """
                EXISTS (SELECT 1 FROM "CruiseStaff" selected
                    JOIN "User" active_user ON active_user.user_id=selected.user_id AND active_user.status='ACTIVE'
                    JOIN "UserRole" active_user_role ON active_user_role.user_id=selected.user_id AND active_user_role.role='%s'
                    WHERE selected.cruise_id=%s AND selected.user_id=%s
                      AND selected.status='ACTIVE' AND selected.role_in_cruise='%s')
                """.formatted(role, cruiseId, userId, role);
    }
}
