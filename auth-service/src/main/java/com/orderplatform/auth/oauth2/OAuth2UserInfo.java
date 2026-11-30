package com.orderplatform.auth.oauth2;

import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.util.StringUtils;

import java.util.Map;

/**
 * The account behind a social profile, normalized across providers.
 *
 * <p>Each provider names things differently: Google returns {@code given_name}/{@code family_name}
 * and always an address, GitHub returns one {@code name} and hides the address unless the
 * {@code user:email} scope was granted. The rest of the flow only knows this record, so the
 * differences live in one place instead of leaking into the login handler.
 *
 * @param registrationId provider the profile came from
 * @param email verified email address, or the provider's placeholder address
 * @param firstName given name, never null but possibly empty
 * @param lastName family name, never null but possibly empty
 */
public record OAuth2UserInfo(String registrationId, String email, String firstName, String lastName) {

    private static final String EMAIL_ATTRIBUTE = "email";
    private static final String GIVEN_NAME_ATTRIBUTE = "given_name";
    private static final String FAMILY_NAME_ATTRIBUTE = "family_name";
    private static final String NAME_ATTRIBUTE = "name";
    private static final String LOGIN_ATTRIBUTE = "login";

    /**
     * Domain GitHub uses for the placeholder addresses it hands out to accounts that hide theirs.
     * Registering such an account still works, and the address cannot collide with a real mailbox.
     */
    private static final String GITHUB_PLACEHOLDER_DOMAIN = "@users.noreply.github.com";

    /**
     * Reads the profile out of the authenticated principal.
     *
     * @param registrationId provider the profile came from
     * @param user the principal returned by the provider
     * @return the normalized profile
     * @throws OAuth2AuthenticationException when the provider returned no usable identity
     */
    public static OAuth2UserInfo from(String registrationId, OAuth2User user) {
        Map<String, Object> attributes = user.getAttributes();

        String email = text(attributes.get(EMAIL_ATTRIBUTE));
        if (!StringUtils.hasText(email)) {
            email = placeholderEmail(attributes);
        }
        if (!StringUtils.hasText(email)) {
            throw new OAuth2AuthenticationException(new OAuth2Error("email_not_available"),
                    "The provider " + registrationId + " returned no email address");
        }

        String firstName = text(attributes.get(GIVEN_NAME_ATTRIBUTE));
        String lastName = text(attributes.get(FAMILY_NAME_ATTRIBUTE));
        if (!StringUtils.hasText(firstName) && !StringUtils.hasText(lastName)) {
            String fullName = firstNonBlank(text(attributes.get(NAME_ATTRIBUTE)),
                    text(attributes.get(LOGIN_ATTRIBUTE)));
            int separator = fullName.indexOf(' ');
            firstName = separator < 0 ? fullName : fullName.substring(0, separator);
            lastName = separator < 0 ? "" : fullName.substring(separator + 1).trim();
        }

        // A provider that returns only one of the two names leaves the other absent, not empty:
        // the record promises a string so callers do not have to handle a third case
        return new OAuth2UserInfo(registrationId, email, nullToEmpty(firstName), nullToEmpty(lastName));
    }

    /**
     * Builds the placeholder address GitHub can be asked for.
     *
     * @param attributes the principal attributes
     * @return the placeholder address, or null when the provider returned no login either
     */
    private static String placeholderEmail(Map<String, Object> attributes) {
        String login = text(attributes.get(LOGIN_ATTRIBUTE));
        return StringUtils.hasText(login) ? login + GITHUB_PLACEHOLDER_DOMAIN : null;
    }

    private static String firstNonBlank(String first, String second) {
        return StringUtils.hasText(first) ? first : (second == null ? "" : second);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }
}
