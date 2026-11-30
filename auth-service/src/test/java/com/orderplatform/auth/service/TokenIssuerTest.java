package com.orderplatform.auth.service;

import com.orderplatform.auth.dto.UserDto;
import com.orderplatform.auth.model.Role;
import com.orderplatform.auth.model.User;
import com.orderplatform.auth.security.JwtService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The OAuth2 login issues its tokens through this service, so the claims have to be the same ones
 * the password login puts in: the gateway and the services read the id and the roles out of them.
 */
@ExtendWith(MockitoExtension.class)
class TokenIssuerTest {

    @Mock
    private JwtService jwtService;

    @Mock
    private UserMapper userMapper;

    @InjectMocks
    private TokenIssuer tokenIssuer;

    @Test
    @SuppressWarnings("unchecked")
    void testIssueTokens_CarriesTheIdentityOfTheAccount() {
        User user = User.builder()
                .id("123")
                .email("test@example.com")
                .password("encoded")
                .firstName("Test")
                .lastName("User")
                .roles(Set.of(Role.ROLE_USER))
                .isActive(true)
                .build();
        UserDetails userDetails = org.springframework.security.core.userdetails.User
                .withUsername("test@example.com")
                .password("encoded")
                .authorities("ROLE_USER")
                .build();

        when(jwtService.generateToken(any(Map.class), eq(userDetails))).thenReturn("access-token");
        when(jwtService.generateRefreshToken(userDetails)).thenReturn("refresh-token");
        when(userMapper.toDto(user)).thenReturn(UserDto.builder()
                .id("123")
                .email("test@example.com")
                .firstName("Test")
                .lastName("User")
                .roles(Set.of("ROLE_USER"))
                .build());

        Map<String, Object> response = tokenIssuer.issueTokens(user, userDetails);

        assertThat(response.get("accessToken")).isEqualTo("access-token");
        assertThat(response.get("refreshToken")).isEqualTo("refresh-token");
        assertThat(response.get("tokenType")).isEqualTo("Bearer");
        assertThat(response.get("expiresIn")).isEqualTo(3600000L);
        assertThat(response.get("refreshExpiresIn")).isEqualTo(604800000L);
        assertThat(response.get("user")).isInstanceOf(UserDto.class);

        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(jwtService).generateToken(captor.capture(), eq(userDetails));
        assertThat(captor.getValue()).containsEntry("userId", "123");
        assertThat(captor.getValue().get("roles")).isEqualTo(List.of("ROLE_USER"));
    }
}
