package com.orderplatform.auth.config;

import com.orderplatform.auth.oauth2.OAuth2ClientRegistrations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;

import java.util.List;

/**
 * Publishes the client registrations of the configured OAuth2 providers.
 *
 * <p>No {@code spring.security.oauth2.client.*} properties are used: those make the auto-configuration
 * fail the context when a client id is missing, and this service has to start with the login off -
 * CI and a plain local run have no provider credentials. The repository bean therefore exists only
 * while the feature is switched on, and the security configuration wires the login only when it can
 * find one.
 */
@Configuration
@EnableConfigurationProperties(OAuth2Properties.class)
public class OAuth2ClientConfig {

    private static final Logger log = LoggerFactory.getLogger(OAuth2ClientConfig.class);

    /**
     * Builds the repository of the providers that have credentials.
     *
     * @param properties the OAuth2 settings
     * @return the registrations
     * @throws IllegalStateException when the feature is on but no provider is usable
     */
    @Bean
    @ConditionalOnProperty(prefix = "app.oauth2", name = "enabled", havingValue = "true")
    public ClientRegistrationRepository clientRegistrationRepository(OAuth2Properties properties) {
        List<ClientRegistration> registrations = OAuth2ClientRegistrations.build(properties);
        if (registrations.isEmpty()) {
            throw new IllegalStateException("app.oauth2.enabled is true, but no provider has a client id "
                    + "and a secret: set GOOGLE_CLIENT_ID/GOOGLE_CLIENT_SECRET or "
                    + "GITHUB_CLIENT_ID/GITHUB_CLIENT_SECRET, or switch the login off");
        }
        log.info("OAuth2 login enabled for {}",
                registrations.stream().map(ClientRegistration::getRegistrationId).toList());
        return new InMemoryClientRegistrationRepository(registrations);
    }
}
