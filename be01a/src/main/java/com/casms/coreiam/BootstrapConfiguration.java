package com.casms.coreiam;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class BootstrapConfiguration {
    @Bean
    ApplicationRunner isolatedAdminBootstrap(AccountService accountService,
            @Value("${coreiam.bootstrap-admin-username:}") String username,
            @Value("${coreiam.bootstrap-admin-password:}") String password) {
        if (username.isBlank() != password.isBlank()) {
            throw new IllegalStateException("Supply both isolated admin bootstrap settings together");
        }
        return args -> {
            if (!username.isBlank()) {
                accountService.bootstrapAdmin(username, password);
            }
        };
    }
}

