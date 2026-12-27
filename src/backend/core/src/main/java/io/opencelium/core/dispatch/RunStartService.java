package io.opencelium.core.dispatch;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.workflow.WorkflowLookup;

/**
 * The start of a workflow, for each trigger. A start only makes a run that waits for its turn. At the turn, core reads the
 * last saved version of the workflow, examines if the sender and the owner of the workflow permit the run, and gives the run
 * to the engine. So a start needs little time and little memory, and only the run record shows an error of the run.
 * <p>
 * With the choice {@code skip} for its second start, a workflow has only 1 run that waits or is open, in all core instances
 * together. The last saved version of the workflow has the choice that applies.
 * <p>
 * The run queue has space for a limited number of waiting runs: 1 limit is for all runs of the tenant, and 1 is for the runs
 * of 1 workflow. The limits apply to all core instances together, but they are not exact: starts at the same time can put a
 * few more runs into the run queue.
 */
public interface RunStartService {

	/**
	 * Starts a workflow of the current tenant for an OpenCelium user with the access level {@link AccessLevel#EXECUTE} or a
	 * higher one on it. The sender needs no role and no access level on the resources that the nodes use.
	 * <p>
	 * The start does not wait for the turn of the run, so a new run always waits. The run that waits longest gets its turn
	 * first, when a core process has a free place for an open run. A restart of core does not change this sequence. A run
	 * without a turn is failed at its latest start time.
	 * <p>
	 * The start examines the access of the sender first, then the choice {@code skip}, and then the space of the run queue. So
	 * neither a skipped start nor a full run queue shows anything about a workflow to a sender who cannot start it.
	 *
	 * @param sender the OpenCelium user who starts the workflow
	 * @param key    the workflow key
	 * @return the run record of the new run, or the reason why core keeps none
	 * @throws org.springframework.security.access.AccessDeniedException when the access level of the sender on the workflow
	 *                                                                   is below {@link AccessLevel#EXECUTE}, and for a
	 *                                                                   sender that lost the role {@code ADMIN} or is
	 *                                                                   locked, as {@link WorkflowLookup#findForStart}
	 *                                                                   says
	 * @throws org.springframework.security.core.AuthenticationException when the sender has a sufficient access level and
	 *                                                                   was deleted after its login
	 * @throws IllegalStateException                                     when a stored ACL entry of the workflow or the
	 *                                                                   value of a setting of the start is unreadable
	 */
	RunStartResult start(UserPrincipal sender, String key);

}
