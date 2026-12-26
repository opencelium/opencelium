package io.opencelium.core.dispatch.queue;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.core.dispatch.StartsBusyException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The places for the starts of workflows. A start without a free place waits, and it is busy after the longest wait. Each
 * start gives back exactly the place that it took.
 */
@Timeout(30)
class StartPlacesTest {

	/** A short wait for a free place, so that a busy start ends fast. */
	private static final Duration SHORT_WAIT = Duration.ofMillis(200);

	/** The time in which a start that waits for a place must not end. */
	private static final Duration WAITING = Duration.ofMillis(500);

	/** Far longer than each correct wait of a test. */
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	private final Semaphore places = new Semaphore(1);

	@Test
	void inAPlaceGivesTheResultAndHoldsThePlaceOnlyDuringTheStart() {
		StartPlaces starts = new StartPlaces(places, SHORT_WAIT);

		int freeDuringTheStart = starts.inAPlace(places::availablePermits);

		assertThat(freeDuringTheStart).as("the free places during the start").isZero();
		assertThat(places.availablePermits()).as("the free places after the start").isEqualTo(1);
	}

	@Test
	void inAPlaceGivesThePlaceBackWhenTheStartThrows() {
		StartPlaces starts = new StartPlaces(places, SHORT_WAIT);

		assertThatThrownBy(() -> starts.inAPlace(() -> {
			throw new IllegalArgumentException("a failed start");
		})).isExactlyInstanceOf(IllegalArgumentException.class);

		assertThat(places.availablePermits()).as("the free places after the start").isEqualTo(1);
	}

	@Test
	void inAPlaceIsBusyAfterTheWaitWhenNoPlaceGetsFree() {
		places.acquireUninterruptibly();
		StartPlaces starts = new StartPlaces(places, SHORT_WAIT);
		AtomicBoolean started = new AtomicBoolean();

		long begin = System.nanoTime();
		assertThatThrownBy(() -> starts.inAPlace(() -> started.getAndSet(true)))
			.isExactlyInstanceOf(StartsBusyException.class);
		Duration waited = Duration.ofNanos(System.nanoTime() - begin);

		assertThat(waited).as("the wait of the start").isGreaterThanOrEqualTo(SHORT_WAIT);
		assertThat(started).as("the start ran").isFalse();
		assertThat(places.availablePermits()).as("the free places after the busy start").isZero();
	}

	@Test
	void inAPlaceGivesTheResultWhenAPlaceGetsFreeWithinTheWait() throws Exception {
		places.acquireUninterruptibly();
		StartPlaces starts = new StartPlaces(places, TIMEOUT);

		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<String> start = threads.submit(() -> starts.inAPlace(() -> "the run"));
			assertWaits(start);
			places.release();

			assertThat(start.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isEqualTo("the run");
		}
		assertThat(places.availablePermits()).as("the free places after the start").isEqualTo(1);
	}

	@Test
	void inAPlaceIsBusyAndKeepsTheInterruptWhenTheThreadIsInterruptedDuringTheWait() {
		StartPlaces starts = new StartPlaces(places, TIMEOUT);
		places.acquireUninterruptibly();

		Thread.currentThread().interrupt();
		try {
			assertThatThrownBy(() -> starts.inAPlace(() -> "the run")).isExactlyInstanceOf(StartsBusyException.class);
		}
		finally {
			assertThat(Thread.interrupted()).as("the interrupt of the thread").isTrue();
		}
		assertThat(places.availablePermits()).as("the free places after the busy start").isZero();
	}

	/** The places of the application: 2 starts run, and a third one is busy after 5 seconds. */
	@Test
	void inAPlaceIsBusyAfter5SecondsWhen2StartsOfTheApplicationRun() throws Exception {
		StartPlaces starts = new StartPlaces();
		CountDownLatch bothRun = new CountDownLatch(2);
		CountDownLatch end = new CountDownLatch(1);

		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int number = 1; number <= 2; number++) {
				threads.submit(() -> starts.inAPlace(() -> {
					bothRun.countDown();
					return await(end);
				}));
			}
			try {
				assertThat(bothRun.await(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).as("2 starts run").isTrue();

				long begin = System.nanoTime();
				assertThatThrownBy(() -> starts.inAPlace(() -> "the third run"))
					.isExactlyInstanceOf(StartsBusyException.class);

				assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("the wait of the third start")
					.isBetween(Duration.ofSeconds(5), Duration.ofSeconds(8));
			}
			finally {
				end.countDown();
			}
		}
	}

	private static boolean await(CountDownLatch latch) {
		try {
			return latch.await(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	/** The start in the other thread gives no result while the test holds the place. */
	private static void assertWaits(Future<String> start) {
		assertThatThrownBy(() -> start.get(WAITING.toMillis(), TimeUnit.MILLISECONDS))
			.as("the result of the start while the place is taken")
			.isInstanceOf(TimeoutException.class);
	}

}
