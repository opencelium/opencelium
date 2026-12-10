package io.opencelium.core.user;

import java.nio.CharBuffer;
import java.time.Clock;
import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * The accounts of the users of the current tenant: the first admin, the passwords, the lookups for a login and the
 * lookup of the usernames by user ID. Each operation stops with {@link NoCurrentTenantException} without a current
 * tenant. Passwords arrive as {@code char[]} and are zeroed once hashed, also when the call fails; they are never logged
 * or returned. The login reads a user with {@link #findByUsername} or {@link #findByEmail} and compares the password
 * itself.
 */
@Service
public class UserService {

	public static final String ADMIN_ROLE = Roles.ADMIN;

	private final UserRepository users;

	private final CurrentTenant currentTenant;

	private final PasswordEncoder passwordEncoder;

	private final Clock clock;

	UserService(UserRepository users, CurrentTenant currentTenant, PasswordEncoder passwordEncoder, Clock clock) {
		this.users = users;
		this.currentTenant = currentTenant;
		this.passwordEncoder = passwordEncoder;
		this.clock = clock;
	}

	/**
	 * Creates the first admin of the current tenant.
	 *
	 * @throws AdminAlreadyExistsException when the tenant has an admin, so a repeated setup cannot add a second one
	 */
	public UserCreated createAdmin(CreateAdminCommand command) {
		try {
			TenantId tenant = currentTenant.get();
			if (adminExists()) {
				throw new AdminAlreadyExistsException(tenant);
			}
			String hash = passwordEncoder.encode(CharBuffer.wrap(command.password()));
			UserDocument user = users.insert(new UserDocument(null, tenant.value(), command.username(), null, hash,
					Set.of(ADMIN_ROLE), false, clock.instant()));
			return new UserCreated(user.id(), user.username());
		}
		finally {
			Arrays.fill(command.password(), '\0');
		}
	}

	/**
	 * Replaces the password with one the user chose, and unlocks a locked user.
	 *
	 * @throws NoSuchElementException when no user of the current tenant has this id
	 */
	public void changePassword(String userId, char[] newPassword) {
		try {
			String hash = passwordEncoder.encode(CharBuffer.wrap(newPassword));
			if (users.setChosenPassword(userId, hash) == 0) {
				throw new NoSuchElementException("No user with id " + userId + ".");
			}
		}
		finally {
			Arrays.fill(newPassword, '\0');
		}
	}

	/**
	 * The user of the current tenant with exactly this username: {@code Admin} does not find the user {@code admin}.
	 * The user holds the password hash, for the comparison of a login.
	 */
	public Optional<UserDocument> findByUsername(String username) {
		return users.findByUsername(username);
	}

	/**
	 * The user of the current tenant with this email, compared without a difference between upper case and lower case:
	 * {@code Alice@Example.com} finds the user with the email {@code alice@example.com}. The user holds the password
	 * hash, for the comparison of a login.
	 */
	public Optional<UserDocument> findByEmail(String email) {
		return users.findByEmail(UserDocument.lowerCaseEmail(email));
	}

	/** The user of the current tenant with this ID. */
	public Optional<UserDocument> findById(String id) {
		return users.findById(id);
	}

	/** Whether the current tenant has an admin. */
	public boolean adminExists() {
		return users.existsWithRole(ADMIN_ROLE);
	}

	/** Whether the current tenant has a user of any role. */
	public boolean anyUserExists() {
		return users.existsAny();
	}

	/**
	 * The username of each user of the current tenant whose ID is among the user IDs, read in 1 query, so that each
	 * username is the current one. An ID without a user of the current tenant has no entry, also the ID of a user of
	 * another tenant.
	 *
	 * @return the usernames by user ID; empty when no user ID is given
	 */
	public Map<String, String> usernamesOf(Collection<String> userIds) {
		return users.findUsernamesByIds(userIds);
	}

}
