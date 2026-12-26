package io.opencelium.core.authz;

import java.util.Optional;

/**
 * The stored state of the OpenCelium user who sends a request, for the rules that a session JWT alone does not decide:
 * the rule that must see a lock or a removed role at once, and the rules that refuse a sender that was deleted after its
 * login. The checks at the turn of a run read the owner of the workflow with it too, because a run uses the access levels
 * of the owner, and the sender of the start, because a lock also stops its waiting runs. The access control declares this
 * contract and the user feature implements it on its user documents, because the user feature uses the access control and
 * the access control uses no feature.
 */
public interface StoredSenders {

	/**
	 * @param userId the user ID of the sender: the name of the login of the request; at the turn of a run, the user ID of
	 *               the owner of the workflow or of the sender of the start
	 * @return the lock state and the roles of the OpenCelium user of the current tenant with this user ID; empty when the
	 *         current tenant has no such OpenCelium user, for example because it was deleted after its login, or when a
	 *         delete of it is running or stopped
	 */
	Optional<StoredSender> find(String userId);

}
