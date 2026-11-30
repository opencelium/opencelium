package io.opencelium.core.user;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.opencelium.common.tenant.TenantId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Core keeps the email of a user in lower case, whatever the writer gives, so a login compares it without the case.
 * A local OpenCelium user has a password in core and no OIDC link; only such a user can have TOTP.
 */
class UserDocumentTest {

	private static final Instant NOW = Instant.parse("2026-11-20T10:00:00Z");

	private static final UserDocument.OidcLink OIDC_LINK = new UserDocument.OidcLink(
			"https://idp.example.com/realms/oc", "5d4c3b2a-1f0e-4d9c-8b7a-6f5e4d3c2b1a");

	@Test
	void constructorTurnsTheEmailIntoLowerCaseWhenItHasUpperCaseLetters() {
		var user = new UserDocument(null, TenantId.SELF_HOST.value(), "alice", "Alice.Smith@Example.COM", "{noop}x",
				Set.of(), false, NOW, false, false, NOW);

		assertThat(user.email()).isEqualTo("alice.smith@example.com");
	}

	@Test
	void isLocalReturnsTrueWhenTheUserHasAPasswordAndNoOidcLink() {
		assertThat(aUser("{noop}x", List.of()).isLocal()).isTrue();
	}

	@Test
	void isLocalReturnsFalseWhenTheUserHasAPasswordAndAnOidcLink() {
		assertThat(aUser("{noop}x", List.of(OIDC_LINK)).isLocal()).isFalse();
	}

	@Test
	void isLocalReturnsFalseWhenTheUserHasNoPassword() {
		assertThat(aUser(null, List.of()).isLocal()).isFalse();
	}

	@Test
	void isLocalReturnsFalseWhenAnOidcLoginMadeTheUser() {
		assertThat(aUser(null, List.of(OIDC_LINK)).isLocal()).isFalse();
	}

	/** @param passwordHash the password hash, or {@code null} for a user without a password */
	private static UserDocument aUser(String passwordHash, List<UserDocument.OidcLink> oidcLinks) {
		return new UserDocument(null, TenantId.SELF_HOST.value(), "alice", null, passwordHash, Set.of(), false, NOW,
				false, false, NOW, oidcLinks);
	}

}
