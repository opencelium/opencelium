package io.opencelium.core.user.store;

import java.util.Set;

/**
 * The change of an OpenCelium user that an admin makes: the fields that the change writes, and no other field. A field
 * that the change does not name keeps its value. The caller examined each value.
 *
 * @param changesEmail whether the change writes the email; without it the email keeps its value
 * @param email        the new email in any letter case, which the constructor turns into lower case; {@code null} with
 *                     {@code changesEmail} removes the email. Without {@code changesEmail} it must be {@code null}.
 * @param roles        the new roles, which replace the roles of the user; empty for a user without a role; {@code null}
 *                     keeps the roles
 * @param locked       the new lock state; {@code null} keeps the lock state
 * @throws IllegalArgumentException when the change has an email and does not write the email
 */
public record UserChange(boolean changesEmail, String email, Set<String> roles, Boolean locked) {

	public UserChange {
		if (email != null && !changesEmail) {
			throw new IllegalArgumentException("A change that keeps the email has no new email.");
		}
		email = UserDocument.lowerCaseEmail(email);
		roles = roles == null ? null : Set.copyOf(roles);
	}

	/** Whether the change writes no field, so that the user stays as it is. */
	public boolean isEmpty() {
		return !changesEmail && roles == null && locked == null;
	}

	/** The same change without the email: the email keeps its value. */
	public UserChange withoutEmail() {
		return new UserChange(false, null, roles, locked);
	}

	/** The same change without the roles: the roles keep their value. */
	public UserChange withoutRoles() {
		return new UserChange(changesEmail, email, null, locked);
	}

	/** Without the email: an email names a person. */
	@Override
	public String toString() {
		return "UserChange[changesEmail=" + changesEmail + ", roles=" + roles + ", locked=" + locked + "]";
	}

}
