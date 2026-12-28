package com.anvaya;

import com.anvaya.config.http.ApiRequestFilter;
import com.anvaya.config.http.ApiValues;
import com.anvaya.config.http.ApiInputException;
import com.anvaya.config.http.HttpErrors;
import com.anvaya.config.http.JsonConfiguration;
import com.anvaya.config.http.Problems;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
class HttpBoundaryTest {
    private MockMvc mvc;

    record FixtureDto(@NotBlank String amountPaise) {}

    @org.springframework.boot.test.context.TestComponent
    @RestController
    static class FixtureController {
        @PostMapping(value = "/api/v1/fixture", consumes = "application/json")
        FixtureDto receive(@Valid @RequestBody FixtureDto dto) {
            try {
                ApiValues.positive(dto.amountPaise());
            } catch (IllegalArgumentException | ArithmeticException rejected) {
                throw ApiInputException.invalidField("amountPaise");
            }
            return dto;
        }

        @GetMapping("/api/v1/fixture")
        ApiValues.Pagination page(jakarta.servlet.http.HttpServletRequest request) {
            return ApiValues.Pagination.fromQuery(request.getParameterMap(), java.util.Set.of());
        }

        @PostMapping("/api/v1/failure")
        void fail() { throw new IllegalStateException("private implementation detail"); }
    }

    @BeforeEach
    void setup() {
        var builder = new Jackson2ObjectMapperBuilder();
        new JsonConfiguration().strictJson().customize(builder);
        var mapper = builder.build();
        var problems = new Problems(mapper, "https://anvaya.example/problems");
        mvc = MockMvcBuilders.standaloneSetup(new FixtureController())
                .setControllerAdvice(new HttpErrors(problems))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .addFilters(new ApiRequestFilter(problems)).build();
    }

    @Test
    void malformedAndWrongTypeAreSafe400() throws Exception {
        for (String body : new String[]{"{", "{\"amountPaise\":123}", "{\"amountPaise\":\"1\",\"unknown\":true}"}) {
            mvc.perform(post("/api/v1/fixture").contentType("application/json").content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                    .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
                    .andExpect(jsonPath("$.requestId").isString());
        }
    }

    @Test
    void validShapeWithMissingValueIs422() throws Exception {
        mvc.perform(post("/api/v1/fixture").contentType("application/json").content("{}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("amountPaise"));
    }

    @Test
    void unsupportedMediaAndUnexpectedFailureHaveSafeProblems(org.springframework.boot.test.system.CapturedOutput output) throws Exception {
        mvc.perform(post("/api/v1/fixture").contentType("text/plain").content("fixture"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        mvc.perform(post("/api/v1/failure"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private implementation detail"))));
        org.assertj.core.api.Assertions.assertThat(output.getOut())
                .contains("Unexpected API failure type=java.lang.IllegalStateException sqlState=none")
                .doesNotContain("private implementation detail");
    }

    @Test
    void queryAndParsedValueBoundsAreDistinct() throws Exception {
        for (String amount : new String[]{"0", "01", "9223372036854775808", "1.2"}) {
            mvc.perform(post("/api/v1/fixture").contentType("application/json")
                            .content("{\"amountPaise\":\"" + amount + "\"}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(get("/api/v1/fixture"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(25));
        for (String query : new String[]{"page=-1", "size=101", "page=2147483647&size=100",
                "page=01", "page=1&page=2", "unexpected=1"}) {
            mvc.perform(get(java.net.URI.create("/api/v1/fixture?" + query)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        }
    }

    @Test
    void exactDtoStringRoundTrip() throws Exception {
        mvc.perform(post("/api/v1/fixture").contentType("application/json")
                        .content("{\"amountPaise\":\"9223372036854775807\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amountPaise").value("9223372036854775807"));
    }
}
