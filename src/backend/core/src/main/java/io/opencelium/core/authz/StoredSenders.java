package io.opencelium.core.authz;

import java.util.Optional;

/**
 * The stored state of the OpenCelium users, for the rules that a session JWT alone does not decide, and for the checks
 * at the turn of a run. The access control declares this contract and the user feature implements it, because the user
 * feature uses the access control and the access control uses no feature.
 */
public interface StoredSenders {

	/**
	 * @return empty when the current tenant has no such OpenCelium user, for example because it was deleted after its
	 *         login, or when a delete of it is running or stopped
	 */
	Optional<StoredSender> find(String userId);

}
