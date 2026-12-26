package io.opencelium.core.dispatch.watch;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.opencelium.core.monitoring.OpenRunRecords;
import io.opencelium.core.tenant.TenantRunnerFixture;
import io.opencelium.core.testsupport.fake.SilentTransport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The timer repeats the rounds of the watch until its stop. A round with a failure must not end the timer, because then no
 * run of this process would get a later state or a stop from another core instance.
 * <p>
 * The test starts each round itself, so it waits for no real time. Each round asks 1 time for the tenants with open runs.
 */
@ExtendWith(OutputCaptureExtension.class)
class RunWatchTimerTest {

	private static final String TEXT_OF_THE_FAILURE = "a value of the run";

	/** A read shows the change of a node 2 seconds later or earlier. Half of this time stays for the write. */
	private static final Duration LONGEST_INTERVAL = Duration.ofSeconds(1);

	private final OpenRunRecords records = mock(OpenRunRecords.class);

	/** Each thread that the timer asked for, in the sequence of its starts. */
	private final List<ManualThread> threads = new ArrayList<>();

	private final RunWatchTimer timer = new RunWatchTimer(new RunWatch(records, TenantRunnerFixture.inTheCloudMode(),
			new SilentTransport(), _ -> {
			}, Thread.ofVirtual().factory()), () -> {
				ManualThread thread = new ManualThread();
				threads.add(thread);
				return thread.executor;
			});

	@Test
	void timerStartsLaterRoundsAndLogsTheClassOnceWhenRoundsFail(CapturedOutput output) {
		when(records.tenants()).thenThrow(new IllegalStateException(TEXT_OF_THE_FAILURE))
			.thenThrow(new IllegalStateException(TEXT_OF_THE_FAILURE))
			.thenReturn(Set.of());
		timer.start();

		threads.getFirst().runARound();
		threads.getFirst().runARound();
		threads.getFirst().runARound();

		verify(records, times(3)).tenants();
		assertThat(output.getAll().lines()).as("the log lines about the failures")
			.filteredOn(line -> line.contains(IllegalStateException.class.getName()))
			.hasSize(1);
		assertThat(output.getAll()).as("the application log").doesNotContain(TEXT_OF_THE_FAILURE);
	}

	@Test
	void timerStartsNoRoundAfterItsStopAndStartsRoundsAgainAfterItsNextStart() {
		when(records.tenants()).thenReturn(Set.of());
		timer.start();
		threads.getFirst().runARound();
		verify(records, times(1)).tenants();

		timer.stop();
		assertThat(timer.isRunning()).as("the timer runs after its stop").isFalse();
		threads.getFirst().runARound();
		verify(records, times(1)).tenants();

		timer.start();
		assertThat(timer.isRunning()).as("the timer runs after its next start").isTrue();
		assertThat(threads).as("the thread of each start").hasSize(2);
		threads.getLast().runARound();
		verify(records, times(2)).tenants();
	}

	@Test
	void timerStartsTheRoundsAtAnIntervalThatLeavesTimeForTheWrite() {
		timer.start();

		assertThat(threads.getFirst().timeToTheFirstRound).as("the time to the first round")
			.isBetween(Duration.ZERO, LONGEST_INTERVAL);
		assertThat(threads.getFirst().interval).as("the time between 2 rounds")
			.isPositive()
			.isLessThanOrEqualTo(LONGEST_INTERVAL);
	}

	/**
	 * Holds the repeated task of the timer, which runs only when the test asks for it. As with a real thread, nothing runs
	 * after the stop. A failure that the task does not catch fails the test, because a real thread then has no later round.
	 */
	private static final class ManualThread {

		private final ScheduledExecutorService executor = mock(ScheduledExecutorService.class);

		private Duration timeToTheFirstRound;

		private Duration interval;

		private Runnable task;

		private ManualThread() {
			when(executor.scheduleWithFixedDelay(any(), anyLong(), anyLong(), any())).thenAnswer(call -> {
				task = call.getArgument(0);
				TimeUnit unit = call.getArgument(3);
				timeToTheFirstRound = Duration.of(call.getArgument(1), unit.toChronoUnit());
				interval = Duration.of(call.getArgument(2), unit.toChronoUnit());
				return null;
			});
			when(executor.shutdownNow()).thenAnswer(_ -> {
				task = null;
				return List.of();
			});
		}

		private void runARound() {
			if (task != null) {
				task.run();
			}
		}

	}

}
