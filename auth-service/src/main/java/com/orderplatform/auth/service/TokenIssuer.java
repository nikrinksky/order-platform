/**
 * Service for issuing token pairs.
 */
package com.orderplatform.auth.service;

import com.orderplatform.auth.AuthConstants;
import com.orderplatform.auth.model.Role;
import com.orderplatform.auth.model.User;
import com.orderplatform.auth.security.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * Issues an access/refresh pair for an account that has already been authenticated.
 *
 * <p>Shared by the password login, the token refresh and the OAuth2 login, so the claims and the
 * response shape cannot drift between them: a token from a social login has to be accepted by the
 * same filters and carry the same identity as one from the login form.
 *
 * <p>It deliberately knows nothing about {@code AuthenticationManager}: it hands out tokens for an
 * identity someone else established. That also keeps the security configuration out of a
 * dependency cycle - the OAuth2 handler needs this service, and the handler is wired into the
 * filter chain, while the manager is built from the very same configuration.
 */
@Service
@RequiredArgsConstructor
public class TokenIssuer {

    private final JwtService jwtService;
    private final UserMapper userMapper;

    /**
     * Issues a token pair for an account.
     *
     * @param user the authenticated account
     * @param userDetails details the token subject is built from
     * @return a map containing access token, refresh token, and user info
     */
    public Map<String, Object> issueTokens(User user, UserDetails userDetails) {
        Map<String, Object> extraClaims = new HashMap<>();
        extraClaims.put(JwtService.USER_ID_CLAIM, user.getId());
        extraClaims.put(JwtService.ROLES_CLAIM, user.getRoles().stream()
                .map(Role::getAuthority)
                .toList());

        String accessToken = jwtService.generateToken(extraClaims, userDetails);
        String refreshToken = jwtService.generateRefreshToken(userDetails);

        Map<String, Object> response = new HashMap<>();
        response.put("accessToken", accessToken);
        response.put("refreshToken", refreshToken);
        response.put("tokenType", "Bearer");
        response.put("expiresIn", AuthConstants.ACCESS_TOKEN_EXPIRATION);
        response.put("refreshExpiresIn", AuthConstants.REFRESH_TOKEN_EXPIRATION);
        response.put("user", userMapper.toDto(user));

        return response;
    }
}
