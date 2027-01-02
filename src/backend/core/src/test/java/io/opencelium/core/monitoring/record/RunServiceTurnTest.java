package io.opencelium.core.monitoring.record;

import java.lang.reflect.RecordComponent;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.dao.DataAccessResourceFailureException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.monitoring.RunAtItsTurn;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.tenant.TenantRunnerFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.Mockito.mock;

/**
 * The memory of the open runs at the turn of a run. While a run is in this memory, core writes its signs of life.
 * <ul>
 * <li>A run is in the memory from its turn. A run that gets no turn never comes into it, and neither does a run whose run
 * record is damaged, because no engine gets it.</li>
 * <li>A run that fails at its turn never comes to an engine, so no report of its end removes it from the memory. Core forgets
 * it with its failure, also when the database refuses the write of the error. Such a run gets no more signs of life, so it
 * does not stay open for all time: it is failed with {@code downtime-too-long} at the end of its longest downtime.</li>
 * </ul>
 * The database is a fake that answers each operation from the type of its result.
 */
class RunServiceTurnTest {

	private static final String RUN = "00000000000000000000000000000001";

	private static final TenantId ACME = TenantId.of("acme");

	private static final Clock CLOCK = Clock.fixed(Instant.parse("2030-01-02T02:00:00Z"), ZoneOffset.UTC);

	private final TenantRunner tenantRunner = TenantRunnerFixture.inTheCloudMode();

	private final OpenRuns openRuns = new OpenRuns();

	private final RunRepository database = mock(RunRepository.class, this::answerOfTheDatabase);

	private final StoredRunService service = new StoredRunService(database, openRuns, null, new CurrentTenant(), CLOCK,
			Optional::empty);

	/** The run record that matches the condition of each operation; empty when the run cannot get a turn. */
	private Optional<RunDocument> waiting = Optional.of(aWaitingRun());

	/** What each operation of the database throws; {@code null} while the database answers. */
	private DataAccessResourceFailureException failure;

	@Test
	void giveTurnKeepsTheRunInTheMemoryWhenTheRunGetsItsTurn() {
		assertThat(giveTurn()).as("the run at its turn").isPresent();

		assertThat(openRuns.byTenant()).as("the open runs").isEqualTo(Map.of(ACME, Set.of(RUN)));
	}

	/** Another core instance gave the run its turn, or the run ended before it. */
	@Test
	void giveTurnKeepsNoRunInTheMemoryWhenTheRunGetsNoTurn() {
		waiting = Optional.empty();

		assertThat(giveTurn()).as("the run at its turn").isEmpty();

		assertThat(openRuns.byTenant()).as("the open runs").isEmpty();
	}

	/** Without a place in the memory, the run gets no more signs of life. So its longest downtime comes to its end. */
	@Test
	void giveTurnKeepsNoRunInTheMemoryWhenTheRunRecordHasNoSender() {
		waiting = Optional.of(aWaitingRunWithout("startedByUsername"));

		assertThatNullPointerException().isThrownBy(this::giveTurn).withMessage("username");

		assertThat(openRuns.byTenant()).as("the open runs").isEmpty();
	}

	@Test
	void failAtTheTurnForgetsTheRunWhenTheDatabaseTakesTheError() {
		giveTurn();

		failAtTheTurn();

		assertThat(openRuns.byTenant()).as("the open runs").isEmpty();
	}

	@Test
	void failAtTheTurnThrowsTheFailureAndForgetsTheRunWhenTheDatabaseRefusesTheWriteOfTheError() {
		giveTurn();
		failure = new DataAccessResourceFailureException("The database does not answer.");

		assertThatExceptionOfType(DataAccessResourceFailureException.class).isThrownBy(this::failAtTheTurn);

		assertThat(openRuns.byTenant()).as("the open runs").isEmpty();
	}

	private Optional<RunAtItsTurn> giveTurn() {
		AtomicReference<Optional<RunAtItsTurn>> run = new AtomicReference<>();
		tenantRunner.run(ACME, () -> run.set(service.giveTurn(RUN, Duration.ofHours(24))));
		return run.get();
	}

	private void failAtTheTurn() {
		tenantRunner.run(ACME, () -> service.failAtTheTurn(RUN,
				List.of(new RunError("internal-error", "Core has a defect, or its memory is not sufficient."))));
	}

	/** So the test does not fix which operations the service uses for a turn and for a failure. */
	private Object answerOfTheDatabase(InvocationOnMock call) throws Throwable {
		if (failure != null) {
			throw failure;
		}
		Class<?> result = call.getMethod().getReturnType();
		if (result == Optional.class) {
			return waiting;
		}
		return result == boolean.class ? waiting.isPresent() : Mockito.RETURNS_DEFAULTS.answer(call);
	}

	/**
	 * A run before its turn. Core writes each text of the run record at the start, also the user ID of the sender. So each
	 * text without a value here gets its own name as its value, and the test does not fix the name of such a field. The
	 * revision number has no effect on the memory.
	 */
	private static RunDocument aWaitingRun() {
		return StoredRunFixture.storedRun(fieldsOfAWaitingRun());
	}

	private static RunDocument aWaitingRunWithout(String field) {
		Map<String, Object> fields = fieldsOfAWaitingRun();
		fields.remove(field);
		return StoredRunFixture.storedRun(fields);
	}

	private static Map<String, Object> fieldsOfAWaitingRun() {
		Map<String, Object> fields = new HashMap<>();
		for (RecordComponent component : RunDocument.class.getRecordComponents()) {
			if (component.getType() == String.class) {
				fields.put(component.getName(), component.getName());
			}
		}
		fields.putAll(Map.of("_id", RUN, "tenantId", ACME.value(), "state", "waiting", "startedByKind", "user",
				"workflowRevision", 1L, "requestedAt", CLOCK.instant(), "startBefore",
				CLOCK.instant().plusSeconds(3600)));
		return fields;
	}

}
