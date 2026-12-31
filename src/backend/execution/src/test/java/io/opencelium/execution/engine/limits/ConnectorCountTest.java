package io.opencelium.execution.engine.limits;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.connector.ConnectorLimits;
import io.opencelium.common.connector.ConnectorLimits.Pace;
import io.opencelium.execution.request.RetryAfter;
import io.opencelium.execution.request.TooManyRequests;
import io.opencelium.execution.testsupport.fake.MovedClock;

import static io.opencelium.execution.testsupport.assertion.MemoryAssertions.assertKeepsLessThan;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class ConnectorCountTest {

	private static final Optional<Duration> ITS_TURN = Optional.of(Duration.ZERO);

	private static final Optional<Duration> AFTER_ANOTHER_REQUEST = Optional.empty();

	/// The time of `System.nanoTime` can start at each number, also directly before its overflow.
	private final AtomicLong now = new AtomicLong(Long.MAX_VALUE - Duration.ofSeconds(5).toNanos());

	/// Only for a date in `Retry-After`.
	private final MovedClock clock = new MovedClock(Instant.parse("2030-01-02T02:00:00Z"));

	@Test
	void takeTheTurnGives5OpenRequestsOrLessWhenTheLimitIs5() {
		ConnectorCount count = new ConnectorCount(now::get, clock);
		List<CountedRequest> open = new ArrayList<>();
		for (int number = 0; number < 5; number++) {
			open.add(sent(count, parallel(5)));
		}
		CountedRequest sixth = count.nextRequest(parallel(5));

		assertEquals(AFTER_ANOTHER_REQUEST, sixth.takeTheTurn(), "during 5 open requests");
		open.getLast().ended(null);
		assertEquals(ITS_TURN, sixth.takeTheTurn(), "after the end of 1 of them");
	}

	/// A node has its turn before it calculates its values, thus before it sends something.
	@Test
	void takeTheTurnKeepsThePlaceOfATurnWithoutARequestWhenTheLimitIs1() {
		ConnectorCount count = new ConnectorCount(now::get, clock);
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
		ConnectorCount count = new ConnectorCount(now::get, clock);
		sent(count, pace(2, 10)).ended(null);
		pass(Duration.ofSeconds(3));
		sent(count, pace(2, 10)).ended(null);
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
		ConnectorCount count = new ConnectorCount(now::get, clock);
		CountedRequest first = count.nextRequest(pace(1, 10));
		assertEquals(ITS_TURN, first.takeTheTurn());
		pass(Duration.ofSeconds(7));
		first.wentOut();
		pass(Duration.ofSeconds(1));
		first.ended(null);

		assertEquals(Optional.of(Duration.ofSeconds(9)), count.nextRequest(pace(1, 10)).takeTheTurn());
	}

	/// The first request can go out at each moment, and then the 2 requests would be in 1 period.
	@Test
	void takeTheTurnGivesNoTurnAfterAPeriodWhenATurnWithoutARequestHasTheOnlyPlaceOfThePace() {
		ConnectorCount count = new ConnectorCount(now::get, clock);
		CountedRequest first = count.nextRequest(pace(1, 10));
		assertEquals(ITS_TURN, first.takeTheTurn());
		CountedRequest second = count.nextRequest(pace(1, 10));
		pass(Duration.ofSeconds(30));

		assertNotEquals(ITS_TURN, second.takeTheTurn());
	}

	@Test
	void takeTheTurnGivesThePlaceOfThePaceAtOnceWhenNoRequestFollowedATurn() {
		ConnectorCount count = new ConnectorCount(now::get, clock);
		CountedRequest first = count.nextRequest(pace(1, 10));
		assertEquals(ITS_TURN, first.takeTheTurn());

		first.giveBack();

		assertEquals(ITS_TURN, count.nextRequest(pace(1, 10)).takeTheTurn());
	}

	@Test
	void takeTheTurnGivesTheTurnsInTheSequenceOfTheWaitsWhen2RequestsWait() {
		ConnectorCount count = new ConnectorCount(now::get, clock);
		CountedRequest open = sent(count, parallel(1));
		CountedRequest second = count.nextRequest(parallel(1));
		CountedRequest third = count.nextRequest(parallel(1));
		assertEquals(AFTER_ANOTHER_REQUEST, second.takeTheTurn(), "the start of its wait");
		assertEquals(AFTER_ANOTHER_REQUEST, third.takeTheTurn(), "the start of its wait");

		open.ended(null);

		assertNotEquals(ITS_TURN, third.takeTheTurn(), "the later one asks first");
		assertEquals(ITS_TURN, second.takeTheTurn());
		second.wentOut();
		second.ended(null);
		assertEquals(ITS_TURN, third.takeTheTurn(), "after the end of the earlier one");
	}

	/// The stop of a run ends its wait.
	@Test
	void takeTheTurnLetsARunWithoutLimitsWaitUntilTheRequestBeforeItLeavesTheSequence() {
		ConnectorCount count = new ConnectorCount(now::get, clock);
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
		ConnectorCount count = new ConnectorCount(now::get, clock);
		count.nextRequest(parallel(1));

		assertEquals(ITS_TURN, count.nextRequest(parallel(1)).takeTheTurn());
	}

	@Test
	void takeTheTurnCountsTheRequestsOfAnEarlierRunWithoutLimitsWhenTheNextRunHasThem() {
		ConnectorCount count = new ConnectorCount(now::get, clock);
		CountedRequest withoutLimits = sent(count, null);
		pass(Duration.ofSeconds(4));
		CountedRequest next = count.nextRequest(new ConnectorLimits(1, new Pace(1, 10)));

		assertEquals(AFTER_ANOTHER_REQUEST, next.takeTheTurn(), "during the open request");
		withoutLimits.ended(null);
		assertEquals(Optional.of(Duration.ofSeconds(6)), next.takeTheTurn(), "in the period of this request");
	}

	/// The largest pace: a count that forgets a time too early lets the next request out.
	@Test
	void takeTheTurnGivesNoTurnWhen10000RequestsWentOutInThePeriodOf1Hour() {
		ConnectorCount count = new ConnectorCount(now::get, clock);
		sendEach(count, 10_000);
		pass(Duration.ofMinutes(59));

		assertEquals(Optional.of(Duration.ofMinutes(1)), count.nextRequest(pace(10_000, 3_600)).takeTheTurn());
	}

	/// A time has 8 bytes, so the times of all requests would need 8 MB.
	@Test
	void wentOutKeepsOnlyTheLastTimesWhen1000000RequestsWentOutInAShortTime() {
		assertKeepsLessThan(2L * MB, () -> {
			ConnectorCount count = new ConnectorCount(now::get, clock);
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
		ConnectorCount count = new ConnectorCount(now::get, clock);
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
				open.remove(random.nextInt(open.size())).ended(null);
			}
			assertTrue(now.get() - start < Duration.ofMinutes(5).toNanos(), () -> "only " + times.size() + " requests");
		}

		for (int first = 0; first + 10 < times.size(); first++) {
			Duration tenLater = times.get(first + 10).minus(times.get(first));
			assertTrue(tenLater.compareTo(Duration.ofSeconds(1)) >= 0,
					"11 requests in " + tenLater + " from " + times.get(first));
		}
	}

	@Test
	void takeTheTurnGivesNoTurnFor3SecondsWhenARequestIsRefusedWithARetryAfterOf3Seconds() {
		ConnectorCount count = new ConnectorCount(now::get, clock);
		sent(count, null).ended(refusal("3"));
		CountedRequest next = count.nextRequest(null);

		assertEquals(Optional.of(Duration.ofSeconds(3)), next.takeTheTurn(), "directly after the refusal");
		pass(Duration.ofSeconds(3).minusNanos(1));
		assertNotEquals(ITS_TURN, next.takeTheTurn(), "directly before the end of the wait");
		pass(Duration.ofNanos(1));
		assertEquals(ITS_TURN, next.takeTheTurn(), "at the end of the wait");
	}

	/// The time in the header is never longer than 1 hour for the connector, and an end in the past is no time to wait.
	@ParameterizedTest(name = "Retry-After: {0}, {1}")
	@MethodSource("waitsAfterARefusal")
	void takeTheTurnGivesTheTimeOfTheHeaderAndElseThePeriodAndElse60SecondsWhenARequestIsRefused(
			@Nullable String retryAfter, @Nullable ConnectorLimits limits, long seconds) {
		ConnectorCount count = new ConnectorCount(now::get, clock);

		sent(count, limits).ended(refusal(retryAfter));

		assertEquals(Optional.of(Duration.ofSeconds(seconds)), count.nextRequest(limits).takeTheTurn());
	}

	static Stream<Arguments> waitsAfterARefusal() {
		ConnectorLimits withAPace = pace(100, 10);
		return Stream.of(arguments("3", withAPace, 3), arguments("20", withAPace, 20),
				arguments("Wed, 02 Jan 2030 02:00:20 GMT", withAPace, 20),
				arguments("3600", null, 3_600), arguments("3601", null, 3_600),
				arguments("99999999999999999999", withAPace, 3_600),
				arguments("Wed, 02 Jan 2030 03:00:01 GMT", null, 3_600),
				arguments(null, withAPace, 10), arguments("0", withAPace, 10),
				arguments("Wed, 02 Jan 2030 01:59:59 GMT", withAPace, 10),
				arguments(null, null, 60), arguments("0", null, 60),
				arguments("Wed, 02 Jan 2030 01:59:59 GMT", null, 60), arguments(null, parallel(5), 60));
	}

	@Test
	void takeTheTurnGivesTheLaterEndOfThe2WaitsWhen2RequestsAreRefused() {
		ConnectorCount count = new ConnectorCount(now::get, clock);
		CountedRequest first = sent(count, null);
		CountedRequest second = sent(count, null);
		CountedRequest third = sent(count, null);
		CountedRequest next = count.nextRequest(null);

		first.ended(refusal("30"));
		pass(Duration.ofSeconds(1));
		second.ended(refusal("5"));
		assertEquals(Optional.of(Duration.ofSeconds(29)), next.takeTheTurn(), "after a refusal with an earlier end");
		third.ended(refusal("40"));
		assertEquals(Optional.of(Duration.ofSeconds(40)), next.takeTheTurn(), "after a refusal with a later end");
	}

	@Test
	void takeTheTurnKeepsTheEndOfTheWaitWhenAnOpenRequestEndsWithoutARefusal() {
		ConnectorCount count = new ConnectorCount(now::get, clock);
		CountedRequest refused = sent(count, null);
		CountedRequest open = sent(count, null);

		refused.ended(refusal("3"));
		pass(Duration.ofSeconds(1));
		open.ended(null);

		assertEquals(Optional.of(Duration.ofSeconds(2)), count.nextRequest(null).takeTheTurn());
	}

	@Test
	void takeTheTurnGivesTheTimeOfThePaceWhenItEndsLaterThanTheWaitAfterARefusal() {
		ConnectorCount count = new ConnectorCount(now::get, clock);

		sent(count, pace(1, 10)).ended(refusal("3"));

		assertEquals(Optional.of(Duration.ofSeconds(10)), count.nextRequest(pace(1, 10)).takeTheTurn());
	}

	/// The node calculates its values when the other request is refused.
	@Test
	void takeTheTurnGivesTheTimeOfTheWaitAlsoToARequestWithATurnWhenAnotherRequestIsRefused() {
		ConnectorCount count = new ConnectorCount(now::get, clock);
		CountedRequest refused = sent(count, null);
		CountedRequest withATurn = count.nextRequest(null);
		assertEquals(ITS_TURN, withATurn.takeTheTurn(), "before the refusal");

		refused.ended(refusal("3"));

		assertEquals(Optional.of(Duration.ofSeconds(3)), withATurn.takeTheTurn(), "after the refusal");
		pass(Duration.ofSeconds(3));
		assertEquals(ITS_TURN, withATurn.takeTheTurn(), "at the end of the wait");
	}

	@Test
	void takeTheTurnGivesTheTurnsInTheSequenceOfTheWaitsWhenTheWaitAfterARefusalEnds() {
		ConnectorCount count = new ConnectorCount(now::get, clock);
		CountedRequest refused = sent(count, parallel(1));
		CountedRequest second = count.nextRequest(parallel(1));
		CountedRequest third = count.nextRequest(parallel(1));
		assertEquals(AFTER_ANOTHER_REQUEST, second.takeTheTurn(), "the start of its wait");
		assertEquals(AFTER_ANOTHER_REQUEST, third.takeTheTurn(), "the start of its wait");

		refused.ended(refusal("3"));
		pass(Duration.ofSeconds(3));

		assertNotEquals(ITS_TURN, third.takeTheTurn(), "the later one asks first");
		assertEquals(ITS_TURN, second.takeTheTurn());
	}

	private void pass(Duration time) {
		now.addAndGet(time.toNanos());
		clock.moveTo(clock.instant().plus(time));
	}

	private static TooManyRequests refusal(@Nullable String retryAfter) {
		return new TooManyRequests(retryAfter == null ? null : RetryAfter.of(retryAfter).orElseThrow());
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
			request.ended(null);
		}
	}

	private static ConnectorLimits parallel(int maxParallelRequests) {
		return new ConnectorLimits(maxParallelRequests, null);
	}

	private static ConnectorLimits pace(int requests, int seconds) {
		return new ConnectorLimits(null, new Pace(requests, seconds));
	}

}
