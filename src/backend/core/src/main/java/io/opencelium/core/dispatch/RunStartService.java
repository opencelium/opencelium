package io.opencelium.core.dispatch;

import java.util.Optional;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.monitoring.RunView;
import io.opencelium.core.workflow.WorkflowLookup;

/**
 * The start of a workflow, for each trigger. A start makes a run of the last saved version of the workflow, and the run
 * waits until its latest start time. Before the run waits, core examines if the owner of the workflow can do it. With an
 * error, the run is failed at once. Such a start has a run record too, so that the run record shows the result of each
 * start.
 */
public interface RunStartService {

	/**
	 * Starts a workflow of the current tenant for an OpenCelium user with the access level {@link AccessLevel#EXECUTE} or a
	 * higher one on it. The sender needs no role and no access level on the resources that the nodes use.
	 * <p>
	 * The result is the run record from before the transport got the job message, so a run whose job message the transport
	 * gets always waits. The engine can refuse the job message or the workflow a moment later, and only a read of the run
	 * record shows it. An engine behind a broker refuses them after the end of the start, so a start gives the same result
	 * for each transport.
	 * <p>
	 * Core does only a few starts at the same time, and a start waits some seconds for a free place. It takes its place
	 * before the read of the workflow, because each workflow in memory counts too.
	 *
	 * @param sender the OpenCelium user who starts the workflow
	 * @param key    the workflow key
	 * @return the run record of the new run, which waits, or which is failed with its errors; nothing when no
	 *         workflow of the current tenant has the key and when the sender has no access to it, so that the caller cannot
	 *         tell the 2 cases apart. Core keeps no run record then. After an exception, it keeps one only when the
	 *         transport failed.
	 * @throws StartsBusyException                                       when no place got free in time; core read no
	 *                                                                   workflow and kept no run record
	 * @throws org.springframework.security.access.AccessDeniedException when the access level of the sender on the workflow
	 *                                                                   is below {@link AccessLevel#EXECUTE}, and for a
	 *                                                                   sender that lost the role {@code ADMIN} or is
	 *                                                                   locked, as {@link WorkflowLookup#findForStart}
	 *                                                                   says
	 * @throws org.springframework.security.core.AuthenticationException when the sender has a sufficient access level and
	 *                                                                   was deleted after its login
	 * @throws IllegalStateException                                     when a stored value of the workflow, a stored ACL
	 *                                                                   entry of the workflow, of a connector or of a
	 *                                                                   global variable, the stored proxy of a connector, an
	 *                                                                   item of an invoker, the stored value of a global
	 *                                                                   variable or the value of a setting is unreadable
	 */
	Optional<RunView> start(UserPrincipal sender, String key);

}
