package com.orderplatform.auth.oauth2;

import com.orderplatform.auth.config.OAuth2Properties;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.registration.ClientRegistration;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The mapping from configuration to a registration is the difference between "the login works" and
 * "the browser is sent to the wrong URL", so every field the flow depends on is asserted.
 */
class OAuth2ClientRegistrationsTest {

    private static OAuth2Properties.Provider provider(String clientId, String clientSecret) {
        OAuth2Properties.Provider provider = new OAuth2Properties.Provider();
        provider.setClientId(clientId);
        provider.setClientSecret(clientSecret);
        return provider;
    }

    private static OAuth2Properties properties(Map<String, OAuth2Properties.Provider> providers) {
        OAuth2Properties properties = new OAuth2Properties();
        properties.setProviders(providers);
        return properties;
    }

    @Test
    void shouldBuildAGoogleRegistration() {
        List<ClientRegistration> registrations = OAuth2ClientRegistrations.build(
                properties(Map.of("google", provider("google-id", "google-secret"))));

        assertThat(registrations).hasSize(1);
        ClientRegistration google = registrations.get(0);
        assertThat(google.getRegistrationId()).isEqualTo("google");
        assertThat(google.getClientId()).isEqualTo("google-id");
        assertThat(google.getClientSecret()).isEqualTo("google-secret");
        assertThat(google.getProviderDetails().getAuthorizationUri())
                .isEqualTo("https://accounts.google.com/o/oauth2/v2/auth");
        assertThat(google.getProviderDetails().getTokenUri()).isEqualTo("https://oauth2.googleapis.com/token");
        assertThat(google.getProviderDetails().getUserInfoEndpoint().getUri())
                .isEqualTo("https://openidconnect.googleapis.com/v1/userinfo");
        assertThat(google.getProviderDetails().getUserInfoEndpoint().getUserNameAttributeName())
                .isEqualTo("sub");
        assertThat(google.getScopes()).contains("openid", "email", "profile");
        // The callback must land on the gateway: the state cookie has to come back to the host the
        // flow started from
        assertThat(google.getRedirectUri()).isEqualTo("http://localhost:8080/login/oauth2/code/google");
    }

    @Test
    void shouldBuildAGitHubRegistration() {
        List<ClientRegistration> registrations = OAuth2ClientRegistrations.build(
                properties(Map.of("github", provider("github-id", "github-secret"))));

        assertThat(registrations).hasSize(1);
        ClientRegistration github = registrations.get(0);
        assertThat(github.getProviderDetails().getAuthorizationUri())
                .isEqualTo("https://github.com/login/oauth/authorize");
        assertThat(github.getProviderDetails().getUserInfoEndpoint().getUserNameAttributeName())
                .isEqualTo("id");
        // user:email is what makes GitHub return an address at all
        assertThat(github.getScopes()).contains("read:user", "user:email");
    }

    @Test
    void shouldPreferConfiguredScopesAndCallback() {
        OAuth2Properties.Provider provider = provider("id", "secret");
        provider.setScopes(List.of("openid"));
        provider.setRedirectUri("https://shop.example.com/login/oauth2/code/google");

        ClientRegistration google = OAuth2ClientRegistrations.build(
                properties(Map.of("google", provider))).get(0);

        assertThat(google.getScopes()).containsExactly("openid");
        assertThat(google.getRedirectUri()).isEqualTo("https://shop.example.com/login/oauth2/code/google");
    }

    /**
     * A provider without credentials must not be registered: the browser would be sent to it and
     * fail there, which looks like a provider outage instead of a missing setting.
     */
    @Test
    void shouldSkipAProviderWithoutCredentials() {
        List<ClientRegistration> registrations = OAuth2ClientRegistrations.build(
                properties(Map.of("google", provider("", ""))));

        assertThat(registrations).isEmpty();
    }

    @Test
    void shouldSkipAnUnsupportedProvider() {
        List<ClientRegistration> registrations = OAuth2ClientRegistrations.build(
                properties(Map.of("facebook", provider("id", "secret"))));

        assertThat(registrations).isEmpty();
    }

    @Test
    void shouldReturnNoRegistrationsWhenNothingIsConfigured() {
        assertThat(OAuth2ClientRegistrations.build(new OAuth2Properties())).isEmpty();
    }
}
