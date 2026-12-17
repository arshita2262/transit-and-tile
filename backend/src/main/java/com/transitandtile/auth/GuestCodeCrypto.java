package com.transitandtile.auth;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

@Component
class GuestCodeCrypto {
    private final byte[] macKey;
    private final byte[] mailKey;
    private final SecureRandom random = new SecureRandom();

    GuestCodeCrypto(@Value("${transit.guest-key:}") String configured, Environment environment) {
        byte[] root;
        boolean development = environment.acceptsProfiles(Profiles.of("local", "ci"));
        if (configured.isBlank()) {
            if (!development) throw new IllegalArgumentException("Configure a guest verification key.");
            root = random.generateSeed(32);
        } else {
            root = Base64.getDecoder().decode(configured.trim());
            if (root.length != 32) throw new IllegalArgumentException("Expected a Base64-encoded 32-byte guest key.");
        }
        this.macKey = hmac(root, "transit/guest-code/v1");
        this.mailKey = hmac(root, "transit/mail-envelope/v1");
        Arrays.fill(root, (byte) 0);
    }

    String code() {
        return String.format(java.util.Locale.ROOT, "%06d", random.nextInt(1_000_000));
    }

    byte[] digest(String id, String binding, String code) {
        return hmac(macKey, id + ":" + binding + ":" + code);
    }

    byte[] encrypt(String id, String code) {
        try {
            byte[] nonce = new byte[12];
            random.nextBytes(nonce);
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(mailKey, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
            byte[] ciphertext = cipher.doFinal(code.getBytes(StandardCharsets.US_ASCII));
            return ByteBuffer.allocate(nonce.length + ciphertext.length).put(nonce).put(ciphertext).array();
        } catch (GeneralSecurityException problem) {
            throw new IllegalStateException("Could not prepare a verification envelope.", problem);
        }
    }

    String decrypt(String id, byte[] envelope) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(mailKey, "AES"),
                    new GCMParameterSpec(128, Arrays.copyOfRange(envelope, 0, 12)));
            cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(envelope, 12, envelope.length-12), StandardCharsets.US_ASCII);
        } catch (GeneralSecurityException problem) {
            throw new IllegalStateException("Could not open verification envelope.", problem);
        }
    }

    static String hash(String value) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException problem) {
            throw new IllegalStateException(problem);
        }
    }

    private static byte[] hmac(byte[] key, String value) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException problem) {
            throw new IllegalStateException(problem);
        }
    }
}
