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
		// Also for a second stop, because the engine possibly did not get the first one. The call has no effect when
		// the engine here does not have the run, or not yet: the watch of the process with the run finds the stop in
		// the run record.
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
