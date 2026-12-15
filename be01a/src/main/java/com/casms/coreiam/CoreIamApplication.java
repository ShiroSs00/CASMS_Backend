package com.casms.coreiam;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
public class CoreIamApplication {
    public static void main(String[] args) {
        SpringApplication.run(CoreIamApplication.class, args);
    }

    @Bean
    Clock catalogClock() {
        return Clock.system(CatalogTime.BUSINESS_ZONE);
    }
}

