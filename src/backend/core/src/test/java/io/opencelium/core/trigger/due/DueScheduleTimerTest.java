package io.opencelium.core.trigger.due;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.opencelium.common.tenant.TenantId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(OutputCaptureExtension.class)
class DueScheduleTimerTest {

	/// The text of an exception can hold a value of a workflow.
	private static final String TEXT = "text-" + UUID.randomUUID();

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(5);

	private static final int SPEED = 100;

	private static final Duration TIME_OF_30_LOOKS = Duration.ofSeconds(30).dividedBy(SPEED);

	private final DueSchedules dueSchedules = mock(DueSchedules.class);

	private final List<QuickExecutor> executors = new CopyOnWriteArrayList<>();

	private final CountDownLatch endOfTheHold = new CountDownLatch(1);

	private final DueScheduleTimer timer = new DueScheduleTimer(dueSchedules, this::aNewExecutor);

	@AfterEach
	void endTheHoldAndTheThreads() {
		endOfTheHold.countDown();
		executors.forEach(ScheduledExecutorService::shutdownNow);
	}

	@Test
	void timerLooksForTheDueSchedulesOfTheInstallationEachSecond() {
		timer.start();

		awaitLooks(3);
		verify(dueSchedules, never()).look(argThat(tenant -> !TenantId.SELF_HOST.equals(tenant)));
		assertThat(executors).as("the executor of the timer").singleElement().satisfies(executor -> {
			assertThat(executor.timeToTheFirstLook).as("the time to the first look")
				.isBetween(Duration.ZERO, Duration.ofSeconds(1));
			assertThat(executor.interval).as("the time between 2 looks").isEqualTo(Duration.ofSeconds(1));
		});
	}

	@Test
	void timerStartsTheNextLookOnlyAfterTheEndOfTheOpenOneWhenALookHangs() {
		holdTheFirstLook();
		timer.start();

		assertStaysTheOnlyLook();
		endOfTheHold.countDown();

		awaitLooks(2);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("failures")
	void timerStartsLaterLooksAndLogsTheClassOnceWhenLooksFailInSequence(Throwable failure, CapturedOutput output) {
		willThrow(failure, failure, failure).willDoNothing().given(dueSchedules).look(any());

		timer.start();
		awaitLooks(4);

		assertThat(linesWithTheClassOf(failure, output)).as("the log lines about the 3 failures").hasSize(1);
		assertThat(output.getAll()).as("the application log").doesNotContain(TEXT);
	}

	static Stream<Named<Throwable>> failures() {
		return Stream.of(Named.of("an exception", new IllegalStateException(TEXT)),
				Named.of("a full memory", new OutOfMemoryError(TEXT)));
	}

	@Test
	void timerLogsTheClassAgainWhenALookFailsAfterALookWithoutAFailure(CapturedOutput output) {
		Throwable failure = new IllegalStateException(TEXT);
		willThrow(failure).willDoNothing().willThrow(failure).willDoNothing().given(dueSchedules).look(any());

		timer.start();
		awaitLooks(4);

		assertThat(linesWithTheClassOf(failure, output)).as("the log lines about the 2 failures").hasSize(2);
	}

	@Test
	void stopReturnsAndNoLookFollowsBeforeTheNextStartWhenALookIsOpen() {
		holdTheFirstLook();
		timer.start();
		assertThat(timer.isRunning()).as("the timer runs after its start").isTrue();
		awaitLooks(1);

		assertTimeoutPreemptively(LONGEST_WAIT, () -> timer.stop());

		assertThat(timer.isRunning()).as("the timer runs after its stop").isFalse();
		endOfTheHold.countDown();
		assertStaysTheOnlyLook();

		timer.start();
		assertThat(timer.isRunning()).as("the timer runs after its next start").isTrue();
		awaitLooks(2);
	}

	private void holdTheFirstLook() {
		willAnswer(_ -> {
			endOfTheHold.await();
			return null;
		}).willDoNothing().given(dueSchedules).look(any());
	}

	private void awaitLooks(int number) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> verify(dueSchedules, atLeast(number)).look(TenantId.SELF_HOST));
	}

	private void assertStaysTheOnlyLook() {
		await().during(TIME_OF_30_LOOKS)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> verify(dueSchedules, times(1)).look(TenantId.SELF_HOST));
	}

	private static List<String> linesWithTheClassOf(Throwable failure, CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains(failure.getClass().getSimpleName())).toList();
	}

	private ScheduledExecutorService aNewExecutor() {
		QuickExecutor executor = new QuickExecutor();
		executors.add(executor);
		return executor;
	}

	/// Runs a repeated task as the JDK does, only 100 times as fast. The second thread is free for a wrong second look.
	private static final class QuickExecutor extends ScheduledThreadPoolExecutor {

		private volatile @Nullable Duration timeToTheFirstLook;

		private volatile @Nullable Duration interval;

		private QuickExecutor() {
			super(2, Thread.ofPlatform().daemon().factory());
		}

		@Override
		public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, long first, long delay, TimeUnit unit) {
			keepTheTimes(first, delay, unit);
			return super.scheduleWithFixedDelay(task, unit.toNanos(first) / SPEED, unit.toNanos(delay) / SPEED,
					TimeUnit.NANOSECONDS);
		}

		@Override
		public ScheduledFuture<?> scheduleAtFixedRate(Runnable task, long first, long period, TimeUnit unit) {
			keepTheTimes(first, period, unit);
			return super.scheduleAtFixedRate(task, unit.toNanos(first) / SPEED, unit.toNanos(period) / SPEED,
					TimeUnit.NANOSECONDS);
		}

		private void keepTheTimes(long first, long between, TimeUnit unit) {
			timeToTheFirstLook = Duration.of(first, unit.toChronoUnit());
			interval = Duration.of(between, unit.toChronoUnit());
		}

	}

}
