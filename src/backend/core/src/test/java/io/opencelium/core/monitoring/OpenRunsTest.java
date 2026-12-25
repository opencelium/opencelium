package io.opencelium.core.monitoring;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.testsupport.MutableClock;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The memory of the open runs gives the tenant of the start of a run, 1 time. It forgets a run at its latest start time,
 * when the next run starts.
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

}
