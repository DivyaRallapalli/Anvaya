package com.anvaya.links.internal;

import com.anvaya.links.api.LinkAccess.Rejection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LinkCryptoTest {
    private final LinkCrypto crypto = new LinkCrypto(TestLinkKeys.ring("current"), new SecureRandom(), 10_000);

    @Test
    void canonicalTokensAndDigest() throws Exception {
        var unique = new HashSet<String>();
        for (int i = 0; i < 256; i++) {
            byte[] token = crypto.generate();
            String encoded = LinkCrypto.encode(token);
            assertTrue(encoded.matches("[A-Za-z0-9_-]{43}"));
            assertTrue(unique.add(encoded));
            assertTrue(Arrays.equals(token, LinkCrypto.parse(encoded)));
            assertTrue(MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(token), LinkCrypto.digest(token)));
            assertNull(LinkCrypto.parse(encoded + "="));
            assertNull(LinkCrypto.parse(" " + encoded));
            // Last character contains two unused bits; altering them creates a noncanonical alias.
            String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
            int last = alphabet.indexOf(encoded.charAt(42));
            assertNull(LinkCrypto.parse(encoded.substring(0, 42) + alphabet.charAt(last + 1)));
        }
        assertNull(LinkCrypto.parse(null));
        assertNull(LinkCrypto.parse(Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[31])));
    }

    @Test
    void authenticatedEnvelopeAndFreshNonce() {
        byte[] token = crypto.generate();
        byte[] digest = LinkCrypto.digest(token);
        byte[] first = crypto.encrypt(7, 11, digest, token);
        byte[] second = crypto.encrypt(7, 11, digest, token);
        assertEquals(61, first.length);
        assertFalse(Arrays.equals(Arrays.copyOfRange(first, 1, 13), Arrays.copyOfRange(second, 1, 13)));
        assertTrue(Arrays.equals(token, crypto.decrypt(7, 11, digest, "current", first)));
        assertTrue(Arrays.equals(token, crypto.decrypt(7, 11, digest, "current", second)));
    }

    @Test
    void tamperWrongContextAndMissingKeyAreSafe() {
        byte[] token = crypto.generate();
        byte[] digest = LinkCrypto.digest(token);
        byte[] envelope = crypto.encrypt(7, 11, digest, token);
        for (int offset : new int[]{0, 1, 13, 60}) {
            byte[] changed = envelope.clone();
            changed[offset] ^= 1;
            safeFailure(() -> crypto.decrypt(7, 11, digest, "current", changed));
        }
        safeFailure(() -> crypto.decrypt(8, 11, digest, "current", envelope));
        safeFailure(() -> crypto.decrypt(7, 12, digest, "current", envelope));
        byte[] changedDigest = digest.clone();
        changedDigest[0] ^= 1;
        safeFailure(() -> crypto.decrypt(7, 11, changedDigest, "current", envelope));
        safeFailure(() -> crypto.decrypt(7, 11, digest, "previous", envelope));
        safeFailure(() -> crypto.decrypt(7, 11, digest, "missing", envelope));
        safeFailure(() -> crypto.decrypt(7, 11, digest, "current", null));
        safeFailure(() -> crypto.encrypt(7, 11, changedDigest, token));
    }

    @Test
    void previousKeyRecoveryAndInvalidKeyConfiguration(@TempDir Path dir) throws Exception {
        LinkCrypto previous = new LinkCrypto(TestLinkKeys.ring("previous"), new SecureRandom(), 10_000);
        byte[] token = previous.generate();
        byte[] digest = LinkCrypto.digest(token);
        byte[] envelope = previous.encrypt(7, 11, digest, token);
        assertTrue(Arrays.equals(token, crypto.decrypt(7, 11, digest, "previous", envelope)));
        Path file = dir.resolve("test-only");
        Files.writeString(file, "current=" + TestLinkKeys.key());
        LinkCrypto wrong = new LinkCrypto(LinkKeyring.load("current", file.toString()), new SecureRandom(), 10_000);
        safeFailure(() -> wrong.decrypt(7, 11, digest, "previous", envelope));
        safeFailure(() -> wrong.decrypt(7, 11, digest, "current", crypto.encrypt(7, 11, digest, token)));
        assertThrows(IllegalArgumentException.class, () -> LinkKeyring.load("missing", file.toString()));
        assertThrows(IllegalArgumentException.class, () -> LinkKeyring.load("current", ""));
        Files.writeString(file, "current=" + Base64.getEncoder().encodeToString(new byte[31]));
        var error = assertThrows(IllegalArgumentException.class, () -> LinkKeyring.load("current", file.toString()));
        assertEquals("Invalid payment link key configuration", error.getMessage());
        assertNull(error.getCause());
        String key = TestLinkKeys.key();
        Files.writeString(file, "current=" + key + "\nprevious=" + key);
        assertThrows(IllegalArgumentException.class, () -> LinkKeyring.load("current", file.toString()));
        Files.writeString(file, "current=" + key + "\ncurrent=" + TestLinkKeys.key());
        assertThrows(IllegalArgumentException.class, () -> LinkKeyring.load("current", file.toString()));
    }

    @Test
    void encryptionBudgetIncludesEveryEncryptionAttempt() {
        var bounded = new LinkCrypto(TestLinkKeys.ring("current"), new SecureRandom(), 2);
        byte[] token = bounded.generate();
        byte[] digest = LinkCrypto.digest(token);
        byte[] envelope = bounded.encrypt(7, 11, digest, token);
        bounded.encrypt(7, 11, digest, token);
        safeFailure(() -> bounded.encrypt(7, 11, digest, token));
        assertTrue(Arrays.equals(token, bounded.decrypt(7, 11, digest, "current", envelope)));
        assertThrows(IllegalArgumentException.class,
                () -> new LinkCrypto(TestLinkKeys.ring("current"), new SecureRandom(), (1 << 20) + 1));
    }

    @Test
    void trustedOriginOnlyAndRedactedEntity() {
        byte[] token = crypto.generate();
        var origin = new LinkConfiguration.LinkOrigin("https://example.invalid", false);
        assertTrue(origin.shareUrl(token).equals("https://example.invalid/pay#" + LinkCrypto.encode(token)));
        assertThrows(IllegalArgumentException.class, () -> new LinkConfiguration.LinkOrigin("http://example.invalid", true));
        assertThrows(IllegalArgumentException.class, () -> new LinkConfiguration.LinkOrigin("https://example.invalid/path", false));
        assertThrows(IllegalArgumentException.class, () -> new LinkConfiguration.LinkOrigin("https://user@example.invalid", false));
        assertThrows(IllegalArgumentException.class, () -> new LinkConfiguration.LinkOrigin("https://example.invalid#fragment", false));
        assertThrows(IllegalArgumentException.class, () -> new LinkConfiguration.LinkOrigin("http://127.0.0.1:5173", false));
        assertDoesNotThrow(() -> new LinkConfiguration.LinkOrigin("http://127.0.0.1:5173", true));
        var entity = new PaymentLink(new com.anvaya.links.api.LinkAccess.Scope(1, 2, 3),
                LinkCrypto.digest(token), crypto.encrypt(1, 2, LinkCrypto.digest(token), token),
                "current", null, java.time.Instant.now(), null, null);
        assertEquals("PaymentLink[redacted]", entity.toString());
    }

    private static void safeFailure(org.junit.jupiter.api.function.Executable operation) {
        var error = assertThrows(Rejection.class, operation);
        assertEquals("LINK_CREDENTIAL_UNAVAILABLE", error.getMessage());
        assertNull(error.getCause());
    }
}
