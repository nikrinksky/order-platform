package com.orderplatform.auth.oauth2;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cookie is the only state the handshake has, and it is single-use: if it does not survive the
 * redirect or outlives it, every login either fails the state check or can be replayed.
 */
class HttpCookieOAuth2AuthorizationRequestRepositoryTest {

    private HttpCookieOAuth2AuthorizationRequestRepository repository;

    @BeforeEach
    void setUp() {
        repository = new HttpCookieOAuth2AuthorizationRequestRepository(new ObjectMapper());
    }

    /**
     * Reads the cookie out of the header rather than from the response object: the container writes
     * the header, and the header is what the browser sees - that is where {@code SameSite} has to be.
     */
    private static Map<String, String> writtenCookie(MockHttpServletResponse response) {
        String header = response.getHeader(HttpHeaders.SET_COOKIE);
        assertThat(header).isNotNull();

        Map<String, String> parts = new LinkedHashMap<>();
        for (String token : header.split(";")) {
            String trimmed = token.trim();
            int equals = trimmed.indexOf('=');
            if (equals < 0) {
                parts.put(trimmed.toLowerCase(Locale.ROOT), "");
            } else {
                parts.put(trimmed.substring(0, equals).trim().toLowerCase(Locale.ROOT),
                        trimmed.substring(equals + 1).trim());
            }
        }
        return parts;
    }

    private static OAuth2AuthorizationRequest request() {
        return OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
                .clientId("client-id")
                .redirectUri("http://localhost:8080/login/oauth2/code/google")
                .scopes(Set.of("openid", "email"))
                .state("state-value")
                .additionalParameters(Map.of("code_challenge", "challenge"))
                .attributes(Map.of("registration_id", "google"))
                .build();
    }

    @Test
    void shouldRoundTripTheRequestThroughTheCookie() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        repository.saveAuthorizationRequest(request(), new MockHttpServletRequest(), response);

        Map<String, String> cookie = writtenCookie(response);
        assertThat(cookie).containsKey(
                HttpCookieOAuth2AuthorizationRequestRepository.COOKIE_NAME.toLowerCase(Locale.ROOT));
        assertThat(cookie).containsKey("httponly");
        // Lax, or the cookie would not be sent on the cross-site redirect back from the provider
        assertThat(cookie.get("samesite")).isEqualTo("Lax");
        assertThat(cookie.get("max-age")).isEqualTo("180");

        OAuth2AuthorizationRequest loaded = repository.loadAuthorizationRequest(
                requestWithCookie(cookie.get(
                        HttpCookieOAuth2AuthorizationRequestRepository.COOKIE_NAME
                                .toLowerCase(Locale.ROOT))));

        assertThat(loaded).isNotNull();
        assertThat(loaded.getState()).isEqualTo("state-value");
        assertThat(loaded.getClientId()).isEqualTo("client-id");
        assertThat(loaded.getRedirectUri()).isEqualTo("http://localhost:8080/login/oauth2/code/google");
        assertThat(loaded.getScopes()).containsExactlyInAnyOrder("openid", "email");
        // The PKCE verifier travels in the additional parameters; losing it fails the exchange
        assertThat(loaded.getAdditionalParameters()).containsEntry("code_challenge", "challenge");
        assertThat(loaded.getAttributes()).containsEntry("registration_id", "google");
    }

    @Test
    void shouldReturnNullWhenThereIsNoCookie() {
        assertThat(repository.loadAuthorizationRequest(new MockHttpServletRequest())).isNull();
    }

    /**
     * A cookie the browser edits or truncates is a rejection, not a 500: the state check is the
     * thing that has to reject the callback.
     */
    @Test
    void shouldIgnoreAnUnreadableCookie() {
        assertThat(repository.loadAuthorizationRequest(requestWithCookie("not-base64-json"))).isNull();
        assertThat(repository.loadAuthorizationRequest(
                requestWithCookie("eyJzdGF0ZSI6bnVsbH0"))).isNull();
    }

    @Test
    void shouldClearTheCookieAndReturnTheRequest() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockHttpServletRequest request = requestWithCookie(cookieValue());

        OAuth2AuthorizationRequest removed = repository.removeAuthorizationRequest(request, response);

        assertThat(removed).isNotNull();
        assertThat(removed.getState()).isEqualTo("state-value");
        assertThat(writtenCookie(response).get("max-age")).isEqualTo("0");
    }

    @Test
    void shouldClearTheCookieWhenTheRequestIsRemovedByANullSave() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        repository.saveAuthorizationRequest(null, new MockHttpServletRequest(), response);

        assertThat(writtenCookie(response).get("max-age")).isEqualTo("0");
    }

    private String cookieValue() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        repository.saveAuthorizationRequest(request(), new MockHttpServletRequest(), response);
        return writtenCookie(response).get(
                HttpCookieOAuth2AuthorizationRequestRepository.COOKIE_NAME.toLowerCase(Locale.ROOT));
    }

    private static MockHttpServletRequest requestWithCookie(String value) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(HttpCookieOAuth2AuthorizationRequestRepository.COOKIE_NAME, value));
        return request;
    }
}
