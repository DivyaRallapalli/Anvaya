package com.anvaya.links.internal;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Per-JVM test-only secret file; no fixed credential is tracked or printed. */
public final class TestLinkKeys {
    private static final Path FILE = create();

    private TestLinkKeys() {}

    private static Path create() {
        try {
            Path file = Files.createTempFile("anvaya-test-keys-", ".secret",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            file.toFile().deleteOnExit();
            Files.writeString(file, "current=" + key() + "\nprevious=" + key() + "\n");
            return file;
        } catch (Exception failure) {
            throw new IllegalStateException("Test key provisioning failed");
        }
    }

    static String key() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    static LinkKeyring ring(String active) { return LinkKeyring.load(active, FILE.toString()); }

    public static void configure(DynamicPropertyRegistry registry) {
        registry.add("anvaya.links.active-key-id", () -> "current");
        registry.add("anvaya.links.key-file", FILE::toString);
    }
}
