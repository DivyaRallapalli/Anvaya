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
class ApplicationContextTest {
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
}
