package com.casms.coreiam;

import java.lang.reflect.Field;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BeHandoffWave2_20261229UnitTest {

    @Test
    void beW2_01_reconUnallocatedSqlIncludesUnderpaidAndChecksVerifiedTxForOverpaid() throws Exception {
        Field f = ReportingSettlementService.class.getDeclaredField("RECON_UNALLOCATED_CONTRIBUTION_SQL");
        f.setAccessible(true);
        String sql = (String) f.get(null);
        assertThat(sql).contains("'UNDERPAID'");
        assertThat(sql).contains("verified_bank_transaction");
        assertThat(sql).contains("'OVERPAID'");
    }

    @Test
    void beW2_10_loginProgressiveLockoutReturns429AfterFiveConsecutiveFailures() {
        AccountDirectory emptyDir = new AccountDirectory(null) {
            @Override
            Account byName(String username) { return null; }
            @Override
            Account byNormalizedPhone(String phone) { return null; }
        };
        AccountService svc = new AccountService(
                null, emptyDir, new BCryptPasswordEncoder(4), null,
                new IamPolicy(), null, "http://localhost:3000");

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> svc.login("admin", "WrongPass!123", "10.0.0.99"))
                    .isInstanceOf(ResponseStatusException.class)
                    .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        // 6th attempt from same (username, ip) must be throttled with 429
        assertThatThrownBy(() -> svc.login("admin", "WrongPass!123", "10.0.0.99"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        // Different IP is not locked out
        assertThatThrownBy(() -> svc.login("admin", "WrongPass!123", "10.0.0.100"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void beW2_02_resolveRequestDtoHoldsFields() {
        var req = new ReportingSettlementDtos.ReconciliationResolveRequest(
                "Đã hoàn tiền qua ngân hàng", true, "FT263630001");
        assertThat(req.resolutionNote()).isEqualTo("Đã hoàn tiền qua ngân hàng");
        assertThat(req.refundExecuted()).isTrue();
        assertThat(req.refundReference()).isEqualTo("FT263630001");
    }
}
