package com.anvaya;

import com.anvaya.config.http.ApiValues;
import com.anvaya.config.http.JsonConfiguration;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.math.BigInteger;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.*;

class HttpFoundationTest {
    record Dto(String id, String amount, int count) {}
    private final ObjectMapper mapper;

    HttpFoundationTest() {
        var builder = new Jackson2ObjectMapperBuilder();
        new JsonConfiguration().strictJson().customize(builder);
        mapper = builder.build();
    }

    @Test
    void exactRoundTrip() throws Exception {
        var dto = new Dto("9007199254740993", "9223372036854775807", 1);
        assertThat(mapper.readValue(mapper.writeValueAsString(dto), Dto.class)).isEqualTo(dto);
        assertThat(ApiValues.positive(dto.id())).isEqualTo(9007199254740993L);
        assertThat(ApiValues.positive(dto.amount())).isEqualTo(Long.MAX_VALUE);
        assertThat(ApiValues.version("0")).isZero();
        assertThat(ApiValues.completionPercent(BigInteger.ONE, BigInteger.valueOf(32))).isEqualTo("3.13");
        assertThat(ApiValues.completionPercent(BigInteger.ZERO, BigInteger.ZERO)).isNull();
        assertThat(ApiValues.aggregate(dto.amount()).multiply(BigInteger.valueOf(500)).toString())
                .isEqualTo("4611686018427387903500");
    }

    @Test
    void rejectsInvalidRepresentations() {
        for (String value : new String[]{"00", "-1", "1.0", "1e2", " 1", "9223372036854775808", "0"}) {
            assertThatThrownBy(() -> ApiValues.positive(value)).isInstanceOf(RuntimeException.class);
        }
        for (String json : new String[]{
                "{\"id\":1,\"amount\":\"1\",\"count\":1}",
                "{\"id\":\"1\",\"id\":\"2\",\"amount\":\"1\",\"count\":1}",
                "{\"id\":\"1\",\"amount\":\"1\",\"count\":\"1\"}",
                "{\"id\":\"1\",\"amount\":\"1\",\"count\":1.2}",
                "{\"id\":\"1\",\"amount\":\"1\",\"count\":1,\"unknown\":true}",
                "{\"id\":\"\\u0000\",\"amount\":\"1\",\"count\":1}",
                "{\"id\":\"\\ud800\",\"amount\":\"1\",\"count\":1}",
                "{\"id\":\"1\",\"amount\":\"1\",\"count\":1} {}"
        }) assertThatThrownBy(() -> mapper.readValue(json, Dto.class)).isInstanceOf(Exception.class);
    }

    @Test
    void validatesPaginationAndDates() {
        assertThat(ApiValues.Pagination.defaults().offset()).isZero();
        assertThat(new ApiValues.Pagination(2, 100).offset()).isEqualTo(200);
        assertThatThrownBy(() -> new ApiValues.Pagination(-1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ApiValues.Pagination(1, 101)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ApiValues.Pagination(Integer.MAX_VALUE, 100)).isInstanceOf(ArithmeticException.class);
        assertThat(ApiValues.date("2024-02-29")).isEqualTo(LocalDate.of(2024, 2, 29));
        assertThatThrownBy(() -> ApiValues.date("2026-02-29")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> ApiValues.uuid("1-1-1-1-1")).isInstanceOf(IllegalArgumentException.class);
        assertThat(ApiValues.uuid("ca865a94-b4b3-4103-8847-c280807b9478").toString())
                .isEqualTo("ca865a94-b4b3-4103-8847-c280807b9478");
        assertThat(ApiValues.instant("2026-12-21T18:30:00Z").atZone(ApiValues.IST).toLocalDate())
                .isEqualTo(LocalDate.of(2026, 12, 22));
    }
}
