package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.testsupport.MutableClock;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The memory of the open runs has each run from its turn to its end, and it gives the tenant of the run. The engine reports
 * the end of each run that it gets, also of one that it gets too late. Core itself forgets a run that fails at its turn,
 * because no engine gets it. So the latest start time is no limit for a run in the memory: without its tenant, the report of
 * its end could not change its run record. The memory also gives the runs of each tenant that wait for the engine or that
 * started, so that core asks only the database of a tenant with such a run for a stop.
 */
class OpenRunsTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final Instant LATEST_START_TIME = Instant.parse("2030-01-02T03:00:00Z");

	private static final TenantId ACME = TenantId.of("acme");

	private static final TenantId GLOBEX = TenantId.of("globex");

	private final MutableClock clock = new MutableClock(START);

	private final OpenRuns openRuns = new OpenRuns(clock);

	@Test
	void removeGivesTheTenantOfEachRunWhenTwoTenantsHaveAnOpenRun() {
		openRuns.add("run1", ACME, LATEST_START_TIME);
		openRuns.add("run2", GLOBEX, LATEST_START_TIME);

		assertEquals(Optional.of(ACME), openRuns.remove("run1"));
		assertEquals(Optional.of(GLOBEX), openRuns.remove("run2"));
	}

	@Test
	void removeGivesNothingWhenTheRunEndedOrIsUnknown() {
		openRuns.add("run1", ACME, LATEST_START_TIME);
		openRuns.remove("run1");

		assertEquals(Optional.empty(), openRuns.remove("run1"));
		assertEquals(Optional.empty(), openRuns.remove("run2"));
	}

	/** The latest start time of the first 2 runs is there when the next run gets its turn. Only 1 of the 2 started. */
	@Test
	void addKeepsEachEarlierRunUntilItsEndWhenTheirLatestStartTimeIsThere() {
		openRuns.add("started", ACME, LATEST_START_TIME);
		openRuns.add("waiting", GLOBEX, LATEST_START_TIME);
		openRuns.start("started");
		clock.set(LATEST_START_TIME);

		openRuns.add("next", ACME, LATEST_START_TIME.plusSeconds(3600));

		assertEquals(Map.of(ACME, Set.of("started", "next"), GLOBEX, Set.of("waiting")), openRuns.byTenant());
		assertEquals(Optional.of(GLOBEX), openRuns.remove("waiting"));
		assertEquals(Optional.of(ACME), openRuns.remove("started"));
		assertEquals(Map.of(ACME, Set.of("next")), openRuns.byTenant());
	}

	@Test
	void startGivesTheTenantAndKeepsTheRunUntilItsEnd() {
		openRuns.add("run1", ACME, LATEST_START_TIME);

		assertEquals(Optional.of(ACME), openRuns.start("run1"));

		assertEquals(Optional.of(ACME), openRuns.remove("run1"));
		assertEquals(Optional.empty(), openRuns.remove("run1"));
	}

	@Test
	void startGivesNothingAndKeepsNothingWhenTheRunIsUnknown() {
		assertEquals(Optional.empty(), openRuns.start("run1"));

		assertEquals(Optional.empty(), openRuns.remove("run1"));
	}

	/** Core still writes the signs of life of such a run, and it still looks for a stop of it. */
	@ParameterizedTest(name = "at {0}")
	@ValueSource(strings = { "2030-01-02T03:00:00Z", "2030-01-02T03:00:00.001Z", "2030-02-01T00:00:00Z" })
	void byTenantGivesTheRunThatDidNotStartWhenItsLatestStartTimeIsThere(Instant now) {
		openRuns.add("run1", ACME, LATEST_START_TIME);

		clock.set(now);

		assertEquals(Map.of(ACME, Set.of("run1")), openRuns.byTenant());
	}

	@Test
	void byTenantGivesTheWaitingAndTheStartedRunsWhenTwoTenantsHaveOpenRuns() {
		openRuns.add("run1", ACME, LATEST_START_TIME);
		openRuns.add("run2", GLOBEX, LATEST_START_TIME);
		openRuns.add("run3", ACME, LATEST_START_TIME);
		openRuns.start("run1");

		assertEquals(Map.of(ACME, Set.of("run1", "run3"), GLOBEX, Set.of("run2")), openRuns.byTenant());
	}

	/** So core sends no query to the database of a tenant without an open run. */
	@Test
	void byTenantLeavesOutTheTenantWhenItsLastRunEnds() {
		openRuns.add("run1", ACME, LATEST_START_TIME);
		openRuns.add("run2", GLOBEX, LATEST_START_TIME);
		openRuns.start("run1");
		openRuns.remove("run1");

		assertEquals(Map.of(GLOBEX, Set.of("run2")), openRuns.byTenant());
	}

}
