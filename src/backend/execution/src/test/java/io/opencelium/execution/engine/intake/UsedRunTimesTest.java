package io.opencelium.execution.engine.intake;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.execution.engine.flow.LongestRunTime;
import io.opencelium.execution.state.WorkingFile;
import io.opencelium.execution.testsupport.fake.MovedClock;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// The timer of the class gives each look to the test, so a look comes exactly when the test wants it.
@Timeout(60)
class UsedRunTimesTest {

	private static final ThreadFactory THREADS = Thread.ofPlatform().daemon().factory();

	private static final String RUN = "4f9a0c27d1b84e6fa35c70d21e98b6f3";

	private static final Instant START = Instant.parse("2030-01-02T02:00:00Z");

	private final MovedClock clock = new MovedClock(START);

	private final TimerWithLooksOfTheTest timer = new TimerWithLooksOfTheTest();

	@TempDir
	private Path dataDirectory;

	private UsedRunTimes usedRunTimes;

	private WorkingFile file;

	@BeforeEach
	void saveTheRun() {
		usedRunTimes = new UsedRunTimes(timer);
		file = WorkingFile.open(dataDirectory, THREADS);
		file.saveRun(RUN, "acme", new byte[] { 1 });
	}

	@AfterEach
	void closeTheFile() {
		usedRunTimes.close();
		file.close();
	}

	@Test
	void keepWritingWritesTheUsedRunTimeEach30Seconds() {
		usedRunTimes.keepWriting(RUN, new LongestRunTime(clock, Duration.ofHours(1), Duration.ZERO), file);

		assertEquals(Duration.ZERO, usedAfterALookAt(START.plusSeconds(29)), "after 29 seconds");
		assertEquals(Duration.ofSeconds(30), usedAfterALookAt(START.plusSeconds(30)), "after 30 seconds");
		assertEquals(Duration.ofSeconds(30), usedAfterALookAt(START.plusSeconds(59)), "after 59 seconds");
		assertEquals(Duration.ofSeconds(60), usedAfterALookAt(START.plusSeconds(60)), "after 60 seconds");
	}

	@Test
	void keepWritingAddsTheTimeOfTheEarlierProcessWhenTheRunContinues() {
		usedRunTimes.keepWriting(RUN, new LongestRunTime(clock, Duration.ofHours(1), Duration.ofMinutes(10)), file);

		assertEquals(Duration.ofSeconds(630), usedAfterALookAt(START.plusSeconds(30)));
	}

	/// A timer starts no further look after a look with an exception.
	@Test
	void keepWritingGoesOnWhenAWriteFails() {
		usedRunTimes.keepWriting(RUN, new LongestRunTime(clock, Duration.ofHours(1), Duration.ZERO), file);
		file.close();
		clock.moveTo(START.plusSeconds(30));

		assertDoesNotThrow(() -> timer.look.run());
	}

	private Duration usedAfterALookAt(Instant time) {
		clock.moveTo(time);
		timer.look.run();
		return file.stateOf(RUN).usedRunTime();
	}

	private static final class TimerWithLooksOfTheTest extends ScheduledThreadPoolExecutor {

		private Runnable look;

		private TimerWithLooksOfTheTest() {
			super(1, THREADS);
		}

		@Override
		public ScheduledFuture<?> scheduleWithFixedDelay(Runnable command, long initialDelay, long delay, TimeUnit unit) {
			look = command;
			return super.scheduleWithFixedDelay(() -> {
			}, 1, 1, TimeUnit.HOURS);
		}

	}

}
