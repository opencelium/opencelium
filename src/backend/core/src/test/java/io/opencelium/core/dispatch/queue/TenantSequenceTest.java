package io.opencelium.core.dispatch.queue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The sequence in which the tenants get the free places during 1 look into the run queues.
 * <ul>
 * <li>The tenant that waits longest for a turn is the next one.</li>
 * <li>A tenant that got a turn is behind the others then, so the tenants take turns.</li>
 * <li>A tenant that can get no turn, for example at its limit, is left out until the end of the look, and the others go
 * on.</li>
 * </ul>
 * ACME waits longest, then GLOBEX, then INITECH.
 */
class TenantSequenceTest {

	private static final RunQueueDocument ACME = waitsSince("2030-01-02T02:00:01Z", "acme");

	private static final RunQueueDocument GLOBEX = waitsSince("2030-01-02T02:00:02Z", "globex");

	private static final RunQueueDocument INITECH = waitsSince("2030-01-02T02:00:03Z", "initech");

	@Test
	void nextGivesTheTenantThatWaitsLongestUntilTheSequenceChanges() {
		TenantSequence sequence = new TenantSequence(List.of(ACME, GLOBEX, INITECH));

		assertThat(sequence.next()).as("the next tenant").contains(ACME);
		assertThat(sequence.next()).as("the next tenant without a turn in the meantime").contains(ACME);
	}

	@Test
	void nextGivesTheTenantsInTurnsWhenEachOneGetsATurn() {
		TenantSequence sequence = new TenantSequence(List.of(ACME, GLOBEX, INITECH));

		List<RunQueueDocument> turns = turnsOf(sequence, 5);

		assertThat(turns).as("the tenant of each turn").containsExactly(ACME, GLOBEX, INITECH, ACME, GLOBEX);
	}

	@Test
	void nextGivesTheOtherTenantsInTurnsWhenATenantIsLeftOut() {
		TenantSequence sequence = new TenantSequence(List.of(ACME, GLOBEX, INITECH));

		sequence.leaveOut(ACME);

		assertThat(turnsOf(sequence, 4)).as("the tenant of each turn").containsExactly(GLOBEX, INITECH, GLOBEX, INITECH);
	}

	@Test
	void nextGivesTheTenantAgainWhenNoOtherTenantWaits() {
		TenantSequence sequence = new TenantSequence(List.of(ACME));

		assertThat(turnsOf(sequence, 2)).as("the tenant of each turn").containsExactly(ACME, ACME);
	}

	/** ACME gets a turn first, and then it is at its limit. */
	@Test
	void nextGivesNothingWhenEachTenantIsLeftOut() {
		TenantSequence sequence = new TenantSequence(List.of(ACME, GLOBEX));
		sequence.putLast(ACME);

		sequence.leaveOut(GLOBEX);
		sequence.leaveOut(ACME);

		assertThat(sequence.next()).as("the next tenant").isEmpty();
	}

	@Test
	void nextGivesNothingWhenNoTenantWaits() {
		TenantSequence sequence = new TenantSequence(List.of());

		assertThat(sequence.next()).as("the next tenant").isEmpty();
	}

	/** Gives this number of turns, each one to the next tenant. */
	private static List<RunQueueDocument> turnsOf(TenantSequence sequence, int number) {
		List<RunQueueDocument> turns = new ArrayList<>();
		for (int turn = 0; turn < number; turn++) {
			RunQueueDocument next = sequence.next().orElseThrow();
			turns.add(next);
			sequence.putLast(next);
		}
		return turns;
	}

	private static RunQueueDocument waitsSince(String time, String tenant) {
		return new RunQueueDocument(tenant, Instant.parse(time), "start-of-" + tenant);
	}

}
