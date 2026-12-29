package io.opencelium.core.user.store;

import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.core.authz.StoredSender;
import io.opencelium.core.authz.StoredSenders;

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
