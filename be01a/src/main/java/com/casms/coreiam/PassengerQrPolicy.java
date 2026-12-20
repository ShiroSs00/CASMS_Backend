package com.casms.coreiam;

/** Only active operational voyages may issue or rotate passenger credentials. */
final class PassengerQrPolicy {
    private PassengerQrPolicy() {}

    static boolean activeVoyage(String status) {
        return "APPROVED".equals(status) || "IN_PROGRESS".equals(status);
    }
}
