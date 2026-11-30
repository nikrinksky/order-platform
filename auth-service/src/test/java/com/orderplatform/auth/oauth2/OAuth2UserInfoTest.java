package com.orderplatform.auth.oauth2;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The mapping is what makes "Sign in with Google" and "Sign in with GitHub" produce the same
 * account, so the differences between their profiles are pinned down here.
 */
class OAuth2UserInfoTest {

    private static OAuth2User user(Map<String, Object> attributes) {
        return new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")), attributes, "id");
    }

    @Test
    void shouldMapAGoogleProfile() {
        OAuth2UserInfo info = OAuth2UserInfo.from("google", user(Map.of(
                "id", 1,
                "sub", "1234567890",
                "email", "olga@example.com",
                "given_name", "Olga",
                "family_name", "Leonova")));

        assertThat(info.registrationId()).isEqualTo("google");
        assertThat(info.email()).isEqualTo("olga@example.com");
        assertThat(info.firstName()).isEqualTo("Olga");
        assertThat(info.lastName()).isEqualTo("Leonova");
    }

    @Test
    void shouldMapAGitHubProfile() {
        OAuth2UserInfo info = OAuth2UserInfo.from("github", user(Map.of(
                "id", 42,
                "login", "olga",
                "name", "Olga Leonova",
                "email", "olga@example.com")));

        assertThat(info.email()).isEqualTo("olga@example.com");
        assertThat(info.firstName()).isEqualTo("Olga");
        assertThat(info.lastName()).isEqualTo("Leonova");
    }

    /**
     * GitHub hides the address unless the {@code user:email} scope was granted. The login still has
     * to work: a placeholder address keeps the account unique without colliding with a real one.
     */
    @Test
    void shouldFallBackToTheGitHubPlaceholderAddress() {
        OAuth2UserInfo info = OAuth2UserInfo.from("github", user(Map.of(
                "id", 42,
                "login", "olga")));

        assertThat(info.email()).isEqualTo("olga@users.noreply.github.com");
        // Nothing but the login is known, so it becomes the name rather than leaving it empty
        assertThat(info.firstName()).isEqualTo("olga");
        assertThat(info.lastName()).isEmpty();
    }

    @Test
    void shouldUseTheLoginWhenTheNameIsMissing() {
        OAuth2UserInfo info = OAuth2UserInfo.from("github", user(Map.of(
                "id", 42,
                "login", "olga",
                "email", "olga@example.com")));

        assertThat(info.firstName()).isEqualTo("olga");
        assertThat(info.lastName()).isEmpty();
    }

    @Test
    void shouldNotSplitASingleWordName() {
        OAuth2UserInfo info = OAuth2UserInfo.from("github", user(Map.of(
                "id", 42,
                "name", "Olga",
                "login", "olga",
                "email", "olga@example.com")));

        assertThat(info.firstName()).isEqualTo("Olga");
        assertThat(info.lastName()).isEmpty();
    }

    /**
     * A provider that returns neither an address nor a login cannot be turned into an account: the
     * caller has to be told, not handed a user with a null identity.
     */
    @Test
    void shouldRejectAProfileWithoutAnIdentity() {
        OAuth2User anonymous = user(Map.of("id", 42));

        assertThatThrownBy(() -> OAuth2UserInfo.from("github", anonymous))
                .isInstanceOf(OAuth2AuthenticationException.class)
                .hasMessageContaining("no email address");
    }
}
