package com.orderplatform.auth.oauth2;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderplatform.auth.config.OAuth2Properties;
import com.orderplatform.auth.model.User;
import com.orderplatform.auth.service.TokenIssuer;
import com.orderplatform.auth.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.util.Map;

/**
 * Turns a completed provider login into this platform's own token pair.
 *
 * <p>The provider proves who the caller is; it says nothing about this platform. Handing its
 * access token to the services would tie every one of them to Google's or GitHub's token format,
 * so the login ends where the password login ends: an account in {@code auth.users} and an
 * access/refresh pair issued by {@code JwtService}. From then on the gateway and the services
 * cannot tell the two kinds of login apart.
 *
 * <p>Without a configured redirect URI the pair is written as JSON. That is the honest answer for a
 * backend platform that has no front end: a redirect with tokens in the query string leaks them
 * into the browser history and the referrer header, so it is opt-in.
 */
@Component
@RequiredArgsConstructor
public class OAuth2LoginSuccessHandler implements AuthenticationSuccessHandler {

    private static final Logger log = LoggerFactory.getLogger(OAuth2LoginSuccessHandler.class);

    private static final String ACCESS_TOKEN_PARAM = "accessToken";

    private static final String REFRESH_TOKEN_PARAM = "refreshToken";

    private final UserService userService;
    private final TokenIssuer tokenIssuer;
    private final OAuth2Properties properties;
    private final ObjectMapper objectMapper;

    /**
     * Issues the tokens and answers the browser.
     *
     * @param request the callback request
     * @param response the response to answer with
     * @param authentication the completed OAuth2 authentication
     * @throws IOException when the response cannot be written
     */
    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException {
        if (!(authentication instanceof OAuth2AuthenticationToken oauthToken)) {
            writeJson(response, HttpServletResponse.SC_UNAUTHORIZED,
                    Map.of("error", "Not an OAuth2 authentication"));
            return;
        }

        OAuth2UserInfo profile = OAuth2UserInfo.from(
                oauthToken.getAuthorizedClientRegistrationId(), oauthToken.getPrincipal());
        User user = userService.ensureSocialUser(profile.email(), profile.firstName(),
                profile.lastName());

        // The entity is the UserDetails: the subject of the token is its email, exactly as for a
        // password login, and the roles come from the same place
        Map<String, Object> tokens = tokenIssuer.issueTokens(user, user);

        log.info("User logged in with {}: {}", profile.registrationId(), profile.email());

        if (StringUtils.hasText(properties.getSuccessRedirectUri())) {
            response.sendRedirect(withTokens(properties.getSuccessRedirectUri(), tokens));
            return;
        }
        writeJson(response, HttpServletResponse.SC_OK, tokens);
    }

    private static String withTokens(String redirectUri, Map<String, Object> tokens) {
        return UriComponentsBuilder.fromUriString(redirectUri)
                .queryParam(ACCESS_TOKEN_PARAM, tokens.get(ACCESS_TOKEN_PARAM))
                .queryParam(REFRESH_TOKEN_PARAM, tokens.get(REFRESH_TOKEN_PARAM))
                .build()
                .toUriString();
    }

    private void writeJson(HttpServletResponse response, int status, Object body) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), body);
    }
}
