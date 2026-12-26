package io.opencelium.core.monitoring;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import io.opencelium.core.monitoring.RunDocument.StoredStop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * The stop of a run that started directly before its latest start time, while the write of its start comes late. The
 * database refuses the stop, because the run record still waits at a time at which such a run is failed. Then the write of
 * the start comes, so the run record shows an open run without a stop. The service keeps the stop then, because the engine
 * must never stop a run whose run record has no stop.
 */
class RunServiceStopTest {

	private static final String RUN = "00000000000000000000000000000001";

	private static final Instant LATEST_START_TIME = Instant.parse("2030-01-02T03:00:00Z");

	private static final Instant NOW = Instant.parse("2030-01-02T03:00:01Z");

	private final RunRepository runs = Mockito.mock(RunRepository.class);

	private final RunService service = new RunService(runs, null, null, null, Clock.fixed(NOW, ZoneOffset.UTC));

	@Test
	void keepStopKeepsTheStopWhenTheWriteOfTheStartComesAfterTheFirstTry() {
		when(runs.keepStop(eq(RUN), any())).thenReturn(false, true);
		when(runs.findById(RUN)).thenReturn(Optional.of(running(null)),
				Optional.of(running(new StoredStop("alice", NOW))));

		Optional<RunView> stopped = service.keepStop(RUN, "alice");

		assertThat(stopped).get()
			.returns(RunState.RUNNING, RunView::state)
			.returns(new StopRequest("alice", NOW), RunView::stop);
	}

	/** The run ends between the 2 tries, so no try finds an open run. */
	@Test
	void keepStopGivesNothingWhenTheRunEndsBeforeTheSecondTry() {
		when(runs.keepStop(eq(RUN), any())).thenReturn(false);
		when(runs.findById(RUN)).thenReturn(Optional.of(running(null)), Optional.of(completed()));

		assertThat(service.keepStop(RUN, "alice")).isEmpty();
	}

	private static RunDocument running(StoredStop stop) {
		return stored("running", null, stop);
	}

	private static RunDocument completed() {
		return stored("completed", NOW, null);
	}

	private static RunDocument stored(String state, Instant endedAt, StoredStop stop) {
		return new RunDocument(RUN, "tenant-1", "w-1", "Sync tickets", 1, "manual", "alice", state,
				Instant.parse("2030-01-02T02:00:00Z"), LATEST_START_TIME, Instant.parse("2030-01-02T02:59:59Z"),
				Instant.parse("2030-01-02T02:59:59Z"), endedAt, stop, Map.of(), List.of());
	}

}
