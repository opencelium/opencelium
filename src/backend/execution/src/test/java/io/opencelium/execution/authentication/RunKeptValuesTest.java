package io.opencelium.execution.authentication;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.common.connector.KeptValues.Keep;
import io.opencelium.execution.testsupport.fixture.RunningCall;
import io.opencelium.execution.testsupport.fixture.StopPoint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The executions of the nodes of 1 run share the kept values of a connector. A value is valid from the full response of
 * its authentication step to the end of its lifetime. A send that drops its values or throws an exception keeps nothing.
 * <p>
 * 1 send at a time goes out for the connector, and the next execution waits for it. It then gets the values that this
 * send kept. An execution that waits longer than its longest wait sends the authentication steps itself. An interrupt of
 * its thread ends the wait with an exception and without a send. Another connector and another run have their own object,
 * so they share no value and no wait.
 * <p>
 * An execution ends only the values that it used or kept itself. Thus 2 executions with the same refused value need only
 * 1 new value.
 * <p>
 * The test controls the clock and the order of the threads. The first send stops until the test lets it go on, and the
 * state of the second thread tells that it waits.
 */
@Timeout(30)
class RunKeptValuesTest {

	private static final Instant START = Instant.parse("2026-12-25T10:00:00Z");

	/** Longer than each test, so that only an execution with another longest wait stops to wait. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(60);

	private final AtomicReference<Instant> now = new AtomicReference<>(START);

	private final RunKeptValues connector = new RunKeptValues(now::get);

	private final String token = "Token-" + UUID.randomUUID();

	private final String newToken = "New-" + UUID.randomUUID();

	private final StopPoint firstSend = new StopPoint();

	@AfterEach
	void letTheFirstSendEnd() {
		firstSend.letItGoOn();
	}

	@Test
	void useGivesTheKeptValueToTheSendWhenAnotherExecutionKeptIt() {
		String result = anExecution().use(Set.of("token"), (valid, keep) -> {
			assertEquals(Map.of(), valid, "the valid values of the first send");
			keep.value("token", token, 3600);
			return "sent";
		});

		assertEquals("sent", result, "what the send gives back");
		assertEquals(Map.of("token", token), validValues("token"));
	}

	/** The response to the step comes 10 seconds after the start of the send, and the send ends 10 seconds later. */
	@Test
	void useGivesTheValueToTheEndOfItsLifetimeFromTheFullResponseWhenTheClockMovesDuringTheSend() {
		anExecution().use(Set.of("token"), (_, keep) -> {
			now.set(START.plusSeconds(10));
			keep.value("token", token, 60);
			now.set(START.plusSeconds(20));
			return "sent";
		});

		now.set(START.plusSeconds(69));
		assertEquals(Map.of("token", token), validValues("token"), "59 seconds after the response");
		now.set(START.plusSeconds(70));
		assertEquals(Map.of(), validValues("token"), "60 seconds after the response");
	}

	@Test
	void useGivesOnlyTheValuesOfTheNamedItemsWhenTheConnectorHasMoreKeptValues() {
		keep("token", token, 3600);
		keep("sessionId", "4711", 3600);

		assertEquals(Map.of("sessionId", "4711"), validValues("sessionId", "adminToken"));
	}

	@Test
	void useGivesTheNewValueAndTheOtherValidValueWhenASendReplacesAValueAfterItsLifetime() {
		keep("token", token, 60);
		keep("sessionId", "4711", 3600);
		now.set(START.plusSeconds(61));

		Map<String, String> afterTheLifetime = validValues("token", "sessionId");
		keep("token", newToken, 60);

		assertEquals(Map.of("sessionId", "4711"), afterTheLifetime);
		assertEquals(Map.of("token", newToken, "sessionId", "4711"), validValues("token", "sessionId"));
	}

	/** The send drops the value that it gave before and the one that it gives later, but not the value of another send. */
	@Test
	void useKeepsNoValueOfTheSendWhenTheSendDropsItsValues() {
		keep("sessionId", "4711", 3600);

		anExecution().use(Set.of("token", "adminToken"), (_, keep) -> {
			keep.value("token", token, 3600);
			keep.drop();
			keep.value("adminToken", newToken, 3600);
			return "sent";
		});

		assertEquals(Map.of("sessionId", "4711"), validValues("token", "adminToken", "sessionId"));
	}

	@Test
	void useGivesTheExceptionAndKeepsNoValueWhenTheSendThrows() {
		IllegalStateException failure = new IllegalStateException("The send failed.");

		IllegalStateException thrown = assertThrowsExactly(IllegalStateException.class,
				() -> anExecution().use(Set.of("token"), (_, keep) -> {
					keep.value("token", token, 3600);
					throw failure;
				}));

		assertSame(failure, thrown);
		assertEquals(Map.of(), validValues("token"));
	}

	/** The limit is for all step items of the connector, so many step items cannot fill the memory. */
	@ParameterizedTest(name = "a second value with {0} characters")
	@CsvSource({ "485760, true", "485761, false" })
	void useKeepsASecondValueOnlyWhenAllKeptValuesHave10485760CharactersOrLessTogether(int length, boolean kept) {
		keep("token", "a".repeat(10_000_000), 3600);
		keep("sessionId", "b".repeat(length), 3600);

		assertEquals(kept ? Set.of("token", "sessionId") : Set.of("token"),
				validValues("token", "sessionId").keySet());
	}

	@Test
	void useStartsTheSecondSendAfterTheFirstOneAndGivesItTheKeptValueWhen2ExecutionsNeedItAtTheSameTime()
			throws Exception {
		RunningCall<String> first = firstSendThatStops(keep -> keep.value("token", token, 3600));
		RecordedSend secondSend = new RecordedSend();

		RunningCall<String> second = RunningCall.start(() -> anExecution().use(Set.of("token"), secondSend))
			.untilItWaits();
		assertNull(secondSend.valid(), "the second send started before the end of the first one");
		firstSend.letItGoOn();

		assertEquals("first", first.result());
		assertEquals("recorded", second.result());
		assertEquals(Map.of("token", token), secondSend.valid());
	}

	/** The first login gives no value, so the second execution must send the login itself. */
	@Test
	void useStartsTheWaitingSendWithoutAValueWhenTheFirstSendGivesNoValue() throws Exception {
		RunningCall<String> first = firstSendThatStops(_ -> {
		});
		RecordedSend secondSend = new RecordedSend();
		RunningCall<String> second = RunningCall.start(() -> anExecution().use(Set.of("token"), secondSend))
			.untilItWaits();

		firstSend.letItGoOn();

		assertEquals("first", first.result());
		assertEquals("recorded", second.result());
		assertEquals(Map.of(), secondSend.valid());
	}

	@Test
	void useStartsTheWaitingSendWithoutAValueWhenTheFirstSendThrows() throws Exception {
		IllegalStateException failure = new IllegalStateException("The first send failed.");
		RunningCall<String> first = firstSendThatStops(keep -> {
			keep.value("token", token, 3600);
			throw failure;
		});
		RecordedSend secondSend = new RecordedSend();
		RunningCall<String> second = RunningCall.start(() -> anExecution().use(Set.of("token"), secondSend))
			.untilItWaits();

		firstSend.letItGoOn();

		assertSame(failure, first.failure());
		assertEquals("recorded", second.result());
		assertEquals(Map.of(), secondSend.valid());
	}

	/** After both sends, a third execution gets a turn and the last kept value. */
	@Test
	void useStartsTheSendAfterTheLongestWaitWhenTheFirstSendDoesNotEnd() throws Exception {
		RunningCall<String> first = firstSendThatStops(keep -> keep.value("token", token, 3600));
		RecordedSend secondSend = new RecordedSend();

		String second = connector.forExecution(Duration.ofMillis(50)).use(Set.of("token"), secondSend);

		assertEquals("recorded", second);
		assertEquals(Map.of(), secondSend.valid());
		assertFalse(first.hasEnded(), "the first send ended before the second one");
		firstSend.letItGoOn();
		assertEquals("first", first.result());
		assertEquals(Map.of("token", token), RunningCall.start(() -> validValues("token")).result());
	}

	/** The first send goes on as before the interrupt, and the next execution gets its turn and the kept value. */
	@Test
	void useThrowsCancellationExceptionAndStartsNoSendWhenItsThreadIsInterruptedDuringTheWait() throws Exception {
		RunningCall<String> first = firstSendThatStops(keep -> keep.value("token", token, 3600));
		RecordedSend secondSend = new RecordedSend();
		AtomicBoolean flagAfterTheCall = new AtomicBoolean();
		RunningCall<String> second = RunningCall.start(() -> useAndReadTheFlag(secondSend, flagAfterTheCall))
			.untilItWaits();

		second.interrupt();

		assertSame(CancellationException.class, second.failure().getClass());
		assertNull(secondSend.valid(), "the second send started after the interrupt");
		assertTrue(flagAfterTheCall.get(), "the interrupt flag of the thread after the call");
		assertFalse(first.hasEnded(), "the first send ended before the interrupted call");
		firstSend.letItGoOn();
		assertEquals("first", first.result());
		assertEquals(Map.of("token", token), RunningCall.start(() -> validValues("token")).result());
	}

	/** No other send runs. The next execution gets its turn and the value that was kept before. */
	@Test
	void useThrowsCancellationExceptionAndStartsNoSendWhenItsThreadIsAlreadyInterrupted() throws Exception {
		keep("token", token, 3600);
		RecordedSend send = new RecordedSend();
		AtomicBoolean flagAfterTheCall = new AtomicBoolean();

		RunningCall<String> interrupted = RunningCall.start(() -> {
			Thread.currentThread().interrupt();
			return useAndReadTheFlag(send, flagAfterTheCall);
		});

		assertSame(CancellationException.class, interrupted.failure().getClass());
		assertNull(send.valid(), "the send started on the interrupted thread");
		assertTrue(flagAfterTheCall.get(), "the interrupt flag of the thread after the call");
		assertEquals(Map.of("token", token), RunningCall.start(() -> validValues("token")).result());
	}

	/** The same is true for another run, because each connector of each run has its own object. */
	@Test
	void useStartsTheSendAtOnceAndWithoutAValueWhenOnlyAnotherConnectorHasASendAndAKeptValue() throws Exception {
		RunKeptValues anotherConnector = new RunKeptValues(now::get);
		RunningCall<String> first = firstSendThatStops(keep -> keep.value("token", token, 3600));

		Map<String, String> duringTheSend = validValues(anotherConnector.forExecution(LONGEST_WAIT), "token");
		assertFalse(first.hasEnded(), "the send of the first connector ended before the one of the other connector");
		firstSend.letItGoOn();
		first.result();

		assertEquals(Map.of(), duringTheSend);
		assertEquals(Map.of(), validValues(anotherConnector.forExecution(LONGEST_WAIT), "token"));
	}

	@Test
	void endEndsTheValueWhenTheExecutionUsedTheValueOfAnotherExecution() {
		keep("token", token, 3600);
		KeptValues execution = anExecution();
		assertEquals(Map.of("token", token), validValues(execution, "token"));

		execution.end();

		assertEquals(Map.of(), validValues("token"));
	}

	@Test
	void endEndsTheValueWhenTheExecutionKeptItItself() {
		KeptValues execution = anExecution();
		keep(execution, "token", token, 3600);

		execution.end();

		assertEquals(Map.of(), validValues("token"));
	}

	/** The external system refused the old value for both executions, and the second one ends it after the new login. */
	@Test
	void endLeavesTheNewValueWhenAnotherExecutionAlreadyReplacedTheUsedOne() {
		keep("token", token, 3600);
		KeptValues first = anExecution();
		KeptValues second = anExecution();
		assertEquals(Map.of("token", token), validValues(first, "token"));
		assertEquals(Map.of("token", token), validValues(second, "token"));

		first.end();
		keep(first, "token", newToken, 3600);
		second.end();

		assertEquals(Map.of("token", newToken), validValues(second, "token"));
	}

	/** The end needs no turn, so it does not wait for the login of another execution. */
	@Test
	void endReturnsAndLeavesTheLaterValueOfTheSendWhenTheSendOfAnotherExecutionRuns() throws Exception {
		keep("token", token, 3600);
		KeptValues execution = anExecution();
		assertEquals(Map.of("token", token), validValues(execution, "token"));
		RunningCall<String> first = firstSendThatStops(keep -> keep.value("token", newToken, 3600));

		execution.end();

		assertFalse(first.hasEnded(), "the end returned only after the send");
		firstSend.letItGoOn();
		assertEquals("first", first.result());
		assertEquals(Map.of("token", newToken), validValues("token"));
	}

	@Test
	void endLeavesTheValueOfAnotherItemWhenTheExecutionUsedOnly1Item() {
		keep("token", token, 3600);
		keep("adminToken", newToken, 3600);
		KeptValues execution = anExecution();
		assertEquals(Map.of("token", token), validValues(execution, "token"));

		execution.end();

		assertEquals(Map.of("adminToken", newToken), validValues("token", "adminToken"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("executionsWithoutAValue")
	void endLeavesTheValueWhenTheExecutionUsedNoValue(String description, Consumer<KeptValues> before) {
		KeptValues execution = anExecution();
		before.accept(execution);
		keep("token", token, 3600);

		execution.end();

		assertEquals(Map.of("token", token), validValues("token"));
	}

	/** Each argument: a description, and what the execution does before another execution keeps the value. */
	static Stream<Arguments> executionsWithoutAValue() {
		Consumer<KeptValues> nothing = _ -> {
		};
		Consumer<KeptValues> aSendWithoutAValue = execution -> assertEquals(Map.of(), validValues(execution, "token"));
		return Stream.of(arguments("no send", nothing), arguments("a send without a value", aSendWithoutAValue));
	}

	/** A log line can show the text of each object. */
	@Test
	void toStringShowsNoValueWhenAnExecutionKeptIt() {
		KeptValues execution = anExecution();
		Set<String> texts = new HashSet<>();

		execution.use(Set.of("token"), (_, keep) -> {
			keep.value("token", token, 3600);
			return texts.add(keep.toString());
		});
		texts.addAll(List.of(execution.toString(), connector.toString()));

		for (String text : texts) {
			assertFalse(text.contains(token), "the value in " + text);
		}
	}

	private KeptValues anExecution() {
		return connector.forExecution(LONGEST_WAIT);
	}

	/** Another execution keeps the value. */
	private void keep(String item, String value, int lifetimeSeconds) {
		keep(anExecution(), item, value, lifetimeSeconds);
	}

	private static void keep(KeptValues execution, String item, String value, int lifetimeSeconds) {
		execution.use(Set.of(item), (_, keep) -> {
			keep.value(item, value, lifetimeSeconds);
			return "sent";
		});
	}

	/** @return the valid values that the send of a new execution gets */
	private Map<String, String> validValues(String... items) {
		return validValues(anExecution(), items);
	}

	/** @return the valid values that the send of this execution gets */
	private static Map<String, String> validValues(KeptValues execution, String... items) {
		return execution.use(Set.of(items), (valid, _) -> Map.copyOf(valid));
	}

	/** Uses the kept values on the current thread, and reads its interrupt flag after the call, also after an exception. */
	private String useAndReadTheFlag(RecordedSend send, AtomicBoolean flagAfterTheCall) {
		try {
			return anExecution().use(Set.of("token"), send);
		}
		finally {
			flagAfterTheCall.set(Thread.currentThread().isInterrupted());
		}
	}

	/**
	 * Starts an execution on its own thread, and returns when its send stops at {@link #firstSend}.
	 *
	 * @param end does the last step of the send, after the stop
	 */
	private RunningCall<String> firstSendThatStops(Consumer<Keep> end) {
		RunningCall<String> first = RunningCall.start(() -> anExecution().use(Set.of("token"), (_, keep) -> {
			firstSend.run();
			end.accept(keep);
			return "first";
		}));
		firstSend.awaitTheThread();
		return first;
	}

	/** A send that gives no value and records the valid values that it gets. */
	private static final class RecordedSend implements KeptValues.Send<String> {

		private volatile Map<String, String> valid;

		@Override
		public String send(Map<String, String> kept, Keep keep) {
			valid = Map.copyOf(kept);
			return "recorded";
		}

		/** @return the valid values; {@code null} when the send did not start */
		Map<String, String> valid() {
			return valid;
		}

	}

}
