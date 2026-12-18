package io.opencelium.core.user.store;

import java.nio.CharBuffer;
import java.time.Clock;
import java.util.Arrays;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.user.AdminAlreadyExistsException;
import io.opencelium.core.user.CreateAdminCommand;
import io.opencelium.core.user.UserAccount;
import io.opencelium.core.user.UserCreated;
import io.opencelium.core.user.UserService;

/**
 * The {@link UserService} of the user documents: each operation reads or writes the users of the current tenant through
 * the user repository.
 */
@Service
class StoredUserService implements UserService {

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
	public Optional<UserAccount> findByUsername(String username) {
		return users.findByUsername(username).map(UserDocument::toAccount);
	}

	@Override
	public Optional<UserAccount> findByEmail(String email) {
		return users.findByEmail(UserDocument.lowerCaseEmail(email)).map(UserDocument::toAccount);
	}

	@Override
	public Optional<UserAccount> findById(String id) {
		return users.findById(id).map(UserDocument::toAccount);
	}

	@Override
	public boolean adminExists() {
		return users.existsWithRole(ADMIN_ROLE);
	}

	@Override
	public boolean anyUserExists() {
		return users.existsAny();
	}

}
