package io.opencelium.core.user;

import java.util.Collection;
import java.util.Map;

import org.springframework.modulith.NamedInterface;

import io.opencelium.core.tenant.NoCurrentTenantException;

/**
 * The usernames of the users of the current tenant, by user ID, and the user ID of 1 user by its username or its email.
 * A feature that shows the owner of its data, or that names a user in its data, uses this service, not
 * {@link UserService}: it gets the usernames and the user IDs and nothing else of a user, so no password hash, email or
 * TOTP field can reach its responses. The name {@code user::username-lookup} opens only this interface and
 * {@link UserIdMatch} to such a feature.
 */
@NamedInterface(name = "username-lookup", propagate = false)
public interface UsernameLookup {

	/**
	 * The username of each user of the current tenant whose ID is among the user IDs, read in 1 query, so that each
	 * username is the current one. An ID without a user of the current tenant has no entry, also the ID of a user of
	 * another tenant.
	 *
	 * @return the usernames by user ID; empty when no user ID is given
	 * @throws NoCurrentTenantException when no tenant is current
	 */
	Map<String, String> usernamesOf(Collection<String> userIds);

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
	UserIdMatch userIdOf(String usernameOrEmail);

}
