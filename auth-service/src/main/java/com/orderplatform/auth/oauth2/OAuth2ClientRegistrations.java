package com.orderplatform.auth.oauth2;

import com.orderplatform.auth.config.OAuth2Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns the configured providers into Spring Security client registrations.
 *
 * <p>Kept apart from the bean that publishes them so the mapping can be tested without a Spring
 * context: the interesting cases are the ones that do not throw - a provider without credentials
 * and an unknown provider name are both skipped, not fatal, because the service must start with the
 * login switched off.
 */
public final class OAuth2ClientRegistrations {

    private static final Logger log = LoggerFactory.getLogger(OAuth2ClientRegistrations.class);

    /** Path Spring Security serves the callback from. */
    private static final String CALLBACK_PATH = "/login/oauth2/code/";

    /**
     * Where the provider sends the browser back to when no callback is configured.
     *
     * <p>The gateway, not the service: it is the entry point a client talks to, and the callback
     * must land on the same host the flow was started from, otherwise the state cookie is not sent
     * back.
     */
    private static final String DEFAULT_CALLBACK_BASE = "http://localhost:8080";

    private OAuth2ClientRegistrations() {
    }

    /**
     * Builds a registration for every provider that has credentials.
     *
     * @param properties the OAuth2 settings
     * @return the registrations, possibly empty
     */
    public static List<ClientRegistration> build(OAuth2Properties properties) {
        List<ClientRegistration> registrations = new ArrayList<>();
        properties.getProviders().forEach((registrationId, provider) -> {
            if (!provider.isConfigured()) {
                log.warn("OAuth2 provider {} has no client id and secret, skipping it", registrationId);
                return;
            }
            OAuth2ProviderEndpoints endpoints = OAuth2ProviderEndpoints.of(registrationId);
            if (endpoints == null) {
                log.warn("OAuth2 provider {} is not supported, skipping it", registrationId);
                return;
            }
            registrations.add(toRegistration(registrationId, provider, endpoints));
        });
        return registrations;
    }

    /**
     * Builds one registration.
     *
     * @param registrationId registration id, also the provider key
     * @param provider configured credentials
     * @param endpoints provider endpoints
     * @return the registration
     */
    static ClientRegistration toRegistration(String registrationId, OAuth2Properties.Provider provider,
                                             OAuth2ProviderEndpoints endpoints) {
        List<String> scopes = provider.getScopes().isEmpty() ? endpoints.scopes() : provider.getScopes();
        return ClientRegistration.withRegistrationId(registrationId)
                .clientId(provider.getClientId())
                .clientSecret(provider.getClientSecret())
                // Both providers accept the credentials as an HTTP basic header, which keeps the
                // secret out of the request body and therefore out of the provider's access log
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri(redirectUri(registrationId, provider))
                .scope(scopes)
                .authorizationUri(endpoints.authorizationUri())
                .tokenUri(endpoints.tokenUri())
                .userInfoUri(endpoints.userInfoUri())
                .userNameAttributeName(endpoints.userNameAttributeName())
                .clientName(endpoints.clientName())
                .build();
    }

    /**
     * Resolves the callback URL of a provider.
     *
     * @param registrationId registration id
     * @param provider configured credentials
     * @return the configured callback, or the gateway default for that provider
     */
    static String redirectUri(String registrationId, OAuth2Properties.Provider provider) {
        return StringUtils.hasText(provider.getRedirectUri())
                ? provider.getRedirectUri()
                : DEFAULT_CALLBACK_BASE + CALLBACK_PATH + registrationId;
    }
}
