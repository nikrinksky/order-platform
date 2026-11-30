package com.orderplatform.gateway.filter;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;

import java.security.Key;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtAuthGlobalFilterTest {

    private static final String SECRET =
            "unitTestSecretKeyForJwtAuthGlobalFilterAtLeast256BitsLong!!";

    private JwtAuthGlobalFilter filter;

    @BeforeEach
    void setUp() {
        filter = new JwtAuthGlobalFilter();
        ReflectionTestUtils.setField(filter, "secret", SECRET);
    }

    private Key signingKey() {
        return Keys.hmacShaKeyFor(SECRET.getBytes());
    }

    private String token(String tokenUse, Date expiration, Object roles) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("token_use", tokenUse);
        claims.put("userId", "user-42");
        if (roles != null) {
            claims.put("roles", roles);
        }
        return Jwts.builder()
                .setClaims(claims)
                .setExpiration(expiration)
                .signWith(signingKey(), SignatureAlgorithm.HS256)
                .compact();
    }

    /**
     * Runs the filter against a mocked exchange and reports the outcome:
     * 200 when the filter chain was invoked, otherwise the response status set by the filter.
     */
    private HttpStatus runFilter(HttpMethod method, String path,
            String authorizationHeader) {
        MockServerHttpRequest.BodyBuilder builder = MockServerHttpRequest.method(method, path);
        if (authorizationHeader != null) {
            builder.header("Authorization", authorizationHeader);
        }
        MockServerWebExchange exchange = MockServerWebExchange.from(builder.build());
        boolean[] chained = {false};
        GatewayFilterChain chain = e -> {
            chained[0] = true;
            return Mono.empty();
        };
        filter.filter(exchange, chain).block();
        if (chained[0]) {
            return HttpStatus.OK;
        }
        return HttpStatus.valueOf(exchange.getResponse().getStatusCode().value());
    }

    private HttpStatus runFilter(HttpMethod method, String path) {
        return runFilter(method, path, null);
    }

    @Test
    void shouldBlockInternalReserveEndpoint() {
        assertEquals(HttpStatus.FORBIDDEN,
                runFilter(HttpMethod.GET,
                        "/api/inventory/reserve", "Bearer whatever"));
    }

    @Test
    void shouldBlockInternalReleaseEndpoint() {
        assertEquals(HttpStatus.FORBIDDEN,
                runFilter(HttpMethod.GET,
                        "/api/inventory/release", "Bearer whatever"));
    }

    @Test
    void shouldBlockInternalCommitEndpoint() {
        assertEquals(HttpStatus.FORBIDDEN,
                runFilter(HttpMethod.GET,
                        "/api/inventory/commit", "Bearer whatever"));
    }

    @Test
    void shouldAllowFallbackWithoutToken() {
        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.GET, "/fallback/auth"));
    }

    @Test
    void shouldAllowLoginWithoutToken() {
        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.POST, "/api/auth/login"));
    }

    @Test
    void shouldAllowRegisterWithoutToken() {
        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.POST, "/api/auth/register"));
    }

    @Test
    void shouldAllowRefreshWithoutToken() {
        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.POST, "/api/auth/refresh"));
    }

    @Test
    void shouldAllowActuatorWithoutToken() {
        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.GET, "/actuator/health"));
    }

    /**
     * The OAuth2 handshake happens before the browser has a token of ours: the first request starts
     * the redirect to the provider, the second is the provider's callback. Answering either with a
     * 401 would show the caller an error instead of the consent screen.
     */
    @Test
    void shouldAllowTheOAuth2AuthorizationEndpointWithoutToken() {
        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.GET, "/oauth2/authorization/google"));
    }

    @Test
    void shouldAllowTheOAuth2CallbackWithoutToken() {
        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.GET, "/login/oauth2/code/github"));
    }

    @Test
    void shouldAllowPublicProductGet() {
        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.GET, "/api/products/1"));
    }

    /**
     * The Swagger UI is a browser page: it has no token to present, and the documents it loads
     * carry no data of their own, only the shape of the API.
     */
    @Test
    void shouldAllowSwaggerUiWithoutToken() {
        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.GET, "/swagger-ui.html"));
    }

    @Test
    void shouldAllowSwaggerUiResourcesWithoutToken() {
        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.GET, "/swagger-ui/swagger-ui-bundle.js"));
    }

    @Test
    void shouldAllowAggregatedDocumentWithoutToken() {
        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.GET, "/api-docs/order"));
    }

    @Test
    void shouldAllowServiceDocumentWithoutToken() {
        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.GET, "/v3/api-docs"));
    }

    /**
     * Turning the documentation off has to close it here too, otherwise the request would travel
     * downstream and come back as a 404 instead of an honest rejection.
     */
    @Test
    void shouldRejectDocumentationWhenDisabled() {
        ReflectionTestUtils.setField(filter, "docsEnabled", false);

        assertEquals(HttpStatus.UNAUTHORIZED,
                runFilter(HttpMethod.GET, "/swagger-ui.html"));
        assertEquals(HttpStatus.UNAUTHORIZED,
                runFilter(HttpMethod.GET, "/api-docs/order"));
    }

    /** A path that merely starts with a docs prefix is not a document. */
    @Test
    void shouldNotTreatLookalikePathAsDocumentation() {
        assertEquals(HttpStatus.UNAUTHORIZED,
                runFilter(HttpMethod.GET, "/api-documents"));
    }

    @Test
    void shouldRejectPublicProductPost() {
        assertEquals(HttpStatus.UNAUTHORIZED,
                runFilter(HttpMethod.POST, "/api/products"));
    }

    @Test
    void shouldRequireTokenForProtectedPath() {
        assertEquals(HttpStatus.UNAUTHORIZED,
                runFilter(HttpMethod.GET, "/api/orders"));
    }

    @Test
    void shouldRejectNonBearerHeader() {
        assertEquals(HttpStatus.UNAUTHORIZED,
                runFilter(HttpMethod.GET, "/api/orders",
                        "Basic dXNlcjpwYXNz"));
    }

    @Test
    void shouldPassValidAccessTokenAndForwardIdentity() {
        String token = token("access", new Date(System.currentTimeMillis() + 3_600_000),
                List.of("USER", "ADMIN"));
        MockServerHttpRequest.BodyBuilder builder = MockServerHttpRequest.method(
                HttpMethod.GET, "/api/orders")
                .header("Authorization", "Bearer " + token);
        MockServerWebExchange exchange = MockServerWebExchange.from(builder.build());

        Map<String, String> forwarded = new HashMap<>();
        GatewayFilterChain chain = e -> {
            forwarded.put("userId", e.getRequest().getHeaders().getFirst("X-User-Id"));
            forwarded.put("roles", e.getRequest().getHeaders().getFirst("X-User-Roles"));
            return Mono.empty();
        };
        filter.filter(exchange, chain).block();

        assertEquals("user-42", forwarded.get("userId"));
        assertEquals("USER,ADMIN", forwarded.get("roles"));
    }

    @Test
    void shouldForwardEmptyRolesWhenRolesClaimMissing() {
        String token = token("access", new Date(System.currentTimeMillis() + 3_600_000), null);
        MockServerHttpRequest.BodyBuilder builder = MockServerHttpRequest.method(
                HttpMethod.GET, "/api/orders")
                .header("Authorization", "Bearer " + token);
        MockServerWebExchange exchange = MockServerWebExchange.from(builder.build());

        Map<String, String> forwarded = new HashMap<>();
        GatewayFilterChain chain = e -> {
            forwarded.put("roles", e.getRequest().getHeaders().getFirst("X-User-Roles"));
            return Mono.empty();
        };
        filter.filter(exchange, chain).block();

        assertEquals("", forwarded.get("roles"));
    }

    @Test
    void shouldRejectExpiredAccessToken() {
        String token = token("access", new Date(System.currentTimeMillis() - 60_000), null);

        assertEquals(HttpStatus.UNAUTHORIZED,
                runFilter(HttpMethod.GET, "/api/orders",
                        "Bearer " + token));
    }

    @Test
    void shouldRejectRefreshTokenOnProtectedPath() {
        String token = token("refresh", new Date(System.currentTimeMillis() + 3_600_000), null);

        assertEquals(HttpStatus.UNAUTHORIZED,
                runFilter(HttpMethod.GET, "/api/orders",
                        "Bearer " + token));
    }

    @Test
    void shouldRejectTamperedSignature() {
        Key otherKey = Keys.hmacShaKeyFor((SECRET + "tampered").getBytes());
        String token = Jwts.builder()
                .setClaims(Map.of("token_use", "access", "userId", "user-42"))
                .setExpiration(new Date(System.currentTimeMillis() + 3_600_000))
                .signWith(otherKey, SignatureAlgorithm.HS256)
                .compact();

        assertEquals(HttpStatus.UNAUTHORIZED,
                runFilter(HttpMethod.GET, "/api/orders",
                        "Bearer " + token));
    }

    @Test
    void shouldHaveHighPrecedenceOrder() {
        assertEquals(-100, filter.getOrder());
    }

    @Test
    void shouldRejectRevokedAccessToken() {
        ReactiveStringRedisTemplate redisTemplate = mock(ReactiveStringRedisTemplate.class);
        when(redisTemplate.hasKey(anyString())).thenReturn(Mono.just(true));
        ReflectionTestUtils.setField(filter, "redisTemplate", redisTemplate);

        String token = token("access", new Date(System.currentTimeMillis() + 3_600_000),
                List.of("USER"));

        assertEquals(HttpStatus.UNAUTHORIZED,
                runFilter(HttpMethod.GET, "/api/orders", "Bearer " + token));
    }

    @Test
    void shouldPassAccessTokenThatIsNotRevoked() {
        ReactiveStringRedisTemplate redisTemplate = mock(ReactiveStringRedisTemplate.class);
        when(redisTemplate.hasKey(anyString())).thenReturn(Mono.just(false));
        ReflectionTestUtils.setField(filter, "redisTemplate", redisTemplate);

        String token = token("access", new Date(System.currentTimeMillis() + 3_600_000),
                List.of("USER"));

        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.GET, "/api/orders", "Bearer " + token));
    }

    /**
     * An unreachable Redis must not turn into a gateway outage: the token is accepted.
     */
    @Test
    void shouldAcceptTokenWhenRedisIsUnreachable() {
        ReactiveStringRedisTemplate redisTemplate = mock(ReactiveStringRedisTemplate.class);
        when(redisTemplate.hasKey(anyString()))
                .thenReturn(Mono.error(new RuntimeException("Redis is down")));
        ReflectionTestUtils.setField(filter, "redisTemplate", redisTemplate);

        String token = token("access", new Date(System.currentTimeMillis() + 3_600_000),
                List.of("USER"));

        assertEquals(HttpStatus.OK,
                runFilter(HttpMethod.GET, "/api/orders", "Bearer " + token));
    }

    /**
     * A public route carries no validated token, so identity headers arriving with the request are
     * unauthenticated claims. Forwarding them would let a client pick any user id - and with it
     * that user's rate limit bucket - without proving anything.
     */
    @Test
    void shouldStripClientSuppliedIdentityHeadersOnPublicPath() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/products/1")
                        .header("X-User-Id", "somebody-else")
                        .header("X-User-Roles", "ROLE_ADMIN")
                        .build());

        Map<String, String> forwarded = new HashMap<>();
        GatewayFilterChain chain = e -> {
            forwarded.put("userId", e.getRequest().getHeaders().getFirst("X-User-Id"));
            forwarded.put("roles", e.getRequest().getHeaders().getFirst("X-User-Roles"));
            return Mono.empty();
        };
        filter.filter(exchange, chain).block();

        assertEquals(null, forwarded.get("userId"));
        assertEquals(null, forwarded.get("roles"));
    }

    /**
     * The validated token is what vouches for the identity, so on a protected route the headers
     * have to be replaced even when the client sent its own values.
     */
    @Test
    void shouldOverwriteClientSuppliedIdentityHeadersOnProtectedPath() {
        String token = token("access", new Date(System.currentTimeMillis() + 3_600_000),
                List.of("USER"));
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/orders")
                        .header("Authorization", "Bearer " + token)
                        .header("X-User-Id", "somebody-else")
                        .header("X-User-Roles", "ROLE_ADMIN")
                        .build());

        Map<String, String> forwarded = new HashMap<>();
        GatewayFilterChain chain = e -> {
            forwarded.put("userId", e.getRequest().getHeaders().getFirst("X-User-Id"));
            forwarded.put("roles", e.getRequest().getHeaders().getFirst("X-User-Roles"));
            return Mono.empty();
        };
        filter.filter(exchange, chain).block();

        assertEquals("user-42", forwarded.get("userId"));
        assertEquals("USER", forwarded.get("roles"));
    }
}

