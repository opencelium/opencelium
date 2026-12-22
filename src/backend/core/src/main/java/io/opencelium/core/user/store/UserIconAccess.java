package io.opencelium.core.user.store;

import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.icon.IconAccess;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.IconOperation;
import io.opencelium.core.user.UserAccount;
import io.opencelium.core.user.UserService;

/**
 * The access rule of the icons of the OpenCelium users. Each OpenCelium user of the tenant reads the icon of each
 * other, and only the OpenCelium user itself sets and removes its icon. The path names the OpenCelium user by its user
 * ID, or by {@code me} for the sender. A user ID that no OpenCelium user of the current tenant has is unknown, also the
 * user ID of an OpenCelium user of another tenant. A sender that was deleted after its login changes no icon: in the
 * self-host mode the access control refuses the set and the removal as a request without a valid token.
 */
@Component
final class UserIconAccess implements IconAccess {

	/** The ID in the path that names the OpenCelium user who sends the request. */
	private static final String ME = "me";

	private final UserService users;

	private final ResourceAccess access;

	/**
	 * @param users  finds the OpenCelium user of a user ID in the current tenant
	 * @param access the access control, which refuses the change of an icon by a deleted sender, and the change of the
	 *               icon of another OpenCelium user
	 */
	UserIconAccess(UserService users, ResourceAccess access) {
		this.users = users;
		this.access = access;
	}

	@Override
	public IconKind kind() {
		return IconKind.USERS;
	}

	/**
	 * The subject is the ID of the user document that core found, never the text of the path: the database also finds a
	 * user by its ID in another case, and the icon of that user must have 1 document ID, whatever the text of the path
	 * is.
	 * <p>
	 * The sender must still be an OpenCelium user of the current tenant: a session JWT outlives the deletion of its
	 * OpenCelium user, and such a login must neither keep an icon nor read the icons of the others. For a change, the
	 * access control examines the sender first, so a deleted sender gets the same refusal for each path. For a read, a
	 * deleted sender finds no subject. The change of the icon of another OpenCelium user is refused only for an
	 * OpenCelium user that exists, so that an unknown user ID gives the same answer for a read and a change.
	 */
	@Override
	public Optional<String> subjectOf(String userId, String id, IconOperation operation) {
		if (operation == IconOperation.CHANGE) {
			access.requireStoredSender(userId);
		}
		Optional<UserAccount> sender = users.findById(userId);
		if (sender.isEmpty()) {
			return Optional.empty();
		}
		Optional<UserAccount> subject = ME.equals(id) || userId.equals(id) ? sender : users.findById(id);
		if (subject.isEmpty()) {
			return Optional.empty();
		}
		String subjectId = subject.get().id();
		if (operation == IconOperation.CHANGE) {
			access.requireSelf(userId, subjectId);
		}
		return Optional.of(subjectId);
	}

}
