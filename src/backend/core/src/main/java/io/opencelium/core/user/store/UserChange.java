package io.opencelium.core.user.store;

import java.util.Set;

public record UserChange(boolean changesEmail, String email, Set<String> roles, Boolean locked) {

	public UserChange {
		if (email != null && !changesEmail) {
			throw new IllegalArgumentException("A change that keeps the email has no new email.");
		}
		email = UserDocument.lowerCaseEmail(email);
		roles = roles == null ? null : Set.copyOf(roles);
	}

	public boolean isEmpty() {
		return !changesEmail && roles == null && locked == null;
	}

	public UserChange withoutEmail() {
		return new UserChange(false, null, roles, locked);
	}

	public UserChange withoutRoles() {
		return new UserChange(changesEmail, email, null, locked);
	}

	/** Without the email: it names a person. */
	@Override
	public String toString() {
		return "UserChange[changesEmail=" + changesEmail + ", roles=" + roles + ", locked=" + locked + "]";
	}

}
