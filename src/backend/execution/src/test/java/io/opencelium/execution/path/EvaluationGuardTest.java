package io.opencelium.execution.path;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The guard stops an evaluation above the limits that it gets:
 * <ul>
 * <li>The memory limit applies to the bytes that the thread allocates in the evaluation of 1 path. The bytes before the
 * start of the path do not count. In an operation of a request, the next path has the full limit again.</li>
 * <li>The time limit applies to all paths of 1 answer together. The guard reads the time from the clock that the time
 * limit has.</li>
 * </ul>
 */
class EvaluationGuardTest {

	private static final long MB = 1_048_576;

	/** The bytes that the thread allocated before the first path. */
	private static final long BEFORE = 7 * MB;

	private final AtomicLong allocated = new AtomicLong(BEFORE);

	private final AtomicLong now = new AtomicLong(-1_000);

	/** The first limit is less than the limit of a connector test, 128 MB, and the second is more. */
	@ParameterizedTest(name = "{0} MB")
	@ValueSource(longs = { 1, 1000 })
	void checkNowThrowsPathMemoryLimitExceptionOnlyWhenThePathAllocatesMoreThanTheGivenLimit(long limitMb) {
		EvaluationGuard guard = new EvaluationGuard(TimeLimit.none(), limitMb * MB, allocated::get);
		assertTrue(guard.startPath());

		allocated.set(BEFORE + limitMb * MB);
		assertDoesNotThrow(guard::checkNow);

		allocated.set(BEFORE + limitMb * MB + 1);
		assertThrows(PathMemoryLimitException.class, guard::checkNow);
	}

	@Test
	void checkNowPassesWhenTwoPathsTogetherAllocateMoreThanTheGivenLimit() {
		EvaluationGuard guard = new EvaluationGuard(TimeLimit.none(), 200 * MB, allocated::get);
		assertTrue(guard.startPath());
		allocated.addAndGet(150 * MB);
		assertDoesNotThrow(guard::checkNow);
		guard.endPath();

		assertTrue(guard.startPath());
		allocated.addAndGet(150 * MB);

		assertDoesNotThrow(guard::checkNow);
	}

	@Test
	void checkNowThrowsPathTimeLimitExceptionOnlyWhenTheClockIsAfterTheEndOfTheTime() {
		EvaluationGuard guard = new EvaluationGuard(TimeLimit.after(Duration.ofSeconds(5), now::get), 1000 * MB,
				allocated::get);
		assertTrue(guard.startPath());

		now.addAndGet(Duration.ofSeconds(5).toNanos() - 1);
		assertDoesNotThrow(guard::checkNow);

		now.addAndGet(2);
		assertThrows(PathTimeLimitException.class, guard::checkNow);
	}

	@Test
	void checkNowThrowsPathTimeLimitExceptionWhenTwoPathsTogetherNeedMoreThanTheTime() {
		EvaluationGuard guard = new EvaluationGuard(TimeLimit.after(Duration.ofSeconds(5), now::get), 1000 * MB,
				allocated::get);
		assertTrue(guard.startPath());
		now.addAndGet(Duration.ofSeconds(3).toNanos());
		assertDoesNotThrow(guard::checkNow);
		guard.endPath();

		assertTrue(guard.startPath());
		now.addAndGet(Duration.ofSeconds(3).toNanos());

		assertThrows(PathTimeLimitException.class, guard::checkNow);
	}

}
