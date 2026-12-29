package io.opencelium.core.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.common.tenant.TenantId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * The places of 1 line of requests. Each OpenCelium user has 1 place or the given number of places, and only the given
 * number of requests of the user can wait for them. A line can also have a limit for the requests of all OpenCelium users
 * together. The places keep nothing for a user without a request.
 */
@Timeout(30)
class UserPlacesTest {

	private static final int WAITING_REQUESTS = 4;

	/** A short wait for the place, so that a refused request ends fast. */
	private static final Duration SHORT_WAIT = Duration.ofMillis(200);

	/** The time in which a request that waits for the place must not end. */
	private static final Duration WAITING = Duration.ofMillis(300);

	/** Far longer than each correct wait of a test. */
	private static final Duration LONG_WAIT = Duration.ofSeconds(10);

	private static final User ANNA = new User(TenantId.SELF_HOST, "anna");

	private static final User BEN = new User(TenantId.SELF_HOST, "ben");

	@Test
	void takeGivesFalseAfterTheWaitWhenTheUserHasThePlace() {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS), SHORT_WAIT);
		assertThat(take(places, ANNA)).as("the first request").isTrue();

		long begin = System.nanoTime();
		boolean second = take(places, ANNA);

		assertThat(second).as("the second request").isFalse();
		assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("the wait").isGreaterThanOrEqualTo(SHORT_WAIT);
	}

	@Test
	void takeGivesAPlaceToAnotherUserAndToTheSameIdInAnotherTenantWhenTheUserHasThePlace() {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS), SHORT_WAIT);
		assertThat(take(places, ANNA)).as("the first request").isTrue();

		assertThat(take(places, BEN)).as("the request of another user").isTrue();
		assertThat(take(places, new User(new TenantId("tenant-a"), "anna"))).as("the request in another tenant")
			.isTrue();
	}

	@Test
	void takeGivesThePlaceWhenTheFirstRequestGivesItBackWithinTheWait() throws Exception {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS), LONG_WAIT);
		assertThat(take(places, ANNA)).as("the first request").isTrue();

		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<Boolean> second = threads.submit(() -> take(places, ANNA));
			assertWaits(second);
			giveBack(places, ANNA);

			assertThat(second.get(LONG_WAIT.toMillis(), TimeUnit.MILLISECONDS)).as("the second request").isTrue();
		}
	}

	/** A request that waits holds a thread of the server, so 1 user must not have any number of them. */
	@Test
	void takeGivesFalseAtOnceOnlyWhenTheGivenNumberOfRequestsOfTheUserWait() throws Exception {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS), LONG_WAIT);
		assertThat(take(places, ANNA)).as("the first request").isTrue();

		List<FutureTask<Boolean>> waiting = new ArrayList<>();
		List<Thread> line = new ArrayList<>();
		for (int number = 1; number <= WAITING_REQUESTS; number++) {
			FutureTask<Boolean> request = new FutureTask<>(() -> {
				boolean taken = take(places, ANNA);
				if (taken) {
					giveBack(places, ANNA);
				}
				return taken;
			});
			waiting.add(request);
			line.add(Thread.startVirtualThread(request));
		}
		// Before this state, the request of the test could take a place in the line.
		await().atMost(LONG_WAIT)
			.until(() -> line.stream().allMatch(thread -> thread.getState() == Thread.State.TIMED_WAITING));
		for (Future<Boolean> request : waiting) {
			assertWaits(request);
		}

		long begin = System.nanoTime();
		assertThat(take(places, ANNA)).as("1 more request that would wait").isFalse();
		assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("its wait").isLessThan(Duration.ofSeconds(2));

		giveBack(places, ANNA);
		for (Future<Boolean> request : waiting) {
			assertThat(request.get(LONG_WAIT.toMillis(), TimeUnit.MILLISECONDS)).as("a request that waited").isTrue();
		}
		assertThat(places.isEmpty()).as("the places keep nothing").isTrue();
	}

	@Test
	void takeGivesFalseAndKeepsTheInterruptWhenTheThreadIsInterruptedDuringTheWait() {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS), LONG_WAIT);
		assertThat(take(places, ANNA)).as("the first request").isTrue();

		Thread.currentThread().interrupt();
		boolean second;
		try {
			second = take(places, ANNA);
		}
		finally {
			assertThat(Thread.interrupted()).as("the interrupt of the thread").isTrue();
		}

		assertThat(second).as("the second request").isFalse();
	}

	@Test
	void placesAreEmptyOnlyWhenEachRequestGaveItsPlaceBackAndNoRequestWaits() {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS), SHORT_WAIT);
		assertThat(take(places, ANNA)).as("the first request").isTrue();
		assertThat(take(places, ANNA)).as("a refused request").isFalse();

		assertThat(places.isEmpty()).as("empty during the first request").isFalse();
		giveBack(places, ANNA);

		assertThat(places.isEmpty()).as("empty after the first request").isTrue();
	}

	@Test
	void takeGivesEachPlaceOfTheUserAndThenFalseWhenAUserHasMoreThanOnePlace() {
		UserPlaces places = new UserPlaces(new LineLimits(2, WAITING_REQUESTS, 10), SHORT_WAIT);

		assertThat(take(places, ANNA)).as("the first request").isTrue();
		assertThat(take(places, ANNA)).as("the second request").isTrue();
		assertThat(take(places, ANNA)).as("the third request").isFalse();

		giveBack(places, ANNA);
		assertThat(take(places, ANNA)).as("the request after the end of another one").isTrue();
	}

	/** Also a user with a place for each of its requests can have only the given number of waiting requests. */
	@Test
	void takeGivesFalseAtOnceWhenEachPlaceIsTakenAndNoRequestCanWait() {
		UserPlaces places = new UserPlaces(new LineLimits(2, 0, 10), LONG_WAIT);
		assertThat(take(places, ANNA)).as("the first request").isTrue();
		assertThat(take(places, ANNA)).as("the second request").isTrue();

		long begin = System.nanoTime();
		assertThat(take(places, ANNA)).as("the third request").isFalse();

		assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("its wait").isLessThan(Duration.ofSeconds(2));
	}

	@Test
	void takeGivesFalseAtOnceToAnotherUserWhenAllUsersTogetherHaveEachPlace() {
		UserPlaces places = new UserPlaces(new LineLimits(1, WAITING_REQUESTS, 1), LONG_WAIT);
		assertThat(take(places, ANNA)).as("the first request").isTrue();

		long begin = System.nanoTime();
		assertThat(take(places, BEN)).as("the request of another user").isFalse();
		assertThat(take(places, BEN)).as("the next request of the other user").isFalse();
		assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("their wait").isLessThan(Duration.ofSeconds(2));

		giveBack(places, ANNA);
		assertThat(take(places, BEN)).as("the request of the other user after the end of the first one").isTrue();
		giveBack(places, BEN);
		assertThat(places.isEmpty()).as("the places keep nothing").isTrue();
	}

	@Test
	void takeGivesAPlaceToAnotherUserWhenOnlyAWaitingRequestIsAboveTheLimitOfAllUsers() throws Exception {
		UserPlaces places = new UserPlaces(new LineLimits(1, WAITING_REQUESTS, 2), LONG_WAIT);
		assertThat(take(places, ANNA)).as("the first request").isTrue();

		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<Boolean> waiting = threads.submit(() -> take(places, ANNA));
			assertWaits(waiting);

			assertThat(take(places, BEN)).as("the request of another user").isTrue();

			giveBack(places, ANNA);
			assertThat(waiting.get(LONG_WAIT.toMillis(), TimeUnit.MILLISECONDS)).as("the request that waited").isTrue();
		}
	}

	/** The wait of the application. */
	@Test
	void takeGivesFalseAfter5SecondsWhenTheUserHasThePlaceOfTheApplication() {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS));
		assertThat(take(places, ANNA)).as("the first request").isTrue();

		long begin = System.nanoTime();
		assertThat(take(places, ANNA)).as("the second request").isFalse();

		assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("the wait")
			.isBetween(Duration.ofSeconds(5), Duration.ofSeconds(8));
	}

	private static void assertWaits(Future<Boolean> request) {
		assertThatThrownBy(() -> request.get(WAITING.toMillis(), TimeUnit.MILLISECONDS))
			.as("the result of the request while the place is taken")
			.isInstanceOf(TimeoutException.class);
	}

	private static boolean take(UserPlaces places, User user) {
		return places.take(user.tenant(), user.id());
	}

	private static void giveBack(UserPlaces places, User user) {
		places.giveBack(user.tenant(), user.id());
	}

	private record User(TenantId tenant, String id) {

	}

}
