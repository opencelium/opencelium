package io.opencelium.execution.engine.limits;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.connector.ConnectorLimits.Pace;

import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertKeepsLessThan;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectorCountTest {

	private static final Optional<Duration> ITS_TURN = Optional.of(Duration.ZERO);

	private static final Optional<Duration> AFTER_ANOTHER_REQUEST = Optional.empty();

	/// The time of `System.nanoTime` can start at each number, also directly before its overflow.
	private final AtomicLong now = new AtomicLong(Long.MAX_VALUE - Duration.ofSeconds(5).toNanos());

	@Test
	void takeTheTurnGives5OpenRequestsOrLessWhenTheLimitIs5() {
		ConnectorCount count = new ConnectorCount(now::get);
		List<CountedRequest> open = new ArrayList<>();
		for (int number = 0; number < 5; number++) {
			open.add(sent(count, parallel(5)));
		}
		CountedRequest sixth = count.nextRequest(parallel(5));

		assertEquals(AFTER_ANOTHER_REQUEST, sixth.takeTheTurn(), "during 5 open requests");
		open.getLast().ended();
		assertEquals(ITS_TURN, sixth.takeTheTurn(), "after the end of 1 of them");
	}

	/// A node has its turn before it calculates its values, thus before it sends something.
	@Test
	void takeTheTurnKeepsThePlaceOfATurnWithoutARequestWhenTheLimitIs1() {
		ConnectorCount count = new ConnectorCount(now::get);
		CountedRequest first = count.nextRequest(parallel(1));
		assertEquals(ITS_TURN, first.takeTheTurn());
		CountedRequest second = count.nextRequest(parallel(1));

		assertEquals(AFTER_ANOTHER_REQUEST, second.takeTheTurn(), "during the turn of the first one");
		first.giveBack();
		assertEquals(ITS_TURN, second.takeTheTurn(), "after the first one gave its turn back");
	}

	/// The requests go out at 0 and at 3 seconds, so the third one can go out at 10 seconds.
	@Test
	void takeTheTurnGivesTheTimeUntilTheEndOfThePeriodWhenThePaceIsReached() {
		ConnectorCount count = new ConnectorCount(now::get);
		sent(count, pace(2, 10)).ended();
		pass(Duration.ofSeconds(3));
		sent(count, pace(2, 10)).ended();
		pass(Duration.ofSeconds(1));
		CountedRequest third = count.nextRequest(pace(2, 10));

		assertEquals(Optional.of(Duration.ofSeconds(6)), third.takeTheTurn(), "at 4 seconds");
		pass(Duration.ofSeconds(6).minusNanos(1));
		assertNotEquals(ITS_TURN, third.takeTheTurn(), "directly before 10 seconds");
		pass(Duration.ofNanos(1));
		assertEquals(ITS_TURN, third.takeTheTurn(), "at 10 seconds");
	}

	@Test
	void takeTheTurnMeasuresThePeriodFromTheGoingOutWhenTheTurnCameEarlier() {
		ConnectorCount count = new ConnectorCount(now::get);
		CountedRequest first = count.nextRequest(pace(1, 10));
		assertEquals(ITS_TURN, first.takeTheTurn());
		pass(Duration.ofSeconds(7));
		first.wentOut();
		pass(Duration.ofSeconds(1));
		first.ended();

		assertEquals(Optional.of(Duration.ofSeconds(9)), count.nextRequest(pace(1, 10)).takeTheTurn());
	}

	/// The first request can go out at each moment, and then the 2 requests would be in 1 period.
	@Test
	void takeTheTurnGivesNoTurnAfterAPeriodWhenATurnWithoutARequestHasTheOnlyPlaceOfThePace() {
		ConnectorCount count = new ConnectorCount(now::get);
		CountedRequest first = count.nextRequest(pace(1, 10));
		assertEquals(ITS_TURN, first.takeTheTurn());
		CountedRequest second = count.nextRequest(pace(1, 10));
		pass(Duration.ofSeconds(30));

		assertNotEquals(ITS_TURN, second.takeTheTurn());
	}

	@Test
	void takeTheTurnGivesThePlaceOfThePaceAtOnceWhenNoRequestFollowedATurn() {
		ConnectorCount count = new ConnectorCount(now::get);
		CountedRequest first = count.nextRequest(pace(1, 10));
		assertEquals(ITS_TURN, first.takeTheTurn());

		first.giveBack();

		assertEquals(ITS_TURN, count.nextRequest(pace(1, 10)).takeTheTurn());
	}

	@Test
	void takeTheTurnGivesTheTurnsInTheSequenceOfTheWaitsWhen2RequestsWait() {
		ConnectorCount count = new ConnectorCount(now::get);
		CountedRequest open = sent(count, parallel(1));
		CountedRequest second = count.nextRequest(parallel(1));
		CountedRequest third = count.nextRequest(parallel(1));
		assertEquals(AFTER_ANOTHER_REQUEST, second.takeTheTurn(), "the start of its wait");
		assertEquals(AFTER_ANOTHER_REQUEST, third.takeTheTurn(), "the start of its wait");

		open.ended();

		assertNotEquals(ITS_TURN, third.takeTheTurn(), "the later one asks first");
		assertEquals(ITS_TURN, second.takeTheTurn());
		second.wentOut();
		second.ended();
		assertEquals(ITS_TURN, third.takeTheTurn(), "after the end of the earlier one");
	}

	/// The stop of a run ends its wait.
	@Test
	void takeTheTurnLetsARunWithoutLimitsWaitUntilTheRequestBeforeItLeavesTheSequence() {
		ConnectorCount count = new ConnectorCount(now::get);
		sent(count, null);
		CountedRequest ofARunWithLimits = count.nextRequest(parallel(1));
		assertEquals(AFTER_ANOTHER_REQUEST, ofARunWithLimits.takeTheTurn(), "during the open request");
		CountedRequest withoutLimits = count.nextRequest(null);

		assertNotEquals(ITS_TURN, withoutLimits.takeTheTurn(), "during the wait of the request before it");
		ofARunWithLimits.giveBack();
		assertEquals(ITS_TURN, withoutLimits.takeTheTurn(), "after the request before it left");
	}

	/// A full memory can end a node before it asks for the turn of its request.
	@Test
	void takeTheTurnGivesTheTurnWhenAnEarlierRequestNeverAskedForIt() {
		ConnectorCount count = new ConnectorCount(now::get);
		count.nextRequest(parallel(1));

		assertEquals(ITS_TURN, count.nextRequest(parallel(1)).takeTheTurn());
	}

	@Test
	void takeTheTurnCountsTheRequestsOfAnEarlierRunWithoutLimitsWhenTheNextRunHasThem() {
		ConnectorCount count = new ConnectorCount(now::get);
		CountedRequest withoutLimits = sent(count, null);
		pass(Duration.ofSeconds(4));
		CountedRequest next = count.nextRequest(new ConnectorLimits(1, new Pace(1, 10)));

		assertEquals(AFTER_ANOTHER_REQUEST, next.takeTheTurn(), "during the open request");
		withoutLimits.ended();
		assertEquals(Optional.of(Duration.ofSeconds(6)), next.takeTheTurn(), "in the period of this request");
	}

	/// The largest pace: a count that forgets a time too early lets the next request out.
	@Test
	void takeTheTurnGivesNoTurnWhen10000RequestsWentOutInThePeriodOf1Hour() {
		ConnectorCount count = new ConnectorCount(now::get);
		sendEach(count, 10_000);
		pass(Duration.ofMinutes(59));

		assertEquals(Optional.of(Duration.ofMinutes(1)), count.nextRequest(pace(10_000, 3_600)).takeTheTurn());
	}

	/// A time has 8 bytes, so the times of all requests would need 8 MB.
	@Test
	void wentOutKeepsOnlyTheLastTimesWhen1000000RequestsWentOutInAShortTime() {
		assertKeepsLessThan(2L * MB, () -> {
			ConnectorCount count = new ConnectorCount(now::get);
			sendEach(count, 1_000_000);
			return count;
		});
	}

	/// The requests start to wait, go out and end at random times. A period can start at each moment, and the first request
	/// of a period is the worst case.
	@ParameterizedTest(name = "the random times {0}")
	@ValueSource(longs = { 1, 2, 3, 4, 5, 6, 7, 8 })
	void takeTheTurnGivesNoPeriodMoreThan10RequestsWhenTheTimesAreRandom(long seed) {
		ConnectorLimits limits = new ConnectorLimits(5, new Pace(10, 1));
		Random random = new Random(seed);
		long start = now.get();
		ConnectorCount count = new ConnectorCount(now::get);
		List<CountedRequest> waiting = new ArrayList<>();
		List<CountedRequest> withATurn = new ArrayList<>();
		List<CountedRequest> open = new ArrayList<>();
		List<Duration> times = new ArrayList<>();

		while (times.size() < 300) {
			pass(Duration.ofMillis(random.nextInt(40)));
			if (waiting.size() < 20) {
				waiting.add(count.nextRequest(limits));
			}
			if (ITS_TURN.equals(waiting.getFirst().takeTheTurn())) {
				withATurn.add(waiting.removeFirst());
			}
			if (!withATurn.isEmpty() && random.nextInt(3) > 0) {
				CountedRequest request = withATurn.removeFirst();
				request.wentOut();
				open.add(request);
				times.add(Duration.ofNanos(now.get() - start));
			}
			assertTrue(open.size() + withATurn.size() <= 5, "5 turns or less at the same time");
			if (!open.isEmpty() && random.nextBoolean()) {
				open.remove(random.nextInt(open.size())).ended();
			}
			assertTrue(now.get() - start < Duration.ofMinutes(5).toNanos(), () -> "only " + times.size() + " requests");
		}

		for (int first = 0; first + 10 < times.size(); first++) {
			Duration tenLater = times.get(first + 10).minus(times.get(first));
			assertTrue(tenLater.compareTo(Duration.ofSeconds(1)) >= 0,
					"11 requests in " + tenLater + " from " + times.get(first));
		}
	}

	private void pass(Duration time) {
		now.addAndGet(time.toNanos());
	}

	private static CountedRequest sent(ConnectorCount count, @Nullable ConnectorLimits limits) {
		CountedRequest request = count.nextRequest(limits);
		assertEquals(ITS_TURN, request.takeTheTurn());
		request.wentOut();
		return request;
	}

	private static void sendEach(ConnectorCount count, int number) {
		for (int i = 0; i < number; i++) {
			CountedRequest request = count.nextRequest(null);
			request.takeTheTurn();
			request.wentOut();
			request.ended();
		}
	}

	private static ConnectorLimits parallel(int maxParallelRequests) {
		return new ConnectorLimits(maxParallelRequests, null);
	}

	private static ConnectorLimits pace(int requests, int seconds) {
		return new ConnectorLimits(null, new Pace(requests, seconds));
	}

}
