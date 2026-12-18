package io.opencelium.core.user;

import java.util.NoSuchElementException;
import java.util.Optional;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * The accounts of the users of the current tenant: the first admin, the passwords and the lookups for a login. Each
 * operation stops with {@link NoCurrentTenantException} without a current tenant. Passwords arrive as {@code char[]}
 * and are zeroed once hashed, also when the call fails; they are never logged or returned. The login reads a user with
 * {@link #findByUsername} or {@link #findByEmail} and compares the password itself.
 */
public interface UserService {

	String ADMIN_ROLE = Roles.ADMIN;

	/**
	 * Creates the first admin of the current tenant.
	 *
	 * @throws AdminAlreadyExistsException when the tenant has an admin, so a repeated setup cannot add a second one
	 */
	UserCreated createAdmin(CreateAdminCommand command);

	/**
	 * Replaces the password with one the user chose, and unlocks a locked user.
	 *
	 * @throws NoSuchElementException when no user of the current tenant has this id
	 */
	void changePassword(String userId, char[] newPassword);

	/**
	 * The user of the current tenant with exactly this username: {@code Admin} does not find the user {@code admin}.
	 * The user holds the password hash, for the comparison of a login.
	 */
	Optional<UserAccount> findByUsername(String username);

	/**
	 * The user of the current tenant with this email, compared without a difference between upper case and lower case:
	 * {@code Alice@Example.com} finds the user with the email {@code alice@example.com}. The user holds the password
	 * hash, for the comparison of a login.
	 */
	Optional<UserAccount> findByEmail(String email);

	/** The user of the current tenant with this ID. */
	Optional<UserAccount> findById(String id);

	/** Whether the current tenant has an admin. */
	boolean adminExists();

	/** Whether the current tenant has a user of any role. */
	boolean anyUserExists();

}
