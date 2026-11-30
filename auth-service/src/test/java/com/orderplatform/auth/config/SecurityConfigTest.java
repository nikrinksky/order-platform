package com.orderplatform.auth.config;

import com.orderplatform.auth.security.JwtAuthenticationFilter;
import com.orderplatform.auth.service.CustomUserDetailsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.DefaultSecurityFilterChain;
import org.springframework.security.web.SecurityFilterChain;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SecurityConfigTest {

    private SecurityConfig securityConfig;
    private OAuth2LoginConfig oauth2LoginConfig;
    private AuthenticationProvider authenticationProvider;

    @BeforeEach
    void setUp() {
        oauth2LoginConfig = mock(OAuth2LoginConfig.class);
        authenticationProvider = mock(AuthenticationProvider.class);
        securityConfig = new SecurityConfig(mock(JwtAuthenticationFilter.class), oauth2LoginConfig);
    }

    @Test
    void shouldCreateAuthenticationProvider() {
        AuthenticationProvider provider = new AuthenticationConfig().authenticationProvider(
                mock(CustomUserDetailsService.class), new PasswordEncoderConfig().passwordEncoder());

        assertNotNull(provider);
        assertInstanceOf(DaoAuthenticationProvider.class, provider);
    }

    @Test
    void shouldCreateSecurityFilterChain() throws Exception {
        HttpSecurity http = mock(HttpSecurity.class, RETURNS_SELF);
        DefaultSecurityFilterChain chain = mock(DefaultSecurityFilterChain.class);
        when(http.build()).thenReturn(chain);

        SecurityFilterChain result = securityConfig.securityFilterChain(http, authenticationProvider);

        assertNotNull(result);
        verify(http).csrf(any());
        verify(http).authorizeHttpRequests(any());
        // Off by default: no provider credentials means no login to add
        verify(oauth2LoginConfig, never()).configure(any());
    }

    @Test
    void shouldAddTheOAuth2LoginWhenItIsEnabled() throws Exception {
        HttpSecurity http = mock(HttpSecurity.class, RETURNS_SELF);
        when(http.build()).thenReturn(mock(DefaultSecurityFilterChain.class));
        when(oauth2LoginConfig.isEnabled()).thenReturn(true);

        securityConfig.securityFilterChain(http, authenticationProvider);

        verify(oauth2LoginConfig).configure(http);
    }

    @Test
    void shouldCreateAuthenticationManager() throws Exception {
        AuthenticationConfiguration config = mock(AuthenticationConfiguration.class);
        when(config.getAuthenticationManager())
                .thenReturn(mock(org.springframework.security.authentication.AuthenticationManager.class));

        assertNotNull(new AuthenticationConfig().authenticationManager(config));
    }
}