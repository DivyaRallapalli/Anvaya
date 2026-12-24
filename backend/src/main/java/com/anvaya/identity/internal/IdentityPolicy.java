package com.anvaya.identity.internal;

import com.anvaya.identity.api.IdentityRejection;
import java.text.Normalizer;
import java.util.Locale;
import com.anvaya.validation.TextPolicy;

import static com.anvaya.identity.api.IdentityRejection.Reason.*;

final class IdentityPolicy {
    static String email(String input) {
        if (input == null) throw new IdentityRejection(VALIDATION_FAILED, "email");
        String value = TextPolicy.trim(input);
        if (!TextPolicy.supportedEmail(value)) throw new IdentityRejection(VALIDATION_FAILED, "email");
        return value.toLowerCase(Locale.ROOT);
    }

    static String displayName(String value) {
        if (value == null || TextPolicy.trim(value).isEmpty() || value.codePointCount(0, value.length()) > 120) {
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

    private IdentityPolicy() {}
}
