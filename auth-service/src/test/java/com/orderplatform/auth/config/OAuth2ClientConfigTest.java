package com.orderplatform.auth.config;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The bean exists only while the login is switched on, so the two ways to get it wrong - enabling
 * it with no credentials, and asking for a provider that is not configured - are checked here.
 */
class OAuth2ClientConfigTest {

    private final OAuth2ClientConfig config = new OAuth2ClientConfig();

    private static OAuth2Properties.Provider provider(String clientId, String clientSecret) {
        OAuth2Properties.Provider provider = new OAuth2Properties.Provider();
        provider.setClientId(clientId);
        provider.setClientSecret(clientSecret);
        return provider;
    }

    @Test
    void shouldPublishTheConfiguredProviders() {
        OAuth2Properties properties = new OAuth2Properties();
        properties.setProviders(Map.of("google", provider("id", "secret")));

        ClientRegistrationRepository repository = config.clientRegistrationRepository(properties);

        ClientRegistration google = repository.findByRegistrationId("google");
        assertThat(google).isNotNull();
        assertThat(repository.findByRegistrationId("github")).isNull();
    }

    /**
     * Failing the context is the point: with the feature on and no credentials the endpoints would
     * exist and every attempt would end in a provider error that says nothing about the cause.
     */
    @Test
    void shouldRefuseToStartWithoutAnyUsableProvider() {
        OAuth2Properties properties = new OAuth2Properties();
        properties.setProviders(Map.of("google", provider("", "")));

        assertThatThrownBy(() -> config.clientRegistrationRepository(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no provider has a client id");
    }
}
