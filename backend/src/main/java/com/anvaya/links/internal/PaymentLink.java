package com.anvaya.links.internal;

import com.anvaya.links.api.LinkAccess.Scope;
import java.time.Instant;

/** Internal JDBC persistence entity; credential material deliberately omitted from diagnostics. */
record PaymentLink(Scope scope, byte[] digest, byte[] ciphertext, String keyId, Long previousLinkId,
                   Instant issuedAt, Instant revokedAt, Long revokedBy) {
    boolean valid() { return revokedAt == null; }

    @Override
    public String toString() { return "PaymentLink[redacted]"; }
}
