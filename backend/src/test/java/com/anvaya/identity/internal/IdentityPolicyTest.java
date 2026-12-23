package com.anvaya.identity.internal;

import com.anvaya.identity.api.IdentityRejection;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IdentityPolicyTest {
    @Test void canonicalAsciiEmailAndUnicodeWhitespace() {
        assertEquals("some.name+tag@xn--bcher-kva.example", IdentityPolicy.email("\u0085Some.Name+TAG@XN--BCHER-KVA.EXAMPLE\u3000"));
        for (String invalid : new String[]{"a..b@example.com", ".a@example.com", "a.@example.com", "a@-example.com",
                "a@example-.com", "a@example..com", "a@[127.0.0.1]", "\"a\"@example.com", "é@example.com",
                "a@bücher.example", "a@localhost", "a".repeat(65) + "@example.com", "a@" + "a".repeat(64) + ".com"}) {
            assertThrows(IdentityRejection.class, () -> IdentityPolicy.email(invalid));
        }
    }

    @Test void passwordNfcCodePointsAndMeaningfulWhitespace() {
        assertEquals(" é" + "😀".repeat(13) + " ", IdentityPolicy.password(" e\u0301" + "😀".repeat(13) + " ", true));
        assertThrows(IdentityRejection.class, () -> IdentityPolicy.password("😀".repeat(14), true));
        assertEquals(128, IdentityPolicy.password("😀".repeat(128), true).codePointCount(0, 256));
        assertThrows(IdentityRejection.class, () -> IdentityPolicy.password("😀".repeat(129), true));
        assertThrows(IdentityRejection.class, () -> IdentityPolicy.password("😀".repeat(129), false));
        assertEquals("  short ", IdentityPolicy.password("  short ", false));
        assertThrows(IdentityRejection.class, () -> IdentityPolicy.displayName("\u0085\u00a0"));
    }
}
