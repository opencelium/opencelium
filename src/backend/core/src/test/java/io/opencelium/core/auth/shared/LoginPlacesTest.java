package io.opencelium.core.auth.shared;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The places of the logins that wait for an external login server. A login without a free place waits, and it is busy
 * after the longest wait. When too many logins wait already, the next one is busy at once. Each login gives back exactly
 * the place that it took.
 */
@Timeout(30)
class LoginPlacesTest {

	/** A short wait for a free place, so that a busy login ends fast. */
	private static final Duration SHORT_WAIT = Duration.ofMillis(200);

	/** The time in which a login that waits for a place must not end. */
	private static final Duration WAITING = Duration.ofMillis(500);

	/** Far longer than each correct wait of a test. */
	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	private static final int LOGINS_OF_THE_APPLICATION = 20;

	private static final int WAITING_LOGINS_OF_THE_APPLICATION = 20;

	private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

	/** Ends each login that {@link #startALoginThatKeepsItsPlace} started. */
	private final CountDownLatch end = new CountDownLatch(1);

	@AfterEach
	void endTheLogins() {
		end.countDown();
		threads.close();
	}

	@Test
	void inAPlaceGivesThePlaceBackWhenTheLoginEndsAndWhenItThrows() {
		LoginPlaces places = new LoginPlaces(1, 0, SHORT_WAIT);

		assertThat(places.inAPlace(() -> "the first login")).isEqualTo("the first login");
		assertThatThrownBy(() -> places.inAPlace(() -> {
			throw new IllegalArgumentException("a failed login");
		})).isExactlyInstanceOf(IllegalArgumentException.class);

		assertThat(places.inAPlace(() -> "the last login")).isEqualTo("the last login");
	}

	@Test
	void inAPlaceIsBusyAfterTheWaitAndDoesNotRunTheLoginWhenNoPlaceGetsFree() throws Exception {
		LoginPlaces places = new LoginPlaces(1, 1, SHORT_WAIT);
		startALoginThatKeepsItsPlace(places);
		AtomicBoolean ran = new AtomicBoolean();

		long begin = System.nanoTime();
		assertThatThrownBy(() -> places.inAPlace(() -> ran.getAndSet(true)))
			.isExactlyInstanceOf(LoginPlacesBusyException.class);

		assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("the wait").isGreaterThanOrEqualTo(SHORT_WAIT);
		assertThat(ran).as("the login ran").isFalse();
	}

	@Test
	void inAPlaceGivesTheResultWhenAPlaceGetsFreeDuringTheWait() throws Exception {
		LoginPlaces places = new LoginPlaces(1, 1, TIMEOUT);
		startALoginThatKeepsItsPlace(places);

		Future<String> login = threads.submit(() -> places.inAPlace(() -> "the waiting login"));
		assertWaits(login);
		end.countDown();

		assertThat(resultOf(login)).isEqualTo("the waiting login");
	}

	@Test
	void inAPlaceIsBusyAtOnceWhenTooManyLoginsWaitAlready() throws Exception {
		LoginPlaces places = new LoginPlaces(1, 1, TIMEOUT);
		startALoginThatKeepsItsPlace(places);
		FutureTask<String> waiting = new FutureTask<>(() -> places.inAPlace(() -> "the waiting login"));
		Thread thread = Thread.startVirtualThread(waiting);
		// Before this state, the login too many could take the place in the line.
		Awaitility.await().atMost(TIMEOUT).until(() -> thread.getState() == Thread.State.TIMED_WAITING);
		assertWaits(waiting);

		long begin = System.nanoTime();
		assertThatThrownBy(() -> places.inAPlace(() -> "a login too many"))
			.isExactlyInstanceOf(LoginPlacesBusyException.class);

		assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("the wait").isLessThan(TIMEOUT.dividedBy(2));
		end.countDown();
		assertThat(resultOf(waiting)).as("the login that waited").isEqualTo("the waiting login");
	}

	@Test
	void inAPlaceIsBusyAndKeepsTheInterruptWhenTheThreadIsInterruptedDuringTheWait() throws Exception {
		LoginPlaces places = new LoginPlaces(1, 1, TIMEOUT);
		startALoginThatKeepsItsPlace(places);

		Thread.currentThread().interrupt();
		try {
			assertThatThrownBy(() -> places.inAPlace(() -> "the login"))
				.isExactlyInstanceOf(LoginPlacesBusyException.class);
		}
		finally {
			assertThat(Thread.interrupted()).as("the interrupt of the thread").isTrue();
		}
	}

	/** The places of the application: 20 logins run, 20 more wait 5 seconds, and the next one is busy at once. */
	@Test
	void inAPlaceIsBusyAtOnceOrAfter5SecondsWhen20LoginsOfTheApplicationRun() throws Exception {
		LoginPlaces places = new LoginPlaces();
		for (int number = 1; number <= LOGINS_OF_THE_APPLICATION; number++) {
			startALoginThatKeepsItsPlace(places);
		}

		List<Future<Duration>> refused = new ArrayList<>();
		for (int number = 1; number <= WAITING_LOGINS_OF_THE_APPLICATION + 1; number++) {
			refused.add(threads.submit(() -> waitOfABusyLogin(places)));
		}

		List<Duration> waits = new ArrayList<>();
		for (Future<Duration> login : refused) {
			waits.add(resultOf(login));
		}
		waits.sort(null);
		assertThat(waits.getFirst()).as("the wait of the login too many").isLessThan(Duration.ofSeconds(3));
		assertThat(waits.subList(1, waits.size())).as("the waits of the other logins")
			.allSatisfy(wait -> assertThat(wait).isBetween(Duration.ofSeconds(5), Duration.ofSeconds(9)));
	}

	/** Returns when the login has its place, which it keeps until {@link #end}. */
	private void startALoginThatKeepsItsPlace(LoginPlaces places) throws InterruptedException {
		CountDownLatch runs = new CountDownLatch(1);
		threads.submit(() -> places.inAPlace(() -> {
			runs.countDown();
			return await(end);
		}));
		assertThat(await(runs)).as("the login has a place").isTrue();
	}

	private static Duration waitOfABusyLogin(LoginPlaces places) {
		long begin = System.nanoTime();
		assertThatThrownBy(() -> places.inAPlace(() -> "a login that must be busy"))
			.isExactlyInstanceOf(LoginPlacesBusyException.class);
		return Duration.ofNanos(System.nanoTime() - begin);
	}

	private static boolean await(CountDownLatch latch) {
		try {
			return latch.await(2 * TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	private static <T> T resultOf(Future<T> login) throws InterruptedException, ExecutionException, TimeoutException {
		return login.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
	}

	/** The login in the other thread gives no result while each place is taken. */
	private static void assertWaits(Future<String> login) {
		assertThatThrownBy(() -> login.get(WAITING.toMillis(), TimeUnit.MILLISECONDS))
			.as("the result of the login while each place is taken")
			.isInstanceOf(TimeoutException.class);
	}

}
