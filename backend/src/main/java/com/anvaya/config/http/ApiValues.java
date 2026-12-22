package com.anvaya.config.http;

import java.math.BigInteger;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.Set;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

/** Explicit string conversions at DTO boundaries. Domain values remain exact integers. */
public final class ApiValues {
    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private ApiValues() {}

    public static BigInteger aggregate(String value) {
        if (value == null || !value.matches("0|[1-9][0-9]*")) {
            throw new IllegalArgumentException("Expected canonical nonnegative decimal");
        }
        return new BigInteger(value);
    }

    public static long version(String value) {
        if (value == null || value.length() > 19) {
            throw new IllegalArgumentException("Invalid BIGINT");
        }
        return aggregate(value).longValueExact();
    }

    public static long positive(String value) {
        long result = version(value);
        if (result == 0) throw new IllegalArgumentException("Expected positive value");
        return result;
    }

    public static UUID uuid(String value) {
        UUID result = UUID.fromString(value);
        if (!result.toString().equals(value)) throw new IllegalArgumentException("Invalid UUID");
        return result;
    }

    public static LocalDate date(String value) {
        if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new IllegalArgumentException("Invalid date");
        LocalDate result = LocalDate.parse(value);
        if (result.getYear() == 0) throw new IllegalArgumentException("Invalid year");
        return result;
    }

    public static Instant instant(String value) {
        if (!value.endsWith("Z")) throw new IllegalArgumentException("Expected UTC timestamp");
        return Instant.parse(value);
    }

    public static String completionPercent(BigInteger paid, BigInteger expected) {
        if (paid.signum() < 0 || expected.signum() < 0 || paid.compareTo(expected) > 0) {
            throw new IllegalArgumentException("Invalid totals");
        }
        if (expected.signum() == 0) return null;
        return new BigDecimal(paid).multiply(BigDecimal.valueOf(100))
                .divide(new BigDecimal(expected), 2, RoundingMode.HALF_UP).toPlainString();
    }

    public record Pagination(int page, int size) {
        public Pagination {
            if (page < 0 || size < 1 || size > 100) throw new IllegalArgumentException("Invalid pagination");
            Math.multiplyExact(page, size);
        }
        public int offset() { return page * size; }
        public static Pagination defaults() { return new Pagination(0, 25); }

        public static Pagination fromQuery(Map<String, String[]> parameters, Set<String> otherAllowed) {
            for (var entry : parameters.entrySet()) {
                if ((!Set.of("page", "size").contains(entry.getKey()) && !otherAllowed.contains(entry.getKey()))
                        || entry.getValue().length != 1) throw ApiInputException.malformed();
            }
            try {
                return new Pagination(queryInteger(parameters, "page", 0), queryInteger(parameters, "size", 25));
            } catch (IllegalArgumentException | ArithmeticException rejected) {
                throw ApiInputException.malformed();
            }
        }

        private static int queryInteger(Map<String, String[]> parameters, String name, int fallback) {
            if (!parameters.containsKey(name)) return fallback;
            String value = parameters.get(name)[0];
            if (!value.matches("0|[1-9][0-9]*")) throw new IllegalArgumentException("Invalid query integer");
            return Integer.parseInt(value);
        }
    }
}
