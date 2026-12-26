package io.opencelium.core.dispatch.queue;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import io.opencelium.core.testsupport.MutableClock;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The job messages of all waiting runs together can have exactly the limit, and not 1 byte more. A run counts until its
 * end or until its latest start time, and a run without space does not count. The tests use a limit of 100 bytes, if a
 * test does not say another one.
 */
class WaitingRunsTest {

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private static final Instant LATEST_START_TIME = Instant.parse("2030-01-02T03:00:00Z");

	private static final Instant LATER = Instant.parse("2030-01-02T04:00:00Z");

	private final MutableClock clock = new MutableClock(START);

	private final WaitingRuns waitingRuns = new WaitingRuns(clock);

	@Test
	void addGivesTrueOnlyUntilTheJobMessagesTogetherHaveExactlyTheLimit() {
		assertThat(add("run1", 60)).as("60 bytes").isTrue();
		assertThat(add("run2", 40)).as("60 and 40 bytes").isTrue();
		assertThat(add("run3", 1)).as("1 byte above the limit").isFalse();
	}

	@Test
	void addDoesNotCountTheRunWhenItHasNoSpace() {
		assertThat(add("run1", 60)).as("60 bytes").isTrue();
		assertThat(add("run2", 41)).as("1 byte above the limit").isFalse();

		assertThat(add("run3", 40)).as("exactly the limit without the run that has no space").isTrue();
	}

	/** The limit of 1 job message can be larger than the limit of all waiting runs. */
	@Test
	void addGivesFalseWhenNoOtherRunWaitsAndTheJobMessageIsAboveTheLimit() {
		assertThat(add("run1", 101)).isFalse();
	}

	@Test
	void addUsesTheNewLimitWhenTheLimitChangesBetween2Starts() {
		assertThat(waitingRuns.add("run1", 60, LATEST_START_TIME, 100)).as("the limit 100").isTrue();

		assertThat(waitingRuns.add("run2", 10, LATEST_START_TIME, 50)).as("the smaller limit 50").isFalse();
		assertThat(waitingRuns.add("run3", 90, LATEST_START_TIME, 150)).as("the larger limit 150").isTrue();
	}

	/** 100 job messages of 100 MB: the largest value of each of the 2 settings. The sum has more digits than an int. */
	@Test
	void addGivesFalseOnlyAboveTheLimitWhenTheLimitIs10000Megabytes() {
		for (int number = 1; number <= 100; number++) {
			assertThat(waitingRuns.add("run" + number, 104_857_600L, LATEST_START_TIME, 10_485_760_000L))
				.as("the job message %d", number)
				.isTrue();
		}

		assertThat(waitingRuns.add("run101", 1, LATEST_START_TIME, 10_485_760_000L)).as("1 byte above the limit")
			.isFalse();
	}

	@Test
	void removeGivesBackTheSpaceOfTheRunWhenItsWaitEnds() {
		add("run1", 70);
		add("run2", 30);

		waitingRuns.remove("run1");

		assertThat(add("run3", 71)).as("1 byte above the space of the first run").isFalse();
		assertThat(add("run4", 70)).as("exactly the space of the first run").isTrue();
	}

	@Test
	void removeChangesNothingWhenTheRunIsUnknownOrDoesNotCountAnyMore() {
		add("run1", 50);
		add("run2", 50);

		waitingRuns.remove("run1");
		waitingRuns.remove("run1");
		waitingRuns.remove("unknown");

		assertThat(add("run3", 51)).as("1 byte above the space of the first run").isFalse();
		assertThat(add("run4", 50)).as("exactly the space of the first run").isTrue();
	}

	@Test
	void addCountsNoRunWhoseLatestStartTimeIsThere() {
		add("run1", 60);
		waitingRuns.add("run2", 40, LATER, 100);

		clock.set(LATEST_START_TIME.minusMillis(1));
		assertThat(waitingRuns.add("run3", 1, LATER, 100)).as("1 millisecond before the latest start time").isFalse();

		clock.set(LATEST_START_TIME);
		assertThat(waitingRuns.add("run4", 61, LATER, 100)).as("1 byte above the space of the first run").isFalse();
		assertThat(waitingRuns.add("run5", 60, LATER, 100)).as("exactly the space of the first run").isTrue();
	}

	/** The engine can report the end of a run after its latest start time. */
	@Test
	void removeGivesBackNoSpaceWhenTheLatestStartTimeOfTheRunIsOver() {
		add("run1", 100);
		clock.set(LATEST_START_TIME);
		assertThat(waitingRuns.add("run2", 100, LATER, 100)).as("the run after the first one").isTrue();

		waitingRuns.remove("run1");

		assertThat(waitingRuns.add("run3", 1, LATER, 100)).as("1 byte above the limit").isFalse();
	}

	/** 50 starts of 10 bytes come at the same moment, and the limit has space for 10 of them. */
	@RepeatedTest(20)
	void addGivesTrueOnlyForTheRunsWithSpaceWhenManyRunsStartAtTheSameTime() throws Exception {
		CyclicBarrier together = new CyclicBarrier(50);
		List<Callable<Boolean>> starts = IntStream.range(0, 50).<Callable<Boolean>>mapToObj(number -> () -> {
			together.await(10, TimeUnit.SECONDS);
			return add("run" + number, 10);
		}).toList();

		int counted = 0;
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			for (Future<Boolean> start : threads.invokeAll(starts)) {
				counted += start.get() ? 1 : 0;
			}
		}

		assertThat(counted).as("the runs with space").isEqualTo(10);
	}

	/** Adds a run with the latest start time {@link #LATEST_START_TIME} and with the limit of 100 bytes. */
	private boolean add(String run, long bytes) {
		return waitingRuns.add(run, bytes, LATEST_START_TIME, 100);
	}

}
