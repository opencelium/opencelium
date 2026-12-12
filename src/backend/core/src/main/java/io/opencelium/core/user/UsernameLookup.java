package io.opencelium.core.user;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * The usernames of the users of the current tenant, by user ID, and the user ID of 1 user by its username or its email.
 * A feature that shows the owner of its data, or that names a user in its data, uses this service, not
 * {@link UserService}: it gets the usernames and the user IDs and nothing else of a user, so no password hash, email or
 * TOTP field can reach its responses. The name {@code user::username-lookup} opens only this class and
 * {@link UserIdMatch} to such a feature.
 */
@NamedInterface(name = "username-lookup", propagate = false)
@Service
public class UsernameLookup {

	private final UserRepository users;

	UsernameLookup(UserRepository users) {
		this.users = users;
	}

	/**
	 * The username of each user of the current tenant whose ID is among the user IDs, read in 1 query, so that each
	 * username is the current one. An ID without a user of the current tenant has no entry, also the ID of a user of
	 * another tenant.
	 *
	 * @return the usernames by user ID; empty when no user ID is given
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	public Map<String, String> usernamesOf(Collection<String> userIds) {
		return users.findUsernamesByIds(userIds);
	}

	/**
	 * The user ID of the OpenCelium user of the current tenant whose username or email is the text. The comparison with
	 * the username is case-sensitive, and the comparison with the email is not. A locked OpenCelium user is found too.
	 * A user of another tenant is unknown.
	 *
	 * @param usernameOrEmail the username or the email of 1 OpenCelium user
	 * @return the user ID; {@link UserIdMatch.Unknown} when no user of the current tenant has the text as its username
	 *         or its email; {@link UserIdMatch.Ambiguous} when the text is the username of 1 user and the email of
	 *         another
	 * @throws NoCurrentTenantException when no tenant is current
	 */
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
