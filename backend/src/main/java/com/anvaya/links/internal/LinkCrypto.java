package com.anvaya.links.internal;

import com.anvaya.links.api.LinkAccess.Rejection;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import static com.anvaya.links.api.LinkAccess.Reason.LINK_CREDENTIAL_UNAVAILABLE;

final class LinkCrypto {
    private static final byte VERSION = 1;
    private static final byte[] PURPOSE = "anvaya.payment-link".getBytes(StandardCharsets.US_ASCII);
    private static final int TOKEN_LENGTH = 32;
    private static final int NONCE_LENGTH = 12;
    private static final int TAG_LENGTH = 16;
    private final LinkKeyring keys;
    private final SecureRandom random;
    private final AtomicInteger remainingEncryptions;

    LinkCrypto(LinkKeyring keys, SecureRandom random, int encryptionBudget) {
        if (encryptionBudget < 1 || encryptionBudget > (1 << 20))
            throw new IllegalArgumentException("Invalid payment link encryption budget");
        this.keys = keys;
        this.random = random;
        this.remainingEncryptions = new AtomicInteger(encryptionBudget);
    }

    byte[] generate() {
        byte[] token = new byte[TOKEN_LENGTH];
        random.nextBytes(token);
        return token;
    }

    static String encode(byte[] token) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(token);
    }

    static byte[] parse(String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) return null;
        byte[] raw = Base64.getUrlDecoder().decode(token);
        if (raw.length != TOKEN_LENGTH || !encode(raw).equals(token)) {
            Arrays.fill(raw, (byte) 0);
            return null;
        }
        return raw;
    }

    static byte[] digest(byte[] token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token);
        } catch (GeneralSecurityException failure) {
            throw unavailable();
        }
    }

    String activeId() { return keys.activeId(); }

    boolean hasKey(String keyId) { return LinkKeyring.validId(keyId) && keys.key(keyId) != null; }

    byte[] encrypt(long owner, long obligation, byte[] digest, byte[] token) {
        if (token.length != TOKEN_LENGTH || !MessageDigest.isEqual(digest(token), digest)) throw unavailable();
        if (remainingEncryptions.getAndUpdate(remaining -> Math.max(0, remaining - 1)) == 0)
            throw unavailable();
        byte[] nonce = new byte[NONCE_LENGTH];
        random.nextBytes(nonce);
        try {
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, activeId(), nonce, owner, obligation, digest);
            return ByteBuffer.allocate(1 + NONCE_LENGTH + TOKEN_LENGTH + TAG_LENGTH)
                    .put(VERSION).put(nonce).put(cipher.doFinal(token)).array();
        } catch (GeneralSecurityException failure) {
            throw unavailable();
        }
    }

    byte[] decrypt(long owner, long obligation, byte[] digest, String keyId, byte[] envelope) {
        if (envelope == null || envelope.length != 1 + NONCE_LENGTH + TOKEN_LENGTH + TAG_LENGTH
                || envelope[0] != VERSION || !LinkKeyring.validId(keyId) || keys.key(keyId) == null
                || digest == null || digest.length != TOKEN_LENGTH) throw unavailable();
        try {
            byte[] nonce = Arrays.copyOfRange(envelope, 1, 1 + NONCE_LENGTH);
            Cipher cipher = cipher(Cipher.DECRYPT_MODE, keyId, nonce, owner, obligation, digest);
            byte[] token = cipher.doFinal(envelope, 1 + NONCE_LENGTH, TOKEN_LENGTH + TAG_LENGTH);
            if (!MessageDigest.isEqual(digest(token), digest)) {
                Arrays.fill(token, (byte) 0);
                throw unavailable();
            }
            return token;
        } catch (GeneralSecurityException failure) {
            throw unavailable();
        }
    }

    private Cipher cipher(int mode, String keyId, byte[] nonce, long owner, long obligation, byte[] digest)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, keys.key(keyId), new GCMParameterSpec(128, nonce));
        byte[] id = keyId.getBytes(StandardCharsets.US_ASCII);
        cipher.updateAAD(ByteBuffer.allocate(4 + PURPOSE.length + 1 + 4 + id.length + 16 + TOKEN_LENGTH)
                .putInt(PURPOSE.length).put(PURPOSE).put(VERSION).putInt(id.length).put(id)
                .putLong(owner).putLong(obligation).put(digest).array());
        return cipher;
    }

    static Rejection unavailable() { return new Rejection(LINK_CREDENTIAL_UNAVAILABLE); }
}
