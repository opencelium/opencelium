package io.opencelium.core.user;

import java.util.Optional;

import io.opencelium.core.authz.Roles;

/** Each operation zeroes the password arrays that it gets, also when it fails. */
public interface UserService {

	String ADMIN_ROLE = Roles.ADMIN;

	UserCreated createAdmin(CreateAdminCommand command);

	/** Also unlocks the user. */
	void changePassword(String userId, char[] newPassword);

	/** Ends no session: the caller ends the other sessions of the user after {@link OwnPasswordResult.Changed}. */
	OwnPasswordResult changeOwnPassword(String userId, char[] currentPassword, char[] newPassword);

	OwnEmailResult changeOwnEmail(String userId, char[] currentPassword, String email);

	Optional<UserAccount> findByUsername(String username);

	Optional<UserAccount> findByEmail(String email);

	/**
	 * A user whose delete runs or stopped is not found here. {@link #findByUsername} and {@link #findByEmail} give it
	 * as a locked user.
	 */
	Optional<UserAccount> findById(String id);

	boolean adminExists();

	boolean anyUserExists();

}
