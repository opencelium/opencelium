package io.opencelium.core.workers.list;

import java.time.Duration;
import java.time.Instant;

enum WorkerState {

	NEW("new"),

	ONLINE("online"),

	NOT_REACHABLE("not-reachable");

	private static final Duration LONGEST_SILENCE_OF_AN_ONLINE_WORKER = Duration.ofSeconds(30);

	private final String code;

	WorkerState(String code) {
		this.code = code;
	}

	/// A worker that no admin added is new, also when it keeps the public key of this core.
	static WorkerState of(WorkerDocument worker, String coreId, Instant now) {
		if (worker.expiresAt() != null) {
			return NEW;
		}
		boolean online = coreId.equals(worker.coreId())
				&& !worker.lastHeartbeatAt().isBefore(now.minus(LONGEST_SILENCE_OF_AN_ONLINE_WORKER));
		return online ? ONLINE : NOT_REACHABLE;
	}

	String code() {
		return code;
	}

}
