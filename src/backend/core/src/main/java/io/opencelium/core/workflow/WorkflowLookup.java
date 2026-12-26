package io.opencelium.core.workflow;

import java.util.Optional;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;

/**
 * The workflows of the current tenant for the features of a run. A run and its run record have no access rule of their
 * own: the access level of the OpenCelium user on the workflow decides who starts a run, who stops it and who reads a run
 * record. The result has no node, and the nodes stay in the database: a start only makes a waiting run, and
 * {@link WorkflowsForRuns} gives the nodes at the turn of the run.
 */
public interface WorkflowLookup {

	/**
	 * Finds 1 workflow for its start by an OpenCelium user, who needs the access level {@link AccessLevel#EXECUTE}. A run
	 * uses the connectors and the global variables of the owner, so the session JWT alone is not sufficient: core also
	 * reads the sender from the database.
	 *
	 * @param sender the OpenCelium user who starts the workflow
	 * @param key    the workflow key
	 * @return the last saved version of the workflow; nothing when no workflow of the current tenant has the key and when
	 *         the sender has no access to it, so that the caller cannot tell the 2 cases apart
	 * @throws org.springframework.security.access.AccessDeniedException when the access level of the sender on the
	 *                                                                   workflow is below {@link AccessLevel#EXECUTE}, and
	 *                                                                   for a sender who is not the owner and who is a
	 *                                                                   tenant admin only in its session JWT, because the
	 *                                                                   stored sender is locked or lost the role
	 * @throws org.springframework.security.core.AuthenticationException when the sender has a sufficient access level and
	 *                                                                   was deleted after its login, also when it is the
	 *                                                                   owner
	 * @throws IllegalStateException                                     when a stored ACL entry of the workflow is
	 *                                                                   unreadable
	 */
	Optional<WorkflowRevision> findForStart(UserPrincipal sender, String key);

	/**
	 * Finds 1 workflow for an OpenCelium user who stops one of its runs. The rules for the sender are the ones of a start:
	 * it needs the access level {@link AccessLevel#EXECUTE}, and core also reads the sender from the database.
	 *
	 * @param sender the OpenCelium user who stops the run
	 * @param key    the workflow key
	 * @return the last saved version of the workflow; nothing when no workflow of the current tenant has the key and when
	 *         the sender has no access to it, so that the caller cannot tell the 2 cases apart
	 * @throws org.springframework.security.access.AccessDeniedException as for {@link #findForStart}
	 * @throws org.springframework.security.core.AuthenticationException as for {@link #findForStart}
	 * @throws IllegalStateException                                     when a stored ACL entry of the workflow is
	 *                                                                   unreadable
	 */
	Optional<WorkflowRevision> findForStop(UserPrincipal sender, String key);

	/**
	 * Finds 1 workflow for an OpenCelium user who reads one of its run records and needs the access level
	 * {@link AccessLevel#VIEW}. The session JWT is sufficient, so a start never uses this operation.
	 *
	 * @param reader the OpenCelium user who reads
	 * @param key    the workflow key
	 * @return the last saved version of the workflow; nothing when no workflow of the current tenant has the key and when
	 *         the reader has no access to it, so that the caller cannot tell the 2 cases apart
	 * @throws IllegalStateException when a stored ACL entry of the workflow is unreadable
	 */
	Optional<WorkflowRevision> findForRead(UserPrincipal reader, String key);

}
