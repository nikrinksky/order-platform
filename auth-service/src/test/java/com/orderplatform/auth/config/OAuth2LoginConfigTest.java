package com.orderplatform.auth.config;

import com.orderplatform.auth.oauth2.OAuth2LoginFailureHandler;
import com.orderplatform.auth.oauth2.OAuth2LoginSuccessHandler;
import org.junit.jupiter.api.Test;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The switch that keeps the login out of the chain when it is not configured.
 */
class OAuth2LoginConfigTest {

    private final OAuth2Properties properties = new OAuth2Properties();

    @SuppressWarnings("unchecked")
    private final AuthorizationRequestRepository<OAuth2AuthorizationRequest> repository =
            mock(AuthorizationRequestRepository.class);

    private final OAuth2LoginConfig config = new OAuth2LoginConfig(properties, repository,
            mock(OAuth2LoginSuccessHandler.class), mock(OAuth2LoginFailureHandler.class));

    @Test
    void shouldReportTheFeatureAsOffByDefault() {
        org.assertj.core.api.Assertions.assertThat(config.isEnabled()).isFalse();
    }

    @Test
    void shouldReportTheFeatureAsOnWhenConfigured() {
        properties.setEnabled(true);

        org.assertj.core.api.Assertions.assertThat(config.isEnabled()).isTrue();
    }

    @Test
    void shouldAddTheLoginToTheChain() throws Exception {
        HttpSecurity http = mock(HttpSecurity.class, org.mockito.Mockito.RETURNS_SELF);
        when(http.oauth2Login(any())).thenReturn(http);

        config.configure(http);

        verify(http).oauth2Login(any());
    }
}
