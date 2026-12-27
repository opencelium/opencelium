package io.opencelium.core.dispatch.queue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantRunnerFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;

/**
 * The end of core during the turns of 2 runs. No engine has these runs yet, and the next step of the end of core stops the
 * runs of the engine. So the queue waits for the 2 turns first, and each of the runs comes to an end. A third run waits for
 * its turn, and it gets none.
 */
@Timeout(30)
class RunQueueTest {

	private static final TenantId ACME = TenantId.of("acme");

	/** Far longer than each correct step. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/** A stop that does not wait ends in this time. */
	private static final Duration LOOK_AT_AN_OPEN_CALL = Duration.ofSeconds(1);

	private final RunTurn turn = mock(RunTurn.class);

	private final RunQueue queue = new RunQueue(turn, TenantRunnerFixture.inTheCloudMode());

	private final List<String> begun = new CopyOnWriteArrayList<>();

	private final List<String> ended = new CopyOnWriteArrayList<>();

	private final CountDownLatch endOfTheTurns = new CountDownLatch(1);

	@BeforeEach
	void holdEachTurn() {
		willAnswer(call -> {
			begun.add(call.getArgument(0));
			endOfTheTurns.await();
			ended.add(call.getArgument(0));
			return null;
		}).given(turn).give(anyString());
		queue.start();
	}

	@AfterEach
	void noTurnStaysOpen() {
		endOfTheTurns.countDown();
		queue.stop();
	}

	@Test
	void stopWaitsForTheRunsInTheirTurnAndGivesNoOtherRunATurnWhenARunWaits() {
		queue.add(ACME, "run-1");
		queue.add(ACME, "run-2");
		queue.add(ACME, "run-3");
		await().atMost(LONGEST_WAIT).until(() -> begun.size() == 2);

		CompletableFuture<Void> stop = CompletableFuture.runAsync(queue::stop);
		await().during(LOOK_AT_AN_OPEN_CALL).atMost(LONGEST_WAIT).until(() -> !stop.isDone());
		endOfTheTurns.countDown();

		assertThat(stop).as("the stop after the end of the 2 turns").succeedsWithin(LONGEST_WAIT);
		assertThat(ended).as("the runs whose turn ended before the end of the stop")
			.containsExactlyInAnyOrder("run-1", "run-2");
		assertThat(begun).as("the runs that got a turn").containsExactlyInAnyOrder("run-1", "run-2");
	}

	/** The turn waits for all time, as with a database that does not answer. The limit of the stop is 10 seconds. */
	@Test
	void stopEndsAfter10SecondsWhenATurnDoesNotEnd() {
		queue.add(ACME, "run-1");
		await().atMost(LONGEST_WAIT).until(() -> begun.size() == 1);

		CompletableFuture<Void> stop = CompletableFuture.runAsync(queue::stop);

		await().atLeast(Duration.ofSeconds(9)).atMost(Duration.ofSeconds(14)).until(stop::isDone);
		assertThat(ended).as("the runs whose turn ended").isEmpty();
	}

}
