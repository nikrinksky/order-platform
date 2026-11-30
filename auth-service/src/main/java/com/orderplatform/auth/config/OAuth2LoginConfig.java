package com.orderplatform.auth.config;

import com.orderplatform.auth.oauth2.OAuth2LoginFailureHandler;
import com.orderplatform.auth.oauth2.OAuth2LoginSuccessHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Component;

/**
 * Wires the OAuth2 login into the security filter chain, but only while it is switched on.
 *
 * <p>Kept out of {@link SecurityConfig} because the login is optional: without provider
 * credentials there is no {@code ClientRegistrationRepository} bean, and asking
 * {@code HttpSecurity} for the login then fails the context at startup. The check therefore has to
 * happen before the configurer is applied, not inside it.
 */
@Component
@RequiredArgsConstructor
public class OAuth2LoginConfig {

    private final OAuth2Properties properties;
    private final AuthorizationRequestRepository<OAuth2AuthorizationRequest> authorizationRequestRepository;
    private final OAuth2LoginSuccessHandler successHandler;
    private final OAuth2LoginFailureHandler failureHandler;

    /**
     * Whether the login is switched on.
     *
     * @return true when {@code app.oauth2.enabled} is set
     */
    public boolean isEnabled() {
        return properties.isEnabled();
    }

    /**
     * Adds the login endpoints to the chain.
     *
     * @param http the security builder
     * @throws Exception when the configurer cannot be applied
     */
    public void configure(HttpSecurity http) throws Exception {
        http.oauth2Login(login -> login
                .authorizationEndpoint(endpoint -> endpoint
                        .authorizationRequestRepository(authorizationRequestRepository))
                .successHandler(successHandler)
                .failureHandler(failureHandler));
    }
}
