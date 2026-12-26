package io.opencelium.core.dispatch;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.monitoring.RunView;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.workflow.WorkflowLookup;

/**
 * The stop of a run. The run record gets the stop first, and then the transport gives it to the engine. So each run that
 * the engine stops for an OpenCelium user names this OpenCelium user, and a stop that the database refuses has no effect.
 * The engine decides what the stop prevents, and its report gives the end state.
 * <p>
 * The engine of another core instance can have the run. This call of the transport then has no effect, and the
 * {@link RunWatch} of the other instance finds the stop in the run record.
 */
@Service
public class RunStopService {

	private final RunService runs;

	private final UsernameLookup users;

	private final JobMessageTransport transport;

	RunStopService(RunService runs, UsernameLookup users, JobMessageTransport transport) {
		this.runs = runs;
		this.users = users;
		this.transport = transport;
	}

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
	public RunStopResult stop(UserPrincipal sender, String run) {
		if (!runs.canStop(sender, run)) {
			return new RunStopResult.NotFound();
		}
		Optional<RunView> stopped = runs.keepStop(run, usernameOf(sender));
		if (stopped.isEmpty()) {
			return new RunStopResult.Ended();
		}
		transport.stop(run);
		return new RunStopResult.Accepted(stopped.get());
	}

	private String usernameOf(UserPrincipal sender) {
		String username = users.usernamesOf(Set.of(sender.userId())).get(sender.userId());
		if (username == null) {
			throw new IllegalStateException("The sender of the stop is no user of the current tenant.");
		}
		return username;
	}

}
