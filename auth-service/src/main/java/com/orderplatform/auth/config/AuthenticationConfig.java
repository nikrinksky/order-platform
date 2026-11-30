/**
 * Authentication provider and manager beans.
 */
package com.orderplatform.auth.config;

import com.orderplatform.auth.service.CustomUserDetailsService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * The beans the password login authenticates with.
 *
 * <p>They are declared here rather than in {@link SecurityConfig} to keep the bean graph acyclic.
 * The filter chain needs the OAuth2 login, the login handler needs {@code AuthenticationService},
 * and that service needs the manager - which is built by the authentication configuration, which in
 * turn instantiates the provider declared in the same class. Putting them next to the chain closed
 * that loop and the context refused to start.
 */
@Configuration
public class AuthenticationConfig {

    /**
     * Configures the authentication provider.
     *
     * @param userDetailsService the accounts the password login looks up
     * @param passwordEncoder the encoder the supplied password is compared with
     * @return the authentication provider bean
     */
    @Bean
    public AuthenticationProvider authenticationProvider(CustomUserDetailsService userDetailsService,
                                                         PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider authProvider = new DaoAuthenticationProvider();
        authProvider.setUserDetailsService(userDetailsService);
        authProvider.setPasswordEncoder(passwordEncoder);
        return authProvider;
    }

    /**
     * Configures the authentication manager.
     *
     * @param config the authentication configuration
     * @return the authentication manager bean
     * @throws Exception if authentication manager configuration fails
     */
    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config)
            throws Exception {
        return config.getAuthenticationManager();
    }
}
