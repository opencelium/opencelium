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
	 * Replaces the password of a local user with a new one that the user chose, after it compared the current password.
	 * The operation writes only the password hash: the lock state, the email, the roles and the TOTP data stay, and the
	 * operation ends no session, so the caller does that after the write. It examines the user in this order, and the
	 * first rule that fails gives the result and changes nothing: no user of the current tenant has the ID, the user
	 * keeps its password in core only (a password hash, no link to an LDAP directory or to an IdP), the user is not
	 * locked, and the current password is the password of the user. The write is 1 conditional update that applies only
	 * while the user is still local, is not locked, and has the password hash that the comparison used. When another
	 * write changed the user after the read, for example a new password of an admin or a lock, nothing is written and
	 * the operation examines the user again, so the caller gets the result of the new state, for example
	 * {@link OwnPasswordResult.Locked} or {@link OwnPasswordResult.WrongPassword}.
	 * <p>
	 * Both arrays are zeroed before the method returns, also when it fails. The new password must follow the
	 * {@linkplain PasswordRules password rules}: the caller examines it first.
	 *
	 * @param userId          the user ID
	 * @param currentPassword the password that the user gave as its current password
	 * @param newPassword     the new password
	 * @throws IllegalArgumentException when the new password breaks a password rule
	 * @throws IllegalStateException when each of 3 tries finds that another write changed the user after the read
	 */
	OwnPasswordResult changeOwnPassword(String userId, char[] currentPassword, char[] newPassword);

	/**
	 * Replaces the email of a local user with a new one, after it compared the current password. The email is kept in
	 * lower case, and the operation writes only it. It ends no session. The checks of {@link #changeOwnPassword} run in
	 * the same order. After them, another user that has the new email, in any letter case, or has it as its username
	 * gives {@link OwnEmailResult.EmailTaken}, also when a unique index refuses the email at the write. The own email of
	 * the user in another letter case is no conflict. The write is 1 conditional update that applies only while the user
	 * is still local, is not locked, and has the password hash that the comparison used; when another write changed the
	 * user after the read, the operation examines the user again, as {@link #changeOwnPassword} does.
	 * <p>
	 * The array of the current password is zeroed before the method returns, also when it fails. The email must have
	 * the {@linkplain EmailForm form of an email}: the caller examines it first.
	 *
	 * @param userId          the user ID
	 * @param currentPassword the password that the user gave as its current password
	 * @param email           the new email
	 * @throws IllegalArgumentException when the email has not the form of an email
	 * @throws IllegalStateException when each of 3 tries finds that another write changed the user after the read
	 */
	OwnEmailResult changeOwnEmail(String userId, char[] currentPassword, String email);

	/**
	 * The user of the current tenant with exactly this username: {@code Admin} does not find the user {@code admin}.
	 * The user holds the password hash, for the comparison of a login. A user whose delete runs or stopped is found as a
	 * locked user.
	 */
	Optional<UserAccount> findByUsername(String username);

	/**
	 * The user of the current tenant with this email, compared without a difference between upper case and lower case:
	 * {@code Alice@Example.com} finds the user with the email {@code alice@example.com}. The user holds the password
	 * hash, for the comparison of a login. A user whose delete runs or stopped is found as a locked user.
	 */
	Optional<UserAccount> findByEmail(String email);

	/**
	 * The user of the current tenant with this ID. A user whose delete runs or stopped is a deleted user here: nothing is
	 * found, so that a refresh, a TOTP setup and the set of an icon treat it as a user that the database does not hold.
	 */
	Optional<UserAccount> findById(String id);

	/** Whether the current tenant has an admin. */
	boolean adminExists();

	/** Whether the current tenant has a user of any role. */
	boolean anyUserExists();

}
