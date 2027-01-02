package io.opencelium.core.dispatch.worker;

import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.core.dispatch.queue.Places;
import io.opencelium.core.monitoring.WaitReason;
import io.opencelium.core.workers.WorkersForRuns;

/// The places on the workers. Core cannot give a run to a worker, so each worker has 0 places.
@Component
final class WorkerPlaces implements Places {

	private final WorkersForRuns workers;

	WorkerPlaces(WorkersForRuns workers) {
		this.workers = workers;
	}

	@Override
	public boolean isOneFree() {
		return false;
	}

	@Override
	public boolean take(String run) {
		return false;
	}

	@Override
	public void giveBack(String run) {
		// No run has a place here.
	}

	@Override
	public Optional<WaitReason> waitReason() {
		if (!workers.isConnectedToTheBroker()) {
			return Optional.of(WaitReason.BROKER_NOT_REACHABLE);
		}
		return Optional.of(workers.isAWorkerOnline() ? WaitReason.NO_FREE_PLACE : WaitReason.NO_WORKER);
	}

}
