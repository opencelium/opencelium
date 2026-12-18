package io.opencelium.core.user.store;

import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.core.authz.StoredSender;
import io.opencelium.core.authz.StoredSenders;

/**
 * The {@link StoredSenders} of the user documents: it reads the lock state and the roles of 1 user of the current
 * tenant, and nothing else of the user, for the permission rule that must see a lock or a removed role at once.
 */
@Service
final class StoredSenderLookup implements StoredSenders {

	private final UserRepository users;

	StoredSenderLookup(UserRepository users) {
		this.users = users;
	}

	@Override
	public Optional<StoredSender> find(String userId) {
		return users.findStoredSender(userId);
	}

}
