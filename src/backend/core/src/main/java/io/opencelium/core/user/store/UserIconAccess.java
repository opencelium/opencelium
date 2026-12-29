package io.opencelium.core.user.store;

import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.icon.IconAccess;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.IconOperation;
import io.opencelium.core.user.UserAccount;
import io.opencelium.core.user.UserService;

@Component
final class UserIconAccess implements IconAccess {

	private static final String ME = "me";

	private final UserService users;

	private final ResourceAccess access;

	UserIconAccess(UserService users, ResourceAccess access) {
		this.users = users;
		this.access = access;
	}

	@Override
	public IconKind kind() {
		return IconKind.USERS;
	}

	@Override
	public Optional<String> subjectOf(String userId, String id, IconOperation operation) {
		if (operation == IconOperation.CHANGE) {
			// First, so that a deleted sender gets the same answer for each path.
			access.requireStoredSender(userId);
		}
		Optional<UserAccount> sender = users.findById(userId);
		// A session JWT stays valid after the delete of its user: such a sender must not read the icons of the others.
		if (sender.isEmpty()) {
			return Optional.empty();
		}
		Optional<UserAccount> subject = ME.equals(id) || userId.equals(id) ? sender : users.findById(id);
		if (subject.isEmpty()) {
			return Optional.empty();
		}
		// Not the text of the path: MongoDB also finds a user by its ID in upper case, and its icon must have 1 key.
		String subjectId = subject.get().id();
		if (operation == IconOperation.CHANGE) {
			// After the lookup, so that an unknown user ID gets the same answer for a read and for a change.
			access.requireSelf(userId, subjectId);
			access.requireUnlockedSender(userId);
		}
		return Optional.of(subjectId);
	}

}
