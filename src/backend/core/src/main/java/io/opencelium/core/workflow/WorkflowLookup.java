package io.opencelium.core.workflow;

import java.util.Optional;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;

/**
 * The workflows of the current tenant for the features of a run. A run and its run record have no access rule of their
 * own: the access level of the OpenCelium user on the workflow decides who starts a run and who reads a run record.
 */
public interface WorkflowLookup {

	/**
	 * Finds 1 workflow for an OpenCelium user with the access level that an operation needs. The nodes of the workflow stay
	 * in the database.
	 *
	 * @param user   the OpenCelium user who sends the request
	 * @param key    the workflow key
	 * @param needed the access level that the operation needs, for example {@link AccessLevel#EXECUTE} for a start
	 * @return the last saved version of the workflow; nothing when no workflow of the current tenant has the key and when
	 *         the OpenCelium user has no access to it, so that the caller cannot tell the 2 cases apart
	 * @throws org.springframework.security.access.AccessDeniedException when the access level of the OpenCelium user on the
	 *                                                                   workflow is below the needed one
	 * @throws IllegalStateException                                     when a stored ACL entry of the workflow is
	 *                                                                   unreadable
	 */
	Optional<WorkflowRevision> find(UserPrincipal user, String key, AccessLevel needed);

}
