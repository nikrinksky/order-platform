package com.orderplatform.auth.config;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The encoder is a bean of its own so the security configuration does not have to be instantiated
 * to get one; the only thing worth asserting is that it hashes and verifies.
 */
class PasswordEncoderConfigTest {

    @Test
    void shouldHashAndVerifyAPassword() {
        PasswordEncoder encoder = new PasswordEncoderConfig().passwordEncoder();

        String hash = encoder.encode("pass");

        assertThat(hash).isNotEqualTo("pass");
        assertThat(encoder.matches("pass", hash)).isTrue();
        assertThat(encoder.matches("other", hash)).isFalse();
    }
}
