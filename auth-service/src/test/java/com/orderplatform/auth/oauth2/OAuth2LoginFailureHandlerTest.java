package com.orderplatform.auth.oauth2;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderplatform.auth.config.OAuth2Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A failed login has to tell the caller that it failed and nothing else: the reason comes from the
 * provider and can name the account or the client configuration.
 */
class OAuth2LoginFailureHandlerTest {

    private OAuth2Properties properties;
    private OAuth2LoginFailureHandler handler;

    @BeforeEach
    void setUp() {
        properties = new OAuth2Properties();
        handler = new OAuth2LoginFailureHandler(properties, new ObjectMapper());
    }

    @Test
    void shouldAnswerWithAFixedErrorCode() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationFailure(new MockHttpServletRequest(), response,
                new BadCredentialsException("client secret of google is wrong"));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).isEqualTo("application/json");
        assertThat(response.getContentAsString()).isEqualTo("{\"error\":\"oauth2_login_failed\"}");
        assertThat(response.getContentAsString()).doesNotContain("client secret");
    }

    @Test
    void shouldRedirectToTheConfiguredFailureUrl() throws Exception {
        properties.setFailureRedirectUri("http://localhost:3000/login?failed=1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationFailure(new MockHttpServletRequest(), response,
                new BadCredentialsException("denied"));

        assertThat(response.getRedirectedUrl())
                .isEqualTo("http://localhost:3000/login?failed=1&error=oauth2_login_failed");
    }
}
