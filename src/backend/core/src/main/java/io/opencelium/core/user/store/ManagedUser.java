package io.opencelium.core.user.store;

import java.util.Objects;
import java.util.Set;

public record ManagedUser(String id, String username, String email, Set<String> roles, boolean locked, boolean totpOn,
		LoginStrategy loginStrategy) {

	public ManagedUser {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(username, "username");
		Objects.requireNonNull(loginStrategy, "loginStrategy");
		roles = roles == null ? Set.of() : Set.copyOf(roles);
	}

	static ManagedUser of(UserDocument user) {
		LoginStrategy strategy = user.ldapLink() != null ? LoginStrategy.LDAP
				: !user.oidcLinks().isEmpty() ? LoginStrategy.OIDC : LoginStrategy.LOCAL;
		return new ManagedUser(user.id(), user.username(), user.email(), user.roles(), user.isLoginRefused(),
				user.isTotpOn(), strategy);
	}

	/** Without the username and the email: a username can be an email too. */
	@Override
	public String toString() {
		return "ManagedUser[id=" + id + ", roles=" + roles + ", locked=" + locked + "]";
	}

}
