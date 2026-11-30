package com.orderplatform.auth.oauth2;

import java.util.List;
import java.util.Map;

/**
 * The endpoints of a supported provider.
 *
 * <p>Spring Security 6.5 removed {@code CommonOAuth2Provider}, and the two providers this platform
 * supports are not OpenID issuers that can be discovered from a single URL, so their endpoints are
 * spelled out here. A record instead of a configuration block on purpose: a typo in a URL is a
 * compile-time problem for us and a silent runtime failure for whoever edits YAML.
 *
 * @param clientName name shown on the provider's consent screen
 * @param authorizationUri where the browser is sent to start the flow
 * @param tokenUri where the authorization code is exchanged for an access token
 * @param userInfoUri where the profile is read from
 * @param userNameAttributeName attribute that identifies the account at the provider
 * @param scopes default scopes: the smallest set that yields an email address
 */
public record OAuth2ProviderEndpoints(String clientName, String authorizationUri, String tokenUri,
                                      String userInfoUri, String userNameAttributeName,
                                      List<String> scopes) {

    private static final Map<String, OAuth2ProviderEndpoints> KNOWN = Map.of(
            "google", new OAuth2ProviderEndpoints("Google",
                    "https://accounts.google.com/o/oauth2/v2/auth",
                    "https://oauth2.googleapis.com/token",
                    "https://openidconnect.googleapis.com/v1/userinfo",
                    "sub",
                    List.of("openid", "profile", "email")),
            "github", new OAuth2ProviderEndpoints("GitHub",
                    "https://github.com/login/oauth/authorize",
                    "https://github.com/login/oauth/access_token",
                    "https://api.github.com/user",
                    "id",
                    // read:user is the profile, user:email the address that GitHub hides by default
                    List.of("read:user", "user:email")));

    /**
     * Looks up a provider by its registration id.
     *
     * @param registrationId registration id from the configuration
     * @return the endpoints, or null when the provider is not supported
     */
    public static OAuth2ProviderEndpoints of(String registrationId) {
        return KNOWN.get(registrationId);
    }
}
