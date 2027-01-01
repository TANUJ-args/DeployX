package com.deployx.controlplane.service;

import com.deployx.controlplane.exception.SecretsCryptoException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class SecretsCryptoService {

    private static final Logger log = LoggerFactory.getLogger(SecretsCryptoService.class);
    private static final String ALGORITHM = "AES";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String VERSION_PREFIX = "v1:";
    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey secretKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public SecretsCryptoService(
            @Value("${deployx.secrets.key:}") String configuredKeyBase64,
            @Value("${deployx.secrets.allow-dev-fallback:true}") boolean allowDevFallback) {
        this.secretKey = resolveKey(configuredKeyBase64, allowDevFallback, secureRandom);
    }

    public String encrypt(String plaintext) {
        return encrypt(plaintext, null);
    }

    public String encrypt(String plaintext, String aad) {
        if (plaintext == null) {
            throw new IllegalArgumentException("Plaintext cannot be null");
        }
        byte[] iv = new byte[IV_BYTES];
        secureRandom.nextBytes(iv);

        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(TAG_BITS, iv));
            if (aad != null && !aad.isEmpty()) {
                cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            }
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            ByteBuffer combined = ByteBuffer.allocate(iv.length + ciphertext.length);
            combined.put(iv);
            combined.put(ciphertext);
            return VERSION_PREFIX + Base64.getEncoder().encodeToString(combined.array());
        } catch (GeneralSecurityException ex) {
            throw new SecretsCryptoException("Failed to encrypt secret value", ex);
        }
    }

    public String decrypt(String encodedPayload) {
        return decrypt(encodedPayload, null);
    }

    public String decrypt(String encodedPayload, String aad) {
        if (encodedPayload == null || !encodedPayload.startsWith(VERSION_PREFIX)) {
            throw new SecretsCryptoException("Unsupported or malformed encrypted secret payload");
        }

        byte[] combined;
        try {
            combined = Base64.getDecoder().decode(encodedPayload.substring(VERSION_PREFIX.length()));
        } catch (IllegalArgumentException ex) {
            throw new SecretsCryptoException("Encrypted secret payload is not valid Base64", ex);
        }

        if (combined.length < IV_BYTES + (TAG_BITS / 8)) {
            throw new SecretsCryptoException("Encrypted secret payload is truncated");
        }

        byte[] iv = new byte[IV_BYTES];
        byte[] ciphertext = new byte[combined.length - IV_BYTES];
        System.arraycopy(combined, 0, iv, 0, IV_BYTES);
        System.arraycopy(combined, IV_BYTES, ciphertext, 0, ciphertext.length);

        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(TAG_BITS, iv));
            if (aad != null && !aad.isEmpty()) {
                cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            }
            byte[] plaintext = cipher.doFinal(ciphertext);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException ex) {
            throw new SecretsCryptoException(
                    "Failed to decrypt secret value. Verify DEPLOYX_SECRETS_KEY matches the key used to encrypt it.",
                    ex);
        }
    }

    private static SecretKey resolveKey(String configuredKeyBase64, boolean allowDevFallback, SecureRandom random) {
        if (configuredKeyBase64 == null || configuredKeyBase64.isBlank()) {
            if (!allowDevFallback) {
                throw new IllegalStateException(
                        "DEPLOYX_SECRETS_KEY must be set to a Base64-encoded 32-byte key (generate with: openssl rand -base64 32)");
            }
            byte[] ephemeral = new byte[KEY_BYTES];
            random.nextBytes(ephemeral);
            log.warn(
                    "DEPLOYX_SECRETS_KEY is not set; using an ephemeral AES-256 dev key. "
                            + "Secrets encrypted during this run will NOT survive a restart. "
                            + "Set DEPLOYX_SECRETS_KEY (Base64-encoded 32 bytes) for persistent encryption.");
            return new SecretKeySpec(ephemeral, ALGORITHM);
        }

        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(configuredKeyBase64.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(
                    "DEPLOYX_SECRETS_KEY must be valid Base64 encoding 32 bytes (generate with: openssl rand -base64 32)",
                    ex);
        }

        if (decoded.length != KEY_BYTES) {
            throw new IllegalStateException(
                    "DEPLOYX_SECRETS_KEY must decode to exactly 32 bytes for AES-256-GCM (got " + decoded.length + " bytes)");
        }
        return new SecretKeySpec(decoded, ALGORITHM);
    }
}
