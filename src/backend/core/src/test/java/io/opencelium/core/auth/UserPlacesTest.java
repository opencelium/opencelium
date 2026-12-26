package io.opencelium.core.auth;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import io.opencelium.common.tenant.TenantId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

	private static final UserPrincipal ANNA = user("anna", TenantId.SELF_HOST);

	private static final UserPrincipal BEN = user("ben", TenantId.SELF_HOST);

	@Test
	void takeGivesFalseAfterTheWaitWhenTheUserHasThePlace() {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS), SHORT_WAIT);
		assertThat(places.take(ANNA)).as("the first request").isTrue();

		long begin = System.nanoTime();
		boolean second = places.take(ANNA);

		assertThat(second).as("the second request").isFalse();
		assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("the wait").isGreaterThanOrEqualTo(SHORT_WAIT);
	}

	@Test
	void takeGivesAPlaceToAnotherUserAndToTheSameIdInAnotherTenantWhenTheUserHasThePlace() {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS), SHORT_WAIT);
		assertThat(places.take(ANNA)).as("the first request").isTrue();

		assertThat(places.take(BEN)).as("the request of another user").isTrue();
		assertThat(places.take(user("anna", new TenantId("tenant-a")))).as("the request in another tenant").isTrue();
	}

	@Test
	void takeGivesThePlaceWhenTheFirstRequestGivesItBackWithinTheWait() throws Exception {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS), LONG_WAIT);
		assertThat(places.take(ANNA)).as("the first request").isTrue();

		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<Boolean> second = threads.submit(() -> places.take(ANNA));
			assertWaits(second);
			places.giveBack(ANNA);

			assertThat(second.get(LONG_WAIT.toMillis(), TimeUnit.MILLISECONDS)).as("the second request").isTrue();
		}
	}

	/** A request that waits holds a thread of the server, so 1 user must not have any number of them. */
	@Test
	void takeGivesFalseAtOnceOnlyWhenTheGivenNumberOfRequestsOfTheUserWait() throws Exception {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS), LONG_WAIT);
		assertThat(places.take(ANNA)).as("the first request").isTrue();

		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<Boolean>> waiting = new ArrayList<>();
			for (int number = 1; number <= WAITING_REQUESTS; number++) {
				waiting.add(threads.submit(() -> {
					boolean taken = places.take(ANNA);
					if (taken) {
						places.giveBack(ANNA);
					}
					return taken;
				}));
			}
			for (Future<Boolean> request : waiting) {
				assertWaits(request);
			}

			long begin = System.nanoTime();
			assertThat(places.take(ANNA)).as("1 more request that would wait").isFalse();
			assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("its wait").isLessThan(Duration.ofSeconds(2));

			places.giveBack(ANNA);
			for (Future<Boolean> request : waiting) {
				assertThat(request.get(LONG_WAIT.toMillis(), TimeUnit.MILLISECONDS)).as("a request that waited").isTrue();
			}
		}
		assertThat(places.isEmpty()).as("the places keep nothing").isTrue();
	}

	@Test
	void takeGivesFalseAndKeepsTheInterruptWhenTheThreadIsInterruptedDuringTheWait() {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS), LONG_WAIT);
		assertThat(places.take(ANNA)).as("the first request").isTrue();

		Thread.currentThread().interrupt();
		boolean second;
		try {
			second = places.take(ANNA);
		}
		finally {
			assertThat(Thread.interrupted()).as("the interrupt of the thread").isTrue();
		}

		assertThat(second).as("the second request").isFalse();
	}

	@Test
	void placesAreEmptyOnlyWhenEachRequestGaveItsPlaceBackAndNoRequestWaits() {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS), SHORT_WAIT);
		assertThat(places.take(ANNA)).as("the first request").isTrue();
		assertThat(places.take(ANNA)).as("a refused request").isFalse();

		assertThat(places.isEmpty()).as("empty during the first request").isFalse();
		places.giveBack(ANNA);

		assertThat(places.isEmpty()).as("empty after the first request").isTrue();
	}

	@Test
	void takeGivesEachPlaceOfTheUserAndThenFalseWhenAUserHasMoreThanOnePlace() {
		UserPlaces places = new UserPlaces(new LineLimits(2, WAITING_REQUESTS, 10), SHORT_WAIT);

		assertThat(places.take(ANNA)).as("the first request").isTrue();
		assertThat(places.take(ANNA)).as("the second request").isTrue();
		assertThat(places.take(ANNA)).as("the third request").isFalse();

		places.giveBack(ANNA);
		assertThat(places.take(ANNA)).as("the request after the end of another one").isTrue();
	}

	/** Also a user with a place for each of its requests can have only the given number of waiting requests. */
	@Test
	void takeGivesFalseAtOnceWhenEachPlaceIsTakenAndNoRequestCanWait() {
		UserPlaces places = new UserPlaces(new LineLimits(2, 0, 10), LONG_WAIT);
		assertThat(places.take(ANNA)).as("the first request").isTrue();
		assertThat(places.take(ANNA)).as("the second request").isTrue();

		long begin = System.nanoTime();
		assertThat(places.take(ANNA)).as("the third request").isFalse();

		assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("its wait").isLessThan(Duration.ofSeconds(2));
	}

	@Test
	void takeGivesFalseAtOnceToAnotherUserWhenAllUsersTogetherHaveEachPlace() {
		UserPlaces places = new UserPlaces(new LineLimits(1, WAITING_REQUESTS, 1), LONG_WAIT);
		assertThat(places.take(ANNA)).as("the first request").isTrue();

		long begin = System.nanoTime();
		assertThat(places.take(BEN)).as("the request of another user").isFalse();
		assertThat(places.take(BEN)).as("the next request of the other user").isFalse();
		assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("their wait").isLessThan(Duration.ofSeconds(2));

		places.giveBack(ANNA);
		assertThat(places.take(BEN)).as("the request of the other user after the end of the first one").isTrue();
		places.giveBack(BEN);
		assertThat(places.isEmpty()).as("the places keep nothing").isTrue();
	}

	@Test
	void takeGivesAPlaceToAnotherUserWhenOnlyAWaitingRequestIsAboveTheLimitOfAllUsers() throws Exception {
		UserPlaces places = new UserPlaces(new LineLimits(1, WAITING_REQUESTS, 2), LONG_WAIT);
		assertThat(places.take(ANNA)).as("the first request").isTrue();

		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<Boolean> waiting = threads.submit(() -> places.take(ANNA));
			assertWaits(waiting);

			assertThat(places.take(BEN)).as("the request of another user").isTrue();

			places.giveBack(ANNA);
			assertThat(waiting.get(LONG_WAIT.toMillis(), TimeUnit.MILLISECONDS)).as("the request that waited").isTrue();
		}
	}

	/** The wait of the application. */
	@Test
	void takeGivesFalseAfter5SecondsWhenTheUserHasThePlaceOfTheApplication() {
		UserPlaces places = new UserPlaces(LineLimits.oneRequestOfAUser(WAITING_REQUESTS));
		assertThat(places.take(ANNA)).as("the first request").isTrue();

		long begin = System.nanoTime();
		assertThat(places.take(ANNA)).as("the second request").isFalse();

		assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("the wait")
			.isBetween(Duration.ofSeconds(5), Duration.ofSeconds(8));
	}

	private static void assertWaits(Future<Boolean> request) {
		assertThatThrownBy(() -> request.get(WAITING.toMillis(), TimeUnit.MILLISECONDS))
			.as("the result of the request while the place is taken")
			.isInstanceOf(TimeoutException.class);
	}

	private static UserPrincipal user(String id, TenantId tenant) {
		return new UserPrincipal(id, tenant, "session-1", Set.of());
	}

}
