package com.casms.edge;

/**
 * Thread-local guard preventing echo outbox events when applying remote sync events
 * (Cloud-to-Edge or Edge-to-Cloud) inside a local transaction.
 */
public final class EdgeSyncContext {
    private static final ThreadLocal<Boolean> APPLYING_REMOTE = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private EdgeSyncContext() {}

    public static boolean isApplyingRemoteEvent() {
        return Boolean.TRUE.equals(APPLYING_REMOTE.get());
    }

    public static <T> T runAsRemoteApply(java.util.function.Supplier<T> action) {
        Boolean prev = APPLYING_REMOTE.get();
        APPLYING_REMOTE.set(Boolean.TRUE);
        try {
            return action.get();
        } finally {
            if (Boolean.TRUE.equals(prev)) {
                APPLYING_REMOTE.set(Boolean.TRUE);
            } else {
                APPLYING_REMOTE.remove();
            }
        }
    }

    public static void runAsRemoteApply(Runnable action) {
        runAsRemoteApply(() -> {
            action.run();
            return null;
        });
    }
}
