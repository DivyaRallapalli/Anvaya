package com.anvaya.identity.internal;

import com.anvaya.identity.api.IdentityRejection;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

import static com.anvaya.identity.api.IdentityRejection.Reason.*;

final class IdentityPolicy {
    private static final String WHITE_SPACE = "[\\x{0009}-\\x{000D}\\x{0020}\\x{0085}\\x{00A0}\\x{1680}\\x{2000}-\\x{200A}\\x{2028}\\x{2029}\\x{202F}\\x{205F}\\x{3000}]";
    private static final Pattern TRIM = Pattern.compile("^" + WHITE_SPACE + "+|" + WHITE_SPACE + "+$");
    private static final String ATOM = "[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+";
    private static final Pattern LOCAL = Pattern.compile(ATOM + "(?:\\." + ATOM + ")*");
    private static final Pattern LABEL = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?");

    static String email(String input) {
        if (input == null) throw new IdentityRejection(VALIDATION_FAILED, "email");
        String value = trim(input);
        int at = value.lastIndexOf('@');
        if (value.length() > 254 || at < 1 || at > 64 || !LOCAL.matcher(value.substring(0, at)).matches()) {
            throw new IdentityRejection(VALIDATION_FAILED, "email");
        }
        String domain = value.substring(at + 1);
        if (domain.length() > 253 || !domain.contains(".") || java.util.Arrays.stream(domain.split("\\.", -1))
                .anyMatch(label -> !LABEL.matcher(label).matches())) {
            throw new IdentityRejection(VALIDATION_FAILED, "email");
        }
        return value.toLowerCase(Locale.ROOT);
    }

    static String displayName(String value) {
        if (value == null || trim(value).isEmpty() || value.codePointCount(0, value.length()) > 120) {
            throw new IdentityRejection(VALIDATION_FAILED, "displayName");
        }
        return value;
    }

    static String password(String value, boolean registration) {
        if (value == null) throw new IdentityRejection(VALIDATION_FAILED, "password");
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFC);
        int length = normalized.codePointCount(0, normalized.length());
        if (length > 128 || registration && length < 15) {
            throw new IdentityRejection(registration ? PASSWORD_POLICY_VIOLATION : VALIDATION_FAILED, "password");
        }
        return normalized;
    }

    private static String trim(String value) { return TRIM.matcher(value).replaceAll(""); }
    private IdentityPolicy() {}
}
