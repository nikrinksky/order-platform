package com.orderplatform.auth.oauth2;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderplatform.auth.config.OAuth2Properties;
import com.orderplatform.auth.model.Role;
import com.orderplatform.auth.model.User;
import com.orderplatform.auth.service.TokenIssuer;
import com.orderplatform.auth.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The handler is where a provider login becomes a login on this platform: the account is created
 * and the caller leaves with our own tokens, not with Google's.
 */
class OAuth2LoginSuccessHandlerTest {

    private UserService userService;
    private TokenIssuer tokenIssuer;
    private OAuth2Properties properties;
    private OAuth2LoginSuccessHandler handler;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        tokenIssuer = mock(TokenIssuer.class);
        properties = new OAuth2Properties();
        handler = new OAuth2LoginSuccessHandler(userService, tokenIssuer, properties,
                new ObjectMapper());
    }

    private static OAuth2AuthenticationToken token() {
        OAuth2User principal = new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("sub", "1234", "email", "olga@example.com", "given_name", "Olga"), "sub");
        return new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "google");
    }

    private static User account() {
        return User.builder()
                .id("user-id")
                .email("olga@example.com")
                .password("hash")
                .roles(Set.of(Role.ROLE_USER))
                .isActive(true)
                .build();
    }

    private void stubAccountAndTokens() {
        when(userService.ensureSocialUser("olga@example.com", "Olga", ""))
                .thenReturn(account());
        when(tokenIssuer.issueTokens(any(User.class), any(User.class)))
                .thenReturn(Map.of("accessToken", "access-token", "refreshToken", "refresh-token"));
    }

    @Test
    void shouldCreateTheAccountAndAnswerWithTheTokenPair() throws Exception {
        stubAccountAndTokens();
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(new MockHttpServletRequest(), response, token());

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).isEqualTo("application/json");
        assertThat(response.getContentAsString()).contains("access-token", "refresh-token");
        verify(userService).ensureSocialUser("olga@example.com", "Olga", "");
    }

    @Test
    void shouldRedirectWithTheTokensWhenAClientUrlIsConfigured() throws Exception {
        stubAccountAndTokens();
        properties.setSuccessRedirectUri("http://localhost:3000/oauth2/redirect");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(new MockHttpServletRequest(), response, token());

        assertThat(response.getRedirectedUrl())
                .isEqualTo("http://localhost:3000/oauth2/redirect"
                        + "?accessToken=access-token&refreshToken=refresh-token");
    }

    @Test
    void shouldAppendTheTokensToAnExistingQuery() throws Exception {
        stubAccountAndTokens();
        properties.setSuccessRedirectUri("http://localhost:3000/oauth2/redirect?lang=ru");
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(new MockHttpServletRequest(), response, token());

        assertThat(response.getRedirectedUrl()).startsWith("http://localhost:3000/oauth2/redirect?lang=ru&");
    }

    /**
     * The handler only runs on the OAuth2 filter, so any other authentication there means the
     * configuration is broken; answering with a token pair would hide that.
     */
    @Test
    void shouldRefuseANonOAuth2Authentication() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.onAuthenticationSuccess(new MockHttpServletRequest(), response,
                new UsernamePasswordAuthenticationToken("user", "password", List.of()));

        assertThat(response.getStatus()).isEqualTo(401);
        verify(tokenIssuer, never()).issueTokens(any(), any());
        verify(userService, never()).ensureSocialUser(any(), any(), any());
    }

    /**
     * The token subject has to be the account's email, exactly as for a password login: that is how
     * the services and the refresh flow resolve the caller.
     */
    @Test
    void shouldIssueTheTokensForTheAccountBehindTheProfile() throws Exception {
        stubAccountAndTokens();

        handler.onAuthenticationSuccess(new MockHttpServletRequest(), new MockHttpServletResponse(),
                token());

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(tokenIssuer).issueTokens(captor.capture(), any(User.class));
        assertThat(captor.getValue().getEmail()).isEqualTo("olga@example.com");
        assertThat(captor.getValue().getUsername()).isEqualTo("olga@example.com");
    }
}
