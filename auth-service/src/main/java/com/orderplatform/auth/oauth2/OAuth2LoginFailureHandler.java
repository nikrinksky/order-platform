package com.orderplatform.auth.oauth2;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderplatform.auth.config.OAuth2Properties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.util.Map;

/**
 * Answers a login the provider did not complete.
 *
 * <p>The reason is logged, not returned: it comes from the provider and can name the account, the
 * client or the configuration, none of which belongs in a response a stranger can read. The caller
 * gets one fixed error code, which is what a front end can act on.
 */
@Component
@RequiredArgsConstructor
public class OAuth2LoginFailureHandler implements AuthenticationFailureHandler {

    private static final Logger log = LoggerFactory.getLogger(OAuth2LoginFailureHandler.class);

    private static final String ERROR_PARAM = "error";

    private static final String ERROR_CODE = "oauth2_login_failed";

    private final OAuth2Properties properties;
    private final ObjectMapper objectMapper;

    /**
     * Redirects or answers with a {@code 401}, depending on the configuration.
     *
     * @param request the callback request
     * @param response the response to answer with
     * @param exception what went wrong, logged but not returned
     * @throws IOException when the response cannot be written
     */
    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
                                        AuthenticationException exception) throws IOException {
        log.warn("OAuth2 login failed: {}", exception.getMessage());

        if (StringUtils.hasText(properties.getFailureRedirectUri())) {
            response.sendRedirect(UriComponentsBuilder
                    .fromUriString(properties.getFailureRedirectUri())
                    .queryParam(ERROR_PARAM, ERROR_CODE)
                    .build()
                    .toUriString());
            return;
        }

        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), Map.of("error", ERROR_CODE));
    }
}
