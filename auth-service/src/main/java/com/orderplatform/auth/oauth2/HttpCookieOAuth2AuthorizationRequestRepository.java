package com.orderplatform.auth.oauth2;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Set;

/**
 * Keeps the pending authorization request in a short-lived cookie.
 *
 * <p>Spring's default repository stores it in the HTTP session, but this service is stateless: a
 * session created for the login handshake would be the only one in the whole platform, and the
 * security context is deliberately never persisted. The cookie carries the same data the session
 * would - the state that ties the callback to the request that started it, the redirect URI and the
 * PKCE parameters - and expires in three minutes, which is longer than a person needs to pick an
 * account and shorter than a stolen cookie is useful.
 *
 * <p>The data is written as JSON, not with Java serialization: a cookie is attacker-controlled
 * input, and deserializing arbitrary classes from it is a known way to turn a cookie into code
 * execution. A record of strings and maps can only produce a record of strings and maps.
 */
@Component
public class HttpCookieOAuth2AuthorizationRequestRepository
        implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

    /** Cookie name. Not a secret: the state inside it is what protects the flow. */
    static final String COOKIE_NAME = "oauth2_auth_request";

    /** Long enough for a login, short enough that a forgotten tab cannot be replayed later. */
    private static final int COOKIE_MAX_AGE_SECONDS = 180;

    private static final String COOKIE_PATH = "/";

    /**
     * {@code Lax} rather than {@code Strict}: the provider sends the browser back with a cross-site
     * navigation, and a {@code Strict} cookie would not be sent with it, so every login would fail
     * the state check.
     */
    private static final String SAME_SITE_LAX = "Lax";

    private static final Logger log =
            LoggerFactory.getLogger(HttpCookieOAuth2AuthorizationRequestRepository.class);

    private final ObjectMapper objectMapper;

    /**
     * Creates the repository.
     *
     * @param objectMapper mapper used to write and read the cookie value
     */
    public HttpCookieOAuth2AuthorizationRequestRepository(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Reads the pending request from the cookie.
     *
     * @param request the incoming request
     * @return the request, or null when there is no usable cookie
     */
    @Override
    public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
        Cookie cookie = findCookie(request);
        if (cookie == null) {
            return null;
        }
        return deserialize(cookie.getValue());
    }

    /**
     * Stores the request, or removes the cookie when the request is null.
     *
     * @param authorizationRequest the pending request, may be null
     * @param request the incoming request
     * @param response the response the cookie is written to
     */
    @Override
    public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest,
                                         HttpServletRequest request, HttpServletResponse response) {
        if (authorizationRequest == null) {
            removeAuthorizationRequest(request, response);
            return;
        }

        String value;
        try {
            value = Base64.getUrlEncoder().encodeToString(
                    objectMapper.writeValueAsBytes(StoredRequest.from(authorizationRequest)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot store the OAuth2 authorization request", e);
        }

        writeCookie(response, value, COOKIE_MAX_AGE_SECONDS);
    }

    /**
     * Returns the pending request and clears the cookie.
     *
     * <p>The cookie is cleared even when it cannot be read: it is single-use, and leaving a broken
     * one behind would make every retry fail the same way.
     *
     * @param request the incoming request
     * @param response the response the clearing cookie is written to
     * @return the request, or null when there is no usable cookie
     */
    @Override
    public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
                                                                 HttpServletResponse response) {
        OAuth2AuthorizationRequest authorizationRequest = loadAuthorizationRequest(request);

        writeCookie(response, "", 0);

        return authorizationRequest;
    }

    /**
     * Writes the cookie as a {@code Set-Cookie} header.
     *
     * <p>Not through {@link HttpServletResponse#addCookie}: the servlet container builds that
     * header itself and drops the {@code SameSite} attribute, so the cookie would come back without
     * it and the login would fail on the state check. {@link ResponseCookie} always serializes the
     * attributes it was given.
     *
     * @param response the response to write to
     * @param value the cookie value, empty when clearing
     * @param maxAgeSeconds lifetime in seconds, zero clears the cookie
     */
    private static void writeCookie(HttpServletResponse response, String value, int maxAgeSeconds) {
        ResponseCookie cookie = ResponseCookie.from(COOKIE_NAME, value)
                .path(COOKIE_PATH)
                .httpOnly(true)
                .sameSite(SAME_SITE_LAX)
                .maxAge(Duration.ofSeconds(maxAgeSeconds))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private static Cookie findCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (COOKIE_NAME.equals(cookie.getName())) {
                return cookie;
            }
        }
        return null;
    }

    private OAuth2AuthorizationRequest deserialize(String value) {
        try {
            StoredRequest stored = objectMapper.readValue(Base64.getUrlDecoder().decode(value),
                    StoredRequest.class);
            return stored.toAuthorizationRequest();
        } catch (IllegalArgumentException | IOException e) {
            // A cookie the browser sends back truncated or edited is treated as absent: the state
            // check then rejects the callback with a proper error instead of failing with a 500
            log.debug("Ignoring an unreadable OAuth2 authorization request cookie: {}", e.getMessage());
            return null;
        }
    }

    /**
     * The part of the authorization request the callback needs.
     *
     * <p>Only these fields are kept: they are what the token exchange and the state check read, and
     * they are all strings, sets of strings and maps, so the JSON round trip cannot smuggle in a
     * type of its own choosing.
     */
    record StoredRequest(String authorizationUri, String clientId, String redirectUri,
                         Set<String> scopes, String state,
                         Map<String, Object> additionalParameters,
                         Map<String, Object> attributes) {

        static StoredRequest from(OAuth2AuthorizationRequest request) {
            return new StoredRequest(request.getAuthorizationUri(), request.getClientId(),
                    request.getRedirectUri(), request.getScopes(), request.getState(),
                    request.getAdditionalParameters(), request.getAttributes());
        }

        OAuth2AuthorizationRequest toAuthorizationRequest() {
            return OAuth2AuthorizationRequest.authorizationCode()
                    .authorizationUri(authorizationUri)
                    .clientId(clientId)
                    .redirectUri(redirectUri)
                    .scopes(scopes)
                    .state(state)
                    .additionalParameters(additionalParameters)
                    .attributes(attributes)
                    .build();
        }
    }
}
