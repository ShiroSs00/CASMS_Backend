package com.casms.ship.service;

/** Vessel-level scope used by preparation handoff. SQL expressions come from server code. */
public final class ShipManagementScope {
    private ShipManagementScope() {}

    public static String exists(String shipId, String managerPredicate) {
        return """
                EXISTS (
                    SELECT 1 FROM "Ship" vessel JOIN "User" manager ON manager.status='ACTIVE'
                    WHERE vessel.ship_id=%s AND (%s)
                      AND EXISTS (SELECT 1 FROM "UserRole" ur
                                  WHERE ur.user_id=manager.user_id AND ur.role='SHIP_MANAGER')
                      AND (vessel.created_by_ship_manager_id=manager.user_id OR EXISTS (
                          SELECT 1 FROM "CruiseStaff" crew JOIN "Cruise" assigned USING (cruise_id)
                          WHERE assigned.ship_id=vessel.ship_id
                            AND assigned.status NOT IN ('CANCELLED','COMPLETED')
                            AND crew.user_id=manager.user_id AND crew.status='ACTIVE'
                            AND crew.role_in_cruise='SHIP_MANAGER'
                      ))
                )
                """.formatted(shipId, managerPredicate);
    }
}
