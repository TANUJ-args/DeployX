package com.deployx.controlplane.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.deployx.controlplane.exception.SecretsCryptoException;
import java.security.SecureRandom;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class SecretsCryptoServiceTest {

    private static String randomKeyBase64() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    @Test
    void roundTripsPlaintextEmptyStringAndUnicodeWithAad() {
        SecretsCryptoService crypto = new SecretsCryptoService(randomKeyBase64(), false);

        String cipher1 = crypto.encrypt("super-secret-token", "proj-1:API_KEY");
        String cipher2 = crypto.encrypt("super-secret-token", "proj-1:API_KEY");

        assertThat(cipher1).startsWith("v1:");
        assertThat(cipher1).isNotEqualTo(cipher2); // random IV per encryption
        assertThat(crypto.decrypt(cipher1, "proj-1:API_KEY")).isEqualTo("super-secret-token");
        assertThat(crypto.decrypt(cipher2, "proj-1:API_KEY")).isEqualTo("super-secret-token");

        String emptyCipher = crypto.encrypt("", "proj-1:EMPTY_VAR");
        assertThat(crypto.decrypt(emptyCipher, "proj-1:EMPTY_VAR")).isEmpty();

        String unicodeCipher = crypto.encrypt("pässwörd-🔐", "proj-1:UNICODE");
        assertThat(crypto.decrypt(unicodeCipher, "proj-1:UNICODE")).isEqualTo("pässwörd-🔐");
    }

    @Test
    void rejectsWrongKeyWrongAadAndTamperedCiphertext() {
        SecretsCryptoService cryptoA = new SecretsCryptoService(randomKeyBase64(), false);
        SecretsCryptoService cryptoB = new SecretsCryptoService(randomKeyBase64(), false);

        String ciphertext = cryptoA.encrypt("db-password", "proj-1:DB_PASS");

        assertThatThrownBy(() -> cryptoB.decrypt(ciphertext, "proj-1:DB_PASS"))
                .isInstanceOf(SecretsCryptoException.class);

        assertThatThrownBy(() -> cryptoA.decrypt(ciphertext, "proj-2:DB_PASS"))
                .isInstanceOf(SecretsCryptoException.class);

        byte[] raw = Base64.getDecoder().decode(ciphertext.substring(3));
        raw[raw.length - 1] ^= 0x01;
        String tampered = "v1:" + Base64.getEncoder().encodeToString(raw);
        assertThatThrownBy(() -> cryptoA.decrypt(tampered, "proj-1:DB_PASS"))
                .isInstanceOf(SecretsCryptoException.class);
    }

    @Test
    void rejectsMalformedOrWrongLengthConfiguredKeys() {
        assertThatThrownBy(() -> new SecretsCryptoService("not-valid-base64!!!", true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("valid Base64");

        String sixteenByteKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> new SecretsCryptoService(sixteenByteKey, true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void handlesMissingKeyAccordingToDevFallbackFlag() {
        assertThatThrownBy(() -> new SecretsCryptoService("", false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DEPLOYX_SECRETS_KEY");

        SecretsCryptoService devFallback = new SecretsCryptoService("", true);
        String encrypted = devFallback.encrypt("local-val");
        assertThat(devFallback.decrypt(encrypted)).isEqualTo("local-val");
    }
}
