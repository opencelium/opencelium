package io.opencelium.core.user.store;

import java.nio.CharBuffer;
import java.time.Clock;
import java.util.Arrays;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.user.AdminAlreadyExistsException;
import io.opencelium.core.user.CreateAdminCommand;
import io.opencelium.core.user.EmailForm;
import io.opencelium.core.user.OwnEmailResult;
import io.opencelium.core.user.OwnPasswordResult;
import io.opencelium.core.user.PasswordRules;
import io.opencelium.core.user.UserAccount;
import io.opencelium.core.user.UserCreated;
import io.opencelium.core.user.UserService;

/**
 * The {@link UserService} of the user documents: each operation reads or writes the users of the current tenant through
 * the user repository.
 */
@Service
class StoredUserService implements UserService {

	/**
	 * How often a change of the own account reads the user again when its conditional write matched no user, because
	 * another write changed the user after the read: a new password hash, a lock, a link, or a delete. Each try runs the
	 * checks again, so the user gets the result that the new state gives, for example a locked user the lock. A user that
	 * changes on each try, which only requests at the same time can do, ends in an {@link IllegalStateException}.
	 */
	private static final int OWN_WRITE_ATTEMPTS = 3;

	private final UserRepository users;

	private final CurrentTenant currentTenant;

	private final PasswordEncoder passwordEncoder;

	private final Clock clock;

	StoredUserService(UserRepository users, CurrentTenant currentTenant, PasswordEncoder passwordEncoder,
			Clock clock) {
		this.users = users;
		this.currentTenant = currentTenant;
		this.passwordEncoder = passwordEncoder;
		this.clock = clock;
	}

	@Override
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

	@Override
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

	@Override
	public OwnPasswordResult changeOwnPassword(String userId, char[] currentPassword, char[] newPassword) {
		try {
			Objects.requireNonNull(currentPassword, "currentPassword");
			Objects.requireNonNull(newPassword, "newPassword");
			if (PasswordRules.problemOf(newPassword).isPresent()) {
				throw new IllegalArgumentException("The new password breaks a password rule.");
			}
			String newHash = null;
			for (int attempt = 0; attempt < OWN_WRITE_ATTEMPTS; attempt++) {
				Optional<UserDocument> found = users.findById(userId);
				if (found.isEmpty()) {
					return new OwnPasswordResult.UserNotFound();
				}
				UserDocument user = found.get();
				Optional<OwnRefusal> refusal = refusalOf(user, currentPassword);
				if (refusal.isPresent()) {
					return switch (refusal.get()) {
						case NOT_LOCAL -> new OwnPasswordResult.NotLocal();
						case LOCKED -> new OwnPasswordResult.Locked();
						case WRONG_PASSWORD -> new OwnPasswordResult.WrongPassword();
					};
				}
				if (newHash == null) {
					newHash = passwordEncoder.encode(CharBuffer.wrap(newPassword));
				}
				if (users.replaceOwnPasswordHash(user.id(), user.passwordHash(), newHash) == 1) {
					return new OwnPasswordResult.Changed();
				}
			}
			throw new IllegalStateException("The OpenCelium user " + userId + " changed on each of " + OWN_WRITE_ATTEMPTS
					+ " tries to change its own password.");
		}
		finally {
			erase(currentPassword);
			erase(newPassword);
		}
	}

	@Override
	public OwnEmailResult changeOwnEmail(String userId, char[] currentPassword, String email) {
		try {
			Objects.requireNonNull(currentPassword, "currentPassword");
			Objects.requireNonNull(email, "email");
			if (!EmailForm.hasForm(email)) {
				throw new IllegalArgumentException("The new email has not the form of an email.");
			}
			String storedEmail = UserDocument.lowerCaseEmail(email);
			for (int attempt = 0; attempt < OWN_WRITE_ATTEMPTS; attempt++) {
				Optional<UserDocument> found = users.findById(userId);
				if (found.isEmpty()) {
					return new OwnEmailResult.UserNotFound();
				}
				UserDocument user = found.get();
				Optional<OwnRefusal> refusal = refusalOf(user, currentPassword);
				if (refusal.isPresent()) {
					return switch (refusal.get()) {
						case NOT_LOCAL -> new OwnEmailResult.NotLocal();
						case LOCKED -> new OwnEmailResult.Locked();
						case WRONG_PASSWORD -> new OwnEmailResult.WrongPassword();
					};
				}
				if (ManagedUsers.heldByAnotherUser(users, user.id(), storedEmail)) {
					return new OwnEmailResult.EmailTaken();
				}
				try {
					if (users.replaceOwnEmail(user.id(), user.passwordHash(), storedEmail) == 1) {
						return new OwnEmailResult.Changed();
					}
				}
				catch (DuplicateKeyException ex) {
					// The index of the emails refused it: another write took the email after the check. The index
					// error holds the email, so it does not leave here.
					return new OwnEmailResult.EmailTaken();
				}
			}
			throw new IllegalStateException("The OpenCelium user " + userId + " changed on each of " + OWN_WRITE_ATTEMPTS
					+ " tries to change its own email.");
		}
		finally {
			erase(currentPassword);
		}
	}

	@Override
	public Optional<UserAccount> findByUsername(String username) {
		return users.findByUsername(username).map(UserDocument::toAccount);
	}

	@Override
	public Optional<UserAccount> findByEmail(String email) {
		return users.findByEmail(UserDocument.lowerCaseEmail(email)).map(UserDocument::toAccount);
	}

	@Override
	public Optional<UserAccount> findById(String id) {
		return users.findById(id).filter(user -> user.deleteMark() == null).map(UserDocument::toAccount);
	}

	@Override
	public boolean adminExists() {
		return users.existsWithRole(ADMIN_ROLE);
	}

	@Override
	public boolean anyUserExists() {
		return users.existsAny();
	}

	/**
	 * The first rule of the own account that the read user breaks, in the order of the rules: it does not keep its
	 * password in core only, it is locked, the current password is not its password. The caller handled the user that
	 * does not exist before. The password is compared last, so that a refusal of an earlier rule costs no hash
	 * comparison. The write that follows applies only to a user that is still local, not locked, and has the password
	 * hash of this comparison.
	 *
	 * @return the rule that the user breaks; empty when the user passes each rule
	 */
	private Optional<OwnRefusal> refusalOf(UserDocument user, char[] currentPassword) {
		if (!user.isLocalWithoutLinks()) {
			return Optional.of(OwnRefusal.NOT_LOCAL);
		}
		if (user.locked()) {
			return Optional.of(OwnRefusal.LOCKED);
		}
		if (!passwordEncoder.matches(CharBuffer.wrap(currentPassword), user.passwordHash())) {
			return Optional.of(OwnRefusal.WRONG_PASSWORD);
		}
		return Optional.empty();
	}

	/** Zeroes the characters of a password; a missing password needs nothing. */
	private static void erase(char[] password) {
		if (password != null) {
			Arrays.fill(password, '\0');
		}
	}

	/** The rules that a user can break before a write of the own account. Each result of the own account names them. */
	private enum OwnRefusal {

		NOT_LOCAL, LOCKED, WRONG_PASSWORD

	}

}
