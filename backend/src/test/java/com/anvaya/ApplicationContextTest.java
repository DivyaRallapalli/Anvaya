package com.anvaya;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Database-independent smoke test; the complete context is exercised against PostgreSQL in PostgreSqlIT.
@ActiveProfiles("test")
@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration,org.springframework.boot.autoconfigure.liquibase.LiquibaseAutoConfiguration"
})
@AutoConfigureMockMvc
@org.springframework.context.annotation.Import({com.anvaya.identity.internal.IdentitySmokeConfiguration.class,
        com.anvaya.participants.internal.ParticipantSmokeConfiguration.class,
        com.anvaya.collections.internal.CollectionSmokeConfiguration.class})
class ApplicationContextTest {
    @org.springframework.test.context.DynamicPropertySource
    static void linkKeys(org.springframework.test.context.DynamicPropertyRegistry registry) {
        com.anvaya.links.internal.TestLinkKeys.configure(registry);
    }

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    org.springframework.jdbc.core.JdbcTemplate jdbc;
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    org.springframework.jdbc.core.simple.JdbcClient jdbcClient;
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    org.springframework.transaction.PlatformTransactionManager transactions;

    @Autowired
    MockMvc mvc;

    @Autowired
    org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping requestMappingHandlerMapping;

    @Test
    void productMappingsMatchImplementationManifest() throws Exception {
        var manifest = new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                java.nio.file.Path.of("../frontend/scripts/api-operations.json").toFile());
        var expected = new java.util.HashSet<String>();
        for (var operation : manifest) {
            if (operation.get("implemented").asBoolean()) {
                expected.add(operation.get("method").asText() + " " + operation.get("path").asText());
            }
        }
        var actual = new java.util.HashSet<String>();
        requestMappingHandlerMapping.getHandlerMethods().keySet().forEach(mapping -> {
            for (var path : mapping.getPatternValues()) {
                if (path.startsWith("/api/v1/")) {
                    for (var method : mapping.getMethodsCondition().getMethods()) actual.add(method + " " + path);
                }
            }
        });
        org.junit.jupiter.api.Assertions.assertEquals(expected, actual);
    }

    @Test
    void contextStartsAndUnknownOperationsAreDenied() throws Exception {
        mvc.perform(get("/api/v1/unknown"))
                .andExpect(status().isForbidden())
                .andExpect(header().exists("X-Request-ID"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));
        mvc.perform(post("/api/v1/unknown")).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/env")).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/health")).andExpect(status().isForbidden());
    }

    @Test
    void oversizedRequestsAreRejectedAndCorrelationIsIndependent() throws Exception {
        var result = mvc.perform(post("/api/v1/unknown").header("X-Request-ID", "client-controlled")
                        .contentType("application/json").content(new byte[262145]))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("REQUEST_TOO_LARGE"))
                .andReturn().getResponse();
        var id = result.getHeader("X-Request-ID");
        assertNotEquals("client-controlled", id);
        org.junit.jupiter.api.Assertions.assertEquals(id,
                new com.fasterxml.jackson.databind.ObjectMapper().readTree(result.getContentAsString()).get("requestId").asText());
    }

    @Test
    void authenticationRateLimitsAndSecurityPrecedence() throws Exception {
        // Default IP budgets apply before account lookup and arbitrary forwarding is ignored.
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/v1/auth/register").with(request -> { request.setRemoteAddr("192.0.2.1"); return request; })
                            .header("Origin", "http://localhost").header("X-Forwarded-For", "198.51.100." + i))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        }
        mvc.perform(post("/api/v1/auth/register").with(request -> { request.setRemoteAddr("192.0.2.1"); return request; })
                        .header("Origin", "http://localhost").header("X-Forwarded-For", "203.0.113.1"))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        for (int i = 0; i < 30; i++) {
            mvc.perform(post("/api/v1/auth/sign-in").with(request -> { request.setRemoteAddr("192.0.2.2"); return request; })
                            .header("Origin", "http://localhost"))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post("/api/v1/auth/sign-in").with(request -> { request.setRemoteAddr("192.0.2.2"); return request; })
                        .header("Origin", "http://localhost"))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        for (int i = 0; i < 60; i++) {
            mvc.perform(get("/api/v1/auth/csrf").with(request -> { request.setRemoteAddr("192.0.2.3"); return request; }))
                    .andExpect(status().isOk());
        }
        mvc.perform(get("/api/v1/auth/csrf").with(request -> { request.setRemoteAddr("192.0.2.3"); return request; }))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        mvc.perform(post("/api/v1/auth/sign-out").header("Origin", "http://localhost"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
        mvc.perform(post("/api/v1/auth/sign-in").header("Origin", "null"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post("/api/v1/auth/sign-in"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post("/api/v1/auth/sign-in").header("Sec-Fetch-Site", "same-origin").queryParam("_csrf", "fixture"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_INVALID"));
    }

}
