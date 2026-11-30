/**
 * Configuration properties for the OAuth2 social login.
 */
package com.orderplatform.auth.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Settings of the OAuth2 social login, bound from the {@code app.oauth2} prefix.
 *
 * <p>The login is off unless {@code enabled} is set. Even then a provider is registered only when
 * it has both a client id and a secret: a half-configured registration would send the browser to
 * the provider and fail there with an opaque error instead of telling us what is missing.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "app.oauth2")
public class OAuth2Properties {

    /**
     * Whether the OAuth2 login endpoints are exposed.
     */
    private boolean enabled;

    /**
     * Where the browser is sent after a successful login. The token pair is appended as query
     * parameters. When empty, the pair is written as a JSON response instead, which is what an API
     * client without a front end wants.
     */
    private String successRedirectUri = "";

    /**
     * Where the browser is sent after a failed login. When empty, the failure is answered with a
     * {@code 401} and a JSON body.
     */
    private String failureRedirectUri = "";

    /**
     * Providers by registration id ({@code google}, {@code github}).
     */
    private Map<String, Provider> providers = new LinkedHashMap<>();

    /**
     * Credentials of one provider.
     */
    @Getter
    @Setter
    public static class Provider {

        /**
         * Client id issued by the provider.
         */
        private String clientId;

        /**
         * Client secret issued by the provider.
         */
        private String clientSecret;

        /**
         * Callback registered with the provider. Empty means the gateway's default callback
         * {@code /login/oauth2/code/<registrationId>}.
         */
        private String redirectUri = "";

        /**
         * Scopes to request. Empty means the provider's defaults, which are the smallest set that
         * yields an email address.
         */
        private List<String> scopes = new ArrayList<>();

        /**
         * Whether this provider can be registered.
         *
         * @return true when a client id and a secret are configured
         */
        public boolean isConfigured() {
            return StringUtils.hasText(clientId) && StringUtils.hasText(clientSecret);
        }
    }
}
