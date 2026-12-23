package com.anvaya.identity.internal;

import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration(proxyBeanMethods = false)
class PasswordConfiguration {
    @Bean
    PasswordEncoder passwordEncoder() {
        String version = "argon2id-v1";
        return new DelegatingPasswordEncoder(version, Map.of(version,
                new Argon2PasswordEncoder(16, 32, 1, 65536, 3)));
    }
}
