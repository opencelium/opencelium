package io.opencelium.core.connector.session;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.opencelium.common.tenant.TenantId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * The map of the locks of the sends holds an entry only while a thread holds its lock or waits for it, so that the map
 * does not grow with the number of connectors that tests have used: the last thread that leaves removes the entry, also
 * after an action that throws an exception. A thread that waits for a lock waits at most the longest wait that its call
 * gives: then it runs its action without the lock, and it releases no lock that it does not hold. A thread that is
 * interrupted while it waits throws an exception, keeps its interrupt flag, runs no action and leaves no entry.
 */
class SendLocksTest {

	private static final TenantId TENANT = TenantId.SELF_HOST;

	/** The longest wait of a call that must get the lock when the other thread releases it. */
	private static final Duration WAIT = Duration.ofSeconds(10);

	/** The longest wait of a call that must run its action without the lock. */
	private static final Duration SHORT_WAIT = Duration.ofMillis(200);

	private final SendLocks locks = new SendLocks();

	/** Lets the action of the first thread end. */
	private final CountDownLatch firstMayEnd = new CountDownLatch(1);

	@AfterEach
	void letTheFirstActionEnd() {
		firstMayEnd.countDown();
	}

	@Test
	void holdRemovesTheEntryAfterTheActionWhenNoOtherThreadWaits() {
		String result = locks.hold(TENANT, "connector-1", WAIT, () -> {
			assertThat(locks.size()).as("the entries during the action").isEqualTo(1);
			return "done";
		});

		assertThat(result).isEqualTo("done");
		assertThat(locks.size()).as("the entries after the action").isZero();
	}

	@Test
	void holdRemovesTheEntryAndGivesTheExceptionWhenTheActionThrows() {
		assertThatThrownBy(() -> locks.hold(TENANT, "connector-1", WAIT, () -> {
			throw new IllegalStateException("The action failed.");
		})).isExactlyInstanceOf(IllegalStateException.class);

		assertThat(locks.size()).as("the entries after the action").isZero();
		assertThat(locks.hold(TENANT, "connector-1", WAIT, () -> "again")).as("a later hold of the same lock")
			.isEqualTo("again");
	}

	@Test
	void holdKeepsTheEntryWhileAThreadWaitsAndRemovesItAfterTheLastThreadLeft() throws Exception {
		FutureTask<String> first = firstHolding();
		FutureTask<String> second = new FutureTask<>(() -> locks.hold(TENANT, "connector-1", WAIT, () -> "second"));
		Thread secondThread = Thread.ofPlatform().daemon().start(second);

		await().atMost(WAIT).until(() -> secondThread.getState() == Thread.State.TIMED_WAITING);
		assertThat(locks.size()).as("the entries while the second thread waits").isEqualTo(1);
		firstMayEnd.countDown();

		assertThat(first.get(WAIT.toSeconds(), TimeUnit.SECONDS)).isEqualTo("first");
		assertThat(second.get(WAIT.toSeconds(), TimeUnit.SECONDS)).isEqualTo("second");
		assertThat(locks.size()).as("the entries after the last thread left").isZero();
	}

	/**
	 * The first thread holds the lock until the test lets it end. The second call waits for the short wait, and then runs
	 * its action while the first thread still holds the lock: the action sees that the first action is not over, and the
	 * time since the call is at least the longest wait. The second call leaves without an exception, so it released no
	 * lock that it did not hold, and the first thread still holds its lock when the second call returned.
	 */
	@Test
	void holdRunsTheActionWithoutTheLockAfterTheLongestWaitWhenAnotherThreadKeepsTheLock() throws Exception {
		FutureTask<String> first = firstHolding();
		AtomicBoolean firstStillHolds = new AtomicBoolean();
		AtomicLong waitedNanos = new AtomicLong();
		long start = System.nanoTime();
		FutureTask<String> second = new FutureTask<>(() -> locks.hold(TENANT, "connector-1", SHORT_WAIT, () -> {
			waitedNanos.set(System.nanoTime() - start);
			firstStillHolds.set(firstMayEnd.getCount() > 0);
			return "second";
		}));
		Thread.ofPlatform().daemon().start(second);

		assertThat(second.get(WAIT.toSeconds(), TimeUnit.SECONDS)).as("the result of the second call").isEqualTo("second");
		assertThat(firstStillHolds).as("the first action is not over when the second action runs").isTrue();
		assertThat(waitedNanos.get()).as("the time of the second call before its action, in nanoseconds")
			.isGreaterThanOrEqualTo(SHORT_WAIT.toNanos());
		assertThat(locks.size()).as("the entries while the first thread holds its lock").isEqualTo(1);
		assertThat(first.isDone()).as("the first call is still running").isFalse();
		firstMayEnd.countDown();

		assertThat(first.get(WAIT.toSeconds(), TimeUnit.SECONDS)).isEqualTo("first");
		assertThat(locks.size()).as("the entries after both calls left").isZero();
	}

	/**
	 * The second call waits for the first thread. The test interrupts the waiting thread. The call throws an exception
	 * with the interrupt flag of the thread set, its action does not run, and the entry stays only for the first thread
	 * until that thread leaves.
	 */
	@Test
	void holdThrowsAndRunsNoActionAndKeepsTheInterruptFlagWhenTheWaitingThreadIsInterrupted() throws Exception {
		FutureTask<String> first = firstHolding();
		AtomicBoolean actionRan = new AtomicBoolean();
		AtomicBoolean flagSetAfterTheException = new AtomicBoolean();
		FutureTask<String> second = new FutureTask<>(() -> {
			try {
				return locks.hold(TENANT, "connector-1", WAIT, () -> {
					actionRan.set(true);
					return "second";
				});
			}
			catch (IllegalStateException exception) {
				flagSetAfterTheException.set(Thread.currentThread().isInterrupted());
				throw exception;
			}
		});
		Thread secondThread = Thread.ofPlatform().daemon().start(second);
		await().atMost(WAIT).until(() -> secondThread.getState() == Thread.State.TIMED_WAITING);

		secondThread.interrupt();

		assertThatThrownBy(() -> second.get(WAIT.toSeconds(), TimeUnit.SECONDS)).as("the result of the second call")
			.isExactlyInstanceOf(ExecutionException.class)
			.cause()
			.isExactlyInstanceOf(IllegalStateException.class);
		assertThat(actionRan).as("the action of the interrupted call ran").isFalse();
		assertThat(flagSetAfterTheException).as("the interrupt flag after the exception").isTrue();
		assertThat(locks.size()).as("the entries while the first thread holds its lock").isEqualTo(1);
		firstMayEnd.countDown();

		assertThat(first.get(WAIT.toSeconds(), TimeUnit.SECONDS)).isEqualTo("first");
		assertThat(locks.size()).as("the entries after the first thread left").isZero();
	}

	/** Starts a thread whose call holds the lock until the test lets its action end; returns after the action started. */
	private FutureTask<String> firstHolding() throws InterruptedException {
		CountDownLatch firstHolds = new CountDownLatch(1);
		FutureTask<String> first = new FutureTask<>(() -> locks.hold(TENANT, "connector-1", WAIT, () -> {
			firstHolds.countDown();
			awaitThe(firstMayEnd);
			return "first";
		}));
		Thread.ofPlatform().daemon().start(first);
		assertThat(firstHolds.await(WAIT.toSeconds(), TimeUnit.SECONDS)).as("the first thread holds the lock").isTrue();
		return first;
	}

	private static void awaitThe(CountDownLatch latch) {
		try {
			if (!latch.await(WAIT.toSeconds(), TimeUnit.SECONDS)) {
				throw new IllegalStateException("The test did not let the first action end.");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("The first action was interrupted.", ex);
		}
	}

}
