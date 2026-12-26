package com.anvaya.links.internal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

final class LinkKeyring {
    private final String activeId;
    private final Map<String, SecretKey> keys;

    private LinkKeyring(String activeId, Map<String, SecretKey> keys) {
        this.activeId = activeId;
        this.keys = Map.copyOf(keys);
    }

    static LinkKeyring load(String activeId, String file) {
        if (!validId(activeId) || file == null || file.isBlank()) throw invalid();
        Map<String, SecretKey> keys = new HashMap<>();
        try {
            for (String line : Files.readAllLines(Path.of(file))) {
                if (line.isBlank()) continue;
                int separator = line.indexOf('=');
                if (separator < 1) throw invalid();
                String id = line.substring(0, separator);
                if (!validId(id) || keys.containsKey(id)) throw invalid();
                byte[] bytes = Base64.getDecoder().decode(line.substring(separator + 1));
                try {
                    if (bytes.length != 32 || keys.values().stream()
                            .anyMatch(key -> MessageDigest.isEqual(key.getEncoded(), bytes))) throw invalid();
                    keys.put(id, new SecretKeySpec(bytes, "AES"));
                } finally {
                    Arrays.fill(bytes, (byte) 0);
                }
            }
        } catch (IOException | RuntimeException failure) {
            throw invalid();
        }
        if (!keys.containsKey(activeId)) throw invalid();
        return new LinkKeyring(activeId, keys);
    }

    static boolean validId(String id) {
        return id != null && id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid payment link key configuration");
    }

    String activeId() { return activeId; }
    SecretKey key(String id) { return keys.get(id); }
}
