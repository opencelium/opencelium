package io.opencelium.core.authz;

import java.util.Optional;

/**
 * The stored state of the OpenCelium user who sends a request. The access control declares this contract and the user
 * feature implements it on its user documents, because the user feature uses the access control and the access control
 * uses no feature.
 */
public interface StoredSenders {

	/**
	 * @param userId the user ID of the sender: the name of the login of the request
	 * @return the lock state and the roles of the OpenCelium user of the current tenant with this user ID; empty when the
	 *         current tenant has no such OpenCelium user, for example because it was deleted after its login
	 */
	Optional<StoredSender> find(String userId);

}
