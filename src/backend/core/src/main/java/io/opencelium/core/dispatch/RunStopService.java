package io.opencelium.core.dispatch;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.workflow.WorkflowLookup;

/**
 * The stop of a run. A run that waits for its turn is stopped at once, and it never gets to an engine. For each other run,
 * the engine decides what the stop prevents, and its report gives the end state. A stop also works for a run that the
 * engine of another core instance has.
 */
public interface RunStopService {

	/**
	 * Stops a run of the current tenant for an OpenCelium user with the access level {@link AccessLevel#EXECUTE} or a higher
	 * one on its workflow. The sender needs no role, and it can stop a run that another OpenCelium user started. The call
	 * does not wait for the end of the run.
	 * <p>
	 * A second stop gives the same result, and the run record keeps the first sender. The transport gets each stop, also a
	 * second one: the write and the call of the transport are 2 steps, so the engine possibly did not get the first one. The
	 * engine does nothing for a stop that it already has.
	 *
	 * @param sender the OpenCelium user who stops the run
	 * @param run    the run ID
	 * @return the accepted stop with the run record, or the reason why nothing changed
	 * @throws org.springframework.security.access.AccessDeniedException when the access level of the sender on the workflow
	 *                                                                   is below {@link AccessLevel#EXECUTE}, also for a
	 *                                                                   run that ended, and for a sender that lost the
	 *                                                                   role {@code ADMIN} or is locked, as
	 *                                                                   {@link WorkflowLookup#findForStop} says
	 * @throws org.springframework.security.core.AuthenticationException when the sender has a sufficient access level and
	 *                                                                   was deleted after its login
	 * @throws org.springframework.data.mapping.MappingException         when the stored run record is damaged
	 * @throws IllegalStateException                                     when a stored value of the run record or a stored
	 *                                                                   ACL entry of the workflow is unreadable
	 */
	RunStopResult stop(UserPrincipal sender, String run);

}
