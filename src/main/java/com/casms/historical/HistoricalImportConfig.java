package com.casms.historical;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Getter
@Setter
@Configuration
@Profile("historical-import")
@ConfigurationProperties(prefix = "casms.historical.import")
public class HistoricalImportConfig {

    private boolean enabled = false;
    private String datasetId = "CASMS-HIST-2026-06-11";
    private String mode = "plan";
    private String approvedPlanHash = "";
    private String inputPath = "database/fixtures/historical/CASMS_Historical_Operations_2026_06_11_V4_1.sql";
    private List<String> allowedInputSha256 = new ArrayList<>(List.of(
            "b75f22c951efaaf346146966a81e0ffb41ce1830596f0a0fa6c231d115b9adcc",
            "ac3ccc79ffe1f2fd77e79d2e63c127aa02eaff2a6edbf6b7cd6fba56042df5c1",
            "c710f7ca7a16a578eaf09ca2341895d6236c6714d9694b7f535fcae4a5b39554"
    ));
    private List<String> allowedDbHosts = new ArrayList<>(List.of("localhost", "127.0.0.1"));
    private List<String> allowedDbNamePrefixes = new ArrayList<>(List.of("casms_qa", "casms_uat", "casms_hist"));
    private boolean requireIsolatedMarker = true;
    private boolean externalSideEffectsDisabled = true;

    public void assertSafeQaTarget(String jdbcUrl) {
        if (!enabled) {
            throw new IllegalStateException("Historical import is disabled (casms.historical.import.enabled=false).");
        }
        if (!externalSideEffectsDisabled) {
            throw new IllegalStateException("External side effects MUST be disabled during historical import.");
        }
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:postgresql://")) {
            throw new IllegalStateException("Historical import requires a PostgreSQL JDBC URL.");
        }
        String lower = jdbcUrl.toLowerCase(Locale.ROOT);
        if (lower.contains("db.prisma.io") || lower.contains("supabase.co") || lower.contains("supabase.com")
                || lower.contains("rds.amazonaws.com") || lower.contains("prod")) {
            throw new IllegalStateException("BLOCKED: Production/cloud database target is strictly forbidden for historical import.");
        }
        URI uri = URI.create(jdbcUrl.substring("jdbc:".length()));
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        String dbName = uri.getPath() == null ? "" : uri.getPath().replaceFirst("^/", "").toLowerCase(Locale.ROOT);

        boolean hostAllowed = allowedDbHosts.stream().anyMatch(h -> h.equalsIgnoreCase(host));
        if (!hostAllowed) {
            throw new IllegalStateException("BLOCKED: Database host '" + host + "' is not in QA allowlist " + allowedDbHosts);
        }
        boolean dbAllowed = allowedDbNamePrefixes.stream().anyMatch(p -> dbName.startsWith(p.toLowerCase(Locale.ROOT)));
        if (!dbAllowed) {
            throw new IllegalStateException("BLOCKED: Database name '" + dbName + "' does not match QA prefixes " + allowedDbNamePrefixes);
        }
    }
}
