package io.opencelium.core.dispatch.watch;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.dispatch.RunStopResult;
import io.opencelium.core.dispatch.RunStopService;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.monitoring.RunView;
import io.opencelium.core.user.UsernameLookup;

/**
 * Stops a run. The run record gets the stop first, and then the transport gives it to the engine. So each run that the
 * engine stops for an OpenCelium user names this OpenCelium user, and a stop that the database refuses has no effect.
 * <p>
 * The engine of another core instance can have the run, or core gives the run to the engine only later in its turn. This
 * call of the transport then has no effect, and the {@link RunWatch} of the instance with the run finds the stop in the run
 * record. The call also has no effect for a run that waited for its turn: the run record has the end of this run already.
 */
@Service
final class WatchedRunStopService implements RunStopService {

	private final RunService runs;

	private final UsernameLookup users;

	private final JobMessageTransport transport;

	WatchedRunStopService(RunService runs, UsernameLookup users, JobMessageTransport transport) {
		this.runs = runs;
		this.users = users;
		this.transport = transport;
	}

	@Override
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
