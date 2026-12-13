package io.opencelium.core.user;

import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.icon.IconAccess;
import io.opencelium.core.icon.IconKind;
import io.opencelium.core.icon.IconOperation;

/**
 * The access rule of the icons of the OpenCelium users. Each OpenCelium user of the tenant reads the icon of each
 * other, and only the OpenCelium user itself sets and removes its icon. The path names the OpenCelium user by its user
 * ID, or by {@code me} for the sender. A user ID that no OpenCelium user of the current tenant has is unknown, also the
 * user ID of an OpenCelium user of another tenant.
 */
@Component
final class UserIconAccess implements IconAccess {

	private final UserService users;

	private final ResourceAccess access;

	/**
	 * @param users  finds the OpenCelium user of a user ID in the current tenant
	 * @param access the access control, which refuses the change of the icon of another OpenCelium user
	 */
	UserIconAccess(UserService users, ResourceAccess access) {
		this.users = users;
		this.access = access;
	}

	@Override
	public IconKind kind() {
		throw new UnsupportedOperationException();
	}

	@Override
	public Optional<String> subjectOf(String userId, String id, IconOperation operation) {
		throw new UnsupportedOperationException();
	}

}
