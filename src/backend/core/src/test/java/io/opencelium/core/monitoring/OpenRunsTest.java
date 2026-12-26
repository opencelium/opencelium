package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.testsupport.MutableClock;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The memory of the open runs gives the tenant of a run until the end of the run. It forgets a run that did not start at
 * its latest start time, when the next run starts. It also gives the waiting and the started runs of each tenant, so that
 * core asks only the database of a tenant with such a run for a stop.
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

	@Test
	void addForgetsOnlyTheRunWhoseLatestStartTimeIsThere() {
		openRuns.add("run1", ACME, LATEST_START_TIME);
		openRuns.add("run2", ACME, LATEST_START_TIME.plusMillis(1));
		clock.set(LATEST_START_TIME);

		openRuns.add("run3", ACME, LATEST_START_TIME.plusSeconds(3600));

		assertEquals(Optional.empty(), openRuns.remove("run1"));
		assertEquals(Optional.of(ACME), openRuns.remove("run2"));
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

	/** The latest start time of the 2 earlier runs is there when the third run starts. */
	@Test
	void addForgetsTheWaitingRunAndKeepsTheStartedOneWhenTheirLatestStartTimeIsThere() {
		openRuns.add("started", ACME, LATEST_START_TIME);
		openRuns.add("waiting", ACME, LATEST_START_TIME);
		openRuns.start("started");
		clock.set(LATEST_START_TIME);

		openRuns.add("next", ACME, LATEST_START_TIME.plusSeconds(3600));

		assertEquals(Map.of(ACME, Set.of("started", "next")), openRuns.byTenant());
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
