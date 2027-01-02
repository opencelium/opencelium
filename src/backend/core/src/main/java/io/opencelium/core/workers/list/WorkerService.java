package io.opencelium.core.workers.list;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Service;

import io.opencelium.common.transport.Heartbeat;

/// The worker list. A worker is in it from its first heartbeat, and its keys identify it.
@Service
class WorkerService {

	private static final String NEW = "new";

	private static final Duration TIME_IN_THE_LIST = Duration.ofHours(24);

	/// A false sender can make new keys for each heartbeat, so it must not fill the database.
	private static final int MOST_NEW_WORKERS = 100;

	private final WorkersRepository workers;

	private final Clock clock;

	WorkerService(WorkersRepository workers, Clock clock) {
		this.workers = workers;
		this.clock = clock;
	}

	/// Takes a heartbeat with a correct proof. A number that is not higher than the last one of the worker changes
	/// nothing, because the heartbeat is old or a copy.
	void keep(Heartbeat heartbeat) {
		Instant now = clock.instant();
		var worker = new WorkerDocument(heartbeat.publicKeys().workerId(), heartbeat.name(), heartbeat.version(),
				heartbeat.publicKeys().encryptionKey(), heartbeat.publicKeys().signatureKey(), heartbeat.number(), now,
				now.plus(TIME_IN_THE_LIST));
		// A worker that left the list is a new one, so it needs a free place again.
		if (!workers.updateListed(worker, now) && workers.countListed(now) < MOST_NEW_WORKERS) {
			workers.keepIfNewer(worker);
		}
	}

	List<ListedWorker> list() {
		return workers.findListed(clock.instant())
			.stream()
			.map(worker -> new ListedWorker(worker.id(), worker.name(), worker.version(), NEW,
					worker.lastHeartbeatAt()))
			.toList();
	}

}
