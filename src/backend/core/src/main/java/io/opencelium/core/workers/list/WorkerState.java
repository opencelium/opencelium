package io.opencelium.core.workers.list;

import java.time.Instant;

enum WorkerState {

	NEW,

	ONLINE,

	NOT_REACHABLE;

	static WorkerState of(WorkerDocument worker, String coreId, Instant now) {
		throw new UnsupportedOperationException();
	}

}
