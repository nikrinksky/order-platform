package com.orderplatform.auth.integration;

import com.orderplatform.auth.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Boots the service with the OAuth2 login switched on and dummy credentials.
 *
 * <p>Nothing here talks to Google or GitHub: what is checked is the wiring that only exists at
 * runtime - that the registrations are published, that the security chain exposes the endpoints,
 * and that the state of a pending login survives in the cookie rather than in a session.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.oauth2.enabled=true",
        "app.oauth2.providers.google.client-id=test-google-client",
        "app.oauth2.providers.google.client-secret=test-google-secret",
        "app.oauth2.providers.github.client-id=test-github-client",
        "app.oauth2.providers.github.client-secret=test-github-secret",
        "app.oauth2.failure-redirect-uri=http://localhost:3000/login"
})
class OAuth2LoginIntegrationTest extends AbstractIntegrationTest {

    private static final String STATE_COOKIE = "oauth2_auth_request";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldRedirectToGoogleWithoutAToken() throws Exception {
        mockMvc.perform(get("/oauth2/authorization/google"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("https://accounts.google.com/**"))
                .andExpect(result -> assertThat(stateCookie(result)).isNotNull());
    }

    @Test
    void shouldRedirectToGitHubWithoutAToken() throws Exception {
        mockMvc.perform(get("/oauth2/authorization/github"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("https://github.com/**"));
    }

    /**
     * The state is what ties the callback to the request that started it. It has to travel in the
     * cookie, because the service keeps no session: the same browser sending the same cookie back
     * is the only thing that proves the login is the one it began.
     */
    @Test
    void shouldKeepTheStateInACookieRatherThanInASession() throws Exception {
        MvcResult started = mockMvc.perform(get("/oauth2/authorization/google"))
                .andReturn();

        assertThat(started.getResponse().getHeader("Set-Cookie"))
                .contains(STATE_COOKIE)
                .contains("HttpOnly")
                .contains("SameSite=Lax");
        // A session-based repository would have set JSESSIONID here
        assertThat(started.getResponse().getHeader("Set-Cookie")).doesNotContain("JSESSIONID");
        assertThat(started.getRequest().getSession(false)).isNull();
    }

    /**
     * A callback that does not match the state of the started flow is rejected before any call to
     * the provider is made - and answered with the configured failure redirect, not with a 500.
     */
    @Test
    void shouldRejectACallbackWithAForeignState() throws Exception {
        MvcResult started = mockMvc.perform(get("/oauth2/authorization/google")).andReturn();

        mockMvc.perform(get("/login/oauth2/code/google")
                        .param("code", "authorization-code")
                        .param("state", "some-other-state")
                        .cookie(stateCookie(started)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("http://localhost:3000/login?error=oauth2_login_failed"));
    }

    private static Cookie stateCookie(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie(STATE_COOKIE);
        assertThat(cookie).isNotNull();
        return cookie;
    }
}
