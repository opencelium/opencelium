package io.opencelium.core.variables.store;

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
import io.opencelium.core.auth.UserPrincipal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The places for the lists of the global variables. Each OpenCelium user has 1 place, and 4 more requests of the user can
 * wait for it. The places keep nothing for a user without a request.
 */
@Timeout(30)
class ListPlacesTest {

	/** A short wait for the place, so that a busy list ends fast. */
	private static final Duration SHORT_WAIT = Duration.ofMillis(200);

	/** The time in which a request that waits for the place must not end. */
	private static final Duration WAITING = Duration.ofMillis(300);

	/** Far longer than each correct wait of a test. */
	private static final Duration LONG_WAIT = Duration.ofSeconds(10);

	private static final UserPrincipal ANNA = user("anna", TenantId.SELF_HOST);

	private static final UserPrincipal BEN = user("ben", TenantId.SELF_HOST);

	@Test
	void takeGivesFalseAfterTheWaitWhenTheUserHasThePlace() {
		ListPlaces places = new ListPlaces(SHORT_WAIT);
		assertThat(places.take(ANNA)).as("the first list").isTrue();

		long begin = System.nanoTime();
		boolean second = places.take(ANNA);

		assertThat(second).as("the second list").isFalse();
		assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("the wait").isGreaterThanOrEqualTo(SHORT_WAIT);
	}

	@Test
	void takeGivesAPlaceToAnotherUserAndToTheSameIdInAnotherTenantWhenTheUserHasThePlace() {
		ListPlaces places = new ListPlaces(SHORT_WAIT);
		assertThat(places.take(ANNA)).as("the first list").isTrue();

		assertThat(places.take(BEN)).as("the list of another user").isTrue();
		assertThat(places.take(user("anna", new TenantId("tenant-a")))).as("the list in another tenant").isTrue();
	}

	@Test
	void takeGivesThePlaceWhenTheFirstListGivesItBackWithinTheWait() throws Exception {
		ListPlaces places = new ListPlaces(LONG_WAIT);
		assertThat(places.take(ANNA)).as("the first list").isTrue();

		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<Boolean> second = threads.submit(() -> places.take(ANNA));
			assertWaits(second);
			places.giveBack(ANNA);

			assertThat(second.get(LONG_WAIT.toMillis(), TimeUnit.MILLISECONDS)).as("the second list").isTrue();
		}
	}

	/** A request that waits holds a thread of the server, so 1 user must not have any number of them. */
	@Test
	void takeGivesFalseAtOnceOnlyWhen4RequestsOfTheUserWait() throws Exception {
		ListPlaces places = new ListPlaces(LONG_WAIT);
		assertThat(places.take(ANNA)).as("the first list").isTrue();

		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<Boolean>> waiting = new ArrayList<>();
			for (int number = 1; number <= 4; number++) {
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
			assertThat(places.take(ANNA)).as("the fifth request that would wait").isFalse();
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
		ListPlaces places = new ListPlaces(LONG_WAIT);
		assertThat(places.take(ANNA)).as("the first list").isTrue();

		Thread.currentThread().interrupt();
		boolean second;
		try {
			second = places.take(ANNA);
		}
		finally {
			assertThat(Thread.interrupted()).as("the interrupt of the thread").isTrue();
		}

		assertThat(second).as("the second list").isFalse();
	}

	@Test
	void placesAreEmptyOnlyWhenEachListGaveItsPlaceBackAndNoRequestWaits() {
		ListPlaces places = new ListPlaces(SHORT_WAIT);
		assertThat(places.take(ANNA)).as("the first list").isTrue();
		assertThat(places.take(ANNA)).as("a busy list").isFalse();

		assertThat(places.isEmpty()).as("empty during the first list").isFalse();
		places.giveBack(ANNA);

		assertThat(places.isEmpty()).as("empty after the first list").isTrue();
	}

	/** The wait of the application. */
	@Test
	void takeGivesFalseAfter5SecondsWhenTheUserHasThePlaceOfTheApplication() {
		ListPlaces places = new ListPlaces();
		assertThat(places.take(ANNA)).as("the first list").isTrue();

		long begin = System.nanoTime();
		assertThat(places.take(ANNA)).as("the second list").isFalse();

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
