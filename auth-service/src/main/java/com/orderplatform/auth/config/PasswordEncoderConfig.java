/**
 * Password encoder bean.
 */
package com.orderplatform.auth.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * The password encoder, in a configuration of its own.
 *
 * <p>It lives apart from {@link SecurityConfig} to keep the bean graph acyclic: the security
 * configuration needs the OAuth2 login, the login handler needs {@code UserService}, and
 * {@code UserService} needs this encoder. Declaring it next to the filter chain closed that loop
 * and the context refused to start.
 */
@Configuration
public class PasswordEncoderConfig {

    /**
     * Configures the password encoder.
     *
     * @return the password encoder bean
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
