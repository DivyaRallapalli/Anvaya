package com.anvaya.obligations.internal;

import com.anvaya.obligations.api.ManualPayments;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ManualPaymentPolicyTest {
    private ManualPayments.Command command(String reference) {
        return new ManualPayments.Command(UUID.randomUUID(), ManualPayments.Channel.MANUAL_UPI,
                Long.MAX_VALUE, LocalDate.of(1, 1, 1), reference);
    }

    @Test
    void auditReasonIsNonblankAndBoundedInUnicodeCodePoints() {
        assertDoesNotThrow(() -> ManualPaymentService.validateReason("😀".repeat(500)));
        assertDoesNotThrow(() -> ManualPaymentService.validateReason("  Fictional correction  "));
        for (String invalid : new String[] {null, "", "\u0085\u3000", "😀".repeat(501), "\0", "\ud800"}) {
            assertEquals(ManualPayments.Reason.VALIDATION_FAILED,
                    assertThrows(ManualPayments.Rejection.class, () -> ManualPaymentService.validateReason(invalid)).reason());
        }
    }

    @Test
    void exactUnicodeWhitespaceAndOpaqueReference() {
        int[] spaces = {9,10,11,12,13,32,0x85,0xa0,0x1680,0x2000,0x2001,0x2002,0x2003,0x2004,
                0x2005,0x2006,0x2007,0x2008,0x2009,0x200a,0x2028,0x2029,0x202f,0x205f,0x3000};
        for (int cp : spaces) {
            String ws = Character.toString(cp);
            assertEquals("Ab"+ws+"C", ManualPaymentService.canonical(command(ws+"Ab"+ws+"C"+ws)).externalUpiReference());
            assertNull(ManualPaymentService.canonical(command(ws)).externalUpiReference());
        }
        assertEquals("\u200bA B\ufeff", ManualPaymentService.canonical(command(" \u200bA B\ufeff ")).externalUpiReference());
        assertEquals("abc", ManualPaymentService.canonical(command("abc")).externalUpiReference());
        assertNull(ManualPaymentService.canonical(command(null)).externalUpiReference());
        assertEquals("😀".repeat(256), ManualPaymentService.canonical(command("😀".repeat(256))).externalUpiReference());
        assertThrows(ManualPayments.Rejection.class, () -> ManualPaymentService.canonical(command("😀".repeat(257))));
        assertThrows(ManualPayments.Rejection.class, () -> ManualPaymentService.canonical(command("a\0b")));
    }
}
