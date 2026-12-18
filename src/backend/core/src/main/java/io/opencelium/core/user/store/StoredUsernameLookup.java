package io.opencelium.core.user.store;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.stereotype.Service;

import io.opencelium.core.user.UserIdMatch;
import io.opencelium.core.user.UsernameLookup;

/**
 * The {@link UsernameLookup} of the user documents. It reads only the user IDs, the usernames and the emails.
 */
@Service
class StoredUsernameLookup implements UsernameLookup {

	private final UserRepository users;

	StoredUsernameLookup(UserRepository users) {
		this.users = users;
	}

	@Override
	public Map<String, String> usernamesOf(Collection<String> userIds) {
		return users.findUsernamesByIds(userIds);
	}

	@Override
	public UserIdMatch userIdOf(String usernameOrEmail) {
		Objects.requireNonNull(usernameOrEmail, "usernameOrEmail");
		Set<String> userIds = users.findIdsByUsernameOrEmail(usernameOrEmail,
				UserDocument.lowerCaseEmail(usernameOrEmail));
		return switch (userIds.size()) {
			case 0 -> new UserIdMatch.Unknown();
			case 1 -> new UserIdMatch.Found(userIds.iterator().next());
			default -> new UserIdMatch.Ambiguous();
		};
	}

}
