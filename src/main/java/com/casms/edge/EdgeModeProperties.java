package com.casms.edge;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "casms.edge")
public class EdgeModeProperties {

    /** "cloud" (default) or "edge". */
    private String deploymentMode = "cloud";

    /** Unique node identifier (e.g., DEMO-SHIP-001 on Edge, CLOUD-CENTRAL on Cloud). */
    private String nodeId = "CLOUD-CENTRAL";

    /** Cloud API base URL when running in Edge mode (e.g. https://fcraft.io.vn/api). */
    private String cloudBaseUrl = "";

    /** Enable background EdgeSyncWorker scheduler. Default false on Cloud. */
    private boolean syncEnabled = false;

    /** Dedicated server-to-server sync credential (never a user JWT, never logged). */
    private String syncToken = "";

    /** Poll interval in milliseconds (default 5s). */
    private long pollIntervalMs = 5000L;

    /** Max events per push/pull batch (default 50). */
    private int batchSize = 50;

    /** Max JSON payload size per HTTP push batch in bytes (default 512 KiB). */
    private int maxBatchBytes = 524288;

    /** HTTP connect timeout in milliseconds (default 5s). */
    private int connectTimeoutMs = 5000;

    /** HTTP read timeout in milliseconds (default 20s). */
    private int readTimeoutMs = 20000;

    /** Max exponential backoff retry delay in seconds (default 300s = 5 min). */
    private int maxRetryDelaySeconds = 300;

    /** Lease duration in seconds before stuck SYNCING events are recovered (default 120s). */
    private int leaseSeconds = 120;

    public boolean isEdgeMode() {
        return "edge".equalsIgnoreCase(deploymentMode);
    }

    public boolean isCloudMode() {
        return !isEdgeMode();
    }
}
