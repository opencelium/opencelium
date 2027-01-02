package io.opencelium.core.workers.list;

import java.time.Duration;
import java.time.Instant;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;

class WorkerStateTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	private static final Instant END_TIME = Instant.parse("2030-01-03T02:00:00Z");

	private static final String THIS_CORE = "this core";

	private static final String OTHER_CORE = "another core";

	private static final Duration A_MILLISECOND = Duration.ofMillis(1);

	private static final Duration THIRTY_SECONDS = Duration.ofSeconds(30);

	static Stream<Arguments> addedWorkers() {
		return Stream.of(
				argumentSet("a heartbeat now", THIS_CORE, Duration.ZERO, WorkerState.ONLINE),
				argumentSet("a heartbeat 30 seconds ago", THIS_CORE, THIRTY_SECONDS, WorkerState.ONLINE),
				argumentSet("a heartbeat more than 30 seconds ago", THIS_CORE, THIRTY_SECONDS.plus(A_MILLISECOND),
						WorkerState.NOT_REACHABLE),
				argumentSet("a heartbeat with the ID of another core", OTHER_CORE, Duration.ZERO, WorkerState.NOT_REACHABLE),
				argumentSet("a heartbeat without a core ID", null, Duration.ZERO, WorkerState.NOT_REACHABLE));
	}

	@ParameterizedTest
	@MethodSource("addedWorkers")
	void ofGivesOnlineOnlyForAnAddedWorkerWithTheKeyOfThisCoreAndAHeartbeatInTheLast30Seconds(@Nullable String coreId,
			Duration sinceTheLastHeartbeat, WorkerState state) {
		WorkerDocument added = worker(NOW.minus(sinceTheLastHeartbeat), null, coreId);

		assertThat(WorkerState.of(added, THIS_CORE, NOW)).isEqualTo(state);
	}

	/// After a remove, the worker still keeps the public key of this core.
	@Test
	void ofGivesNewForAWorkerThatNoAdminAddedAlsoWhenItKeepsTheKeyOfThisCore() {
		assertThat(WorkerState.of(worker(NOW, END_TIME, THIS_CORE), THIS_CORE, NOW)).as("with the key of this core")
			.isEqualTo(WorkerState.NEW);
		assertThat(WorkerState.of(worker(NOW.minusSeconds(31), END_TIME, null), THIS_CORE, NOW))
			.as("without a heartbeat in the last 30 seconds")
			.isEqualTo(WorkerState.NEW);
	}

	private static WorkerDocument worker(Instant lastHeartbeatAt, @Nullable Instant endTime, @Nullable String coreId) {
		return new WorkerDocument("a worker ID", "worker-1", "1.2.0", new byte[0], new byte[0], 1, lastHeartbeatAt, endTime,
				coreId);
	}

}
