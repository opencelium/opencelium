package io.opencelium.core.monitoring.record;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.opencelium.common.tenant.TenantId;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The memory of the open runs has each run from its turn to its end, and it gives the tenant of the run. The engine reports
 * the end of each run that it gets, also of one that it gets too late. Core itself forgets a run that fails at its turn,
 * because no engine gets it. No time takes a run out of the memory: without its tenant, the report of its end could not
 * change its run record. The memory also gives the runs of each tenant that wait for the engine or that started, so that
 * core asks only the database of a tenant with such a run for a stop.
 */
class OpenRunsTest {

	private static final TenantId ACME = TenantId.of("acme");

	private static final TenantId GLOBEX = TenantId.of("globex");

	private static final Duration LONGEST_DOWNTIME = Duration.ofHours(24);

	private final OpenRuns openRuns = new OpenRuns();

	@Test
	void removeGivesTheTenantOfEachRunWhenTwoTenantsHaveAnOpenRun() {
		openRuns.add("run1", ACME, LONGEST_DOWNTIME, null);
		openRuns.add("run2", GLOBEX, LONGEST_DOWNTIME, null);

		assertEquals(Optional.of(ACME), openRuns.remove("run1"));
		assertEquals(Optional.of(GLOBEX), openRuns.remove("run2"));
	}

	@Test
	void removeGivesNothingWhenTheRunEndedOrIsUnknown() {
		openRuns.add("run1", ACME, LONGEST_DOWNTIME, null);
		openRuns.remove("run1");

		assertEquals(Optional.empty(), openRuns.remove("run1"));
		assertEquals(Optional.empty(), openRuns.remove("run2"));
	}

	/** Only 1 of the 2 earlier runs started. */
	@Test
	void addKeepsEachEarlierRunUntilItsEnd() {
		openRuns.add("started", ACME, LONGEST_DOWNTIME, null);
		openRuns.add("waiting", GLOBEX, LONGEST_DOWNTIME, null);
		openRuns.start("started");

		openRuns.add("next", ACME, LONGEST_DOWNTIME, null);

		assertEquals(Map.of(ACME, Set.of("started", "next"), GLOBEX, Set.of("waiting")), openRuns.byTenant());
		assertEquals(Optional.of(GLOBEX), openRuns.remove("waiting"));
		assertEquals(Optional.of(ACME), openRuns.remove("started"));
		assertEquals(Map.of(ACME, Set.of("next")), openRuns.byTenant());
	}

	@Test
	void startGivesTheTenantAndKeepsTheRunUntilItsEnd() {
		openRuns.add("run1", ACME, LONGEST_DOWNTIME, null);

		assertEquals(Optional.of(ACME), openRuns.start("run1"));

		assertEquals(Optional.of(ACME), openRuns.remove("run1"));
		assertEquals(Optional.empty(), openRuns.remove("run1"));
	}

	@Test
	void startGivesNothingAndKeepsNothingWhenTheRunIsUnknown() {
		assertEquals(Optional.empty(), openRuns.start("run1"));

		assertEquals(Optional.empty(), openRuns.remove("run1"));
	}

	@Test
	void byTenantGivesTheWaitingAndTheStartedRunsWhenTwoTenantsHaveOpenRuns() {
		openRuns.add("run1", ACME, LONGEST_DOWNTIME, null);
		openRuns.add("run2", GLOBEX, LONGEST_DOWNTIME, null);
		openRuns.add("run3", ACME, LONGEST_DOWNTIME, null);
		openRuns.start("run1");

		assertEquals(Map.of(ACME, Set.of("run1", "run3"), GLOBEX, Set.of("run2")), openRuns.byTenant());
	}

	/** So core sends no query to the database of a tenant without an open run. */
	@Test
	void byTenantLeavesOutTheTenantWhenItsLastRunEnds() {
		openRuns.add("run1", ACME, LONGEST_DOWNTIME, null);
		openRuns.add("run2", GLOBEX, LONGEST_DOWNTIME, null);
		openRuns.start("run1");
		openRuns.remove("run1");

		assertEquals(Map.of(GLOBEX, Set.of("run2")), openRuns.byTenant());
	}

}
