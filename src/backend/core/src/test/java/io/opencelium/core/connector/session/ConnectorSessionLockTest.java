package io.opencelium.core.connector.session;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.connector.KeptValues;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.connector.store.ConnectorForTest;
import io.opencelium.core.connector.store.ConnectorSessionService;
import io.opencelium.core.connector.store.KeptSession;
import io.opencelium.core.connector.store.WrittenSession;
import io.opencelium.core.testsupport.MutableClock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.mock;

/**
 * In 1 core instance, 1 send of the authentication steps at a time runs for 1 connector: the send of a second test of
 * the same tenant and connector key starts only after the call of the first test returned, which includes the write of
 * the values that the first send kept, also when another OpenCelium user of the tenant sends the second test. The
 * second test then gets the values that the first test kept, although it read the connector before the first test kept
 * them: the values come from the stored connector session, not from the read at the start of the test, so a second
 * test whose stored connector session is gone after the wait gets no valid value. A send of another connector key,
 * and a send of another tenant with the same connector key, does not wait. A send that throws an exception lets the
 * waiting send run.
 * <p>
 * Each test of a connector has its own kept values from 1 object of the connector sessions. The connector storage
 * and the connector as each test read it are mocks: each test read the connector without a kept value, and the
 * connector storage gives the value that the first test kept to each read of the stored connector session after its
 * write. The tests run on their own threads in a fixed order: the first send waits for the test to let it end, so the
 * second send can start only while the first call runs. The test sees that the second thread waits from its thread
 * state.
 */
class ConnectorSessionLockTest {

	private static final UserPrincipal SENDER = new UserPrincipal("user-1", TenantId.SELF_HOST, "session-1", Set.of());

	private static final UserPrincipal SENDER_OF_ANOTHER_TENANT = new UserPrincipal("user-2", TenantId.of("tenant-b"),
			"session-2", Set.of());

	private static final UserPrincipal ANOTHER_SENDER_OF_THE_TENANT = new UserPrincipal("user-3", TenantId.SELF_HOST,
			"session-3", Set.of());

	private static final long INVOKER_REVISION = 5;

	private static final Set<String> ITEMS = Set.of("accessToken");

	private static final Instant START = Instant.parse("2026-12-17T10:00:00Z");

	/** The longest wait for a step of another thread. */
	private static final Duration WAIT = Duration.ofSeconds(10);

	private final ConnectorSessionService storage = mock(ConnectorSessionService.class);

	private final ConnectorSessions sessions = new ConnectorSessions(storage, new MutableClock(START));

	private final ConnectorForTest connector = aConnector("connector-1");

	/** The value that the first test keeps, new for each test. */
	private final String keptToken = "Token-" + UUID.randomUUID();

	/** Lets the send of the first test end. */
	private final CountDownLatch firstMayEnd = new CountDownLatch(1);

	{
		AtomicReference<KeptSession> stored = new AtomicReference<>(mock(KeptSession.class));
		KeptSession afterTheFirstWrite = mock(KeptSession.class);
		given(afterTheFirstWrite.validValues(anyLong(), any(), any())).willReturn(Map.of("accessToken", keptToken));
		given(storage.readSession(any(), any())).willAnswer(read -> Optional.of(stored.get()));
		given(storage.keep(any(), any(), anyLong(), any())).willAnswer(write -> {
			stored.set(afterTheFirstWrite);
			return Optional.of(mock(WrittenSession.class));
		});
	}

	@AfterEach
	void letTheFirstSendEnd() {
		firstMayEnd.countDown();
	}

	/**
	 * The second test is of the same OpenCelium user or of another OpenCelium user of the same tenant: each OpenCelium
	 * user with {@code execute} on the connector uses the same connector session, so the second test waits in both cases.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("secondSenders")
	void useStartsTheSecondSendAfterTheFirstUseAndGivesItTheValueThatTheFirstSendKeptWhenTwoTestsOfAConnectorRun(
			String form, UserPrincipal secondSender) throws Exception {
		Running<String> first = firstSendHeld(sessions.forTest(SENDER, connector, INVOKER_REVISION));
		Send second = new Send();

		Running<String> secondTest = new Running<>(
				() -> sessions.forTest(secondSender, connector, INVOKER_REVISION).use(ITEMS, second));

		await().atMost(WAIT).until(() -> second.started() || secondTest.waits());
		assertThat(second.started()).as("the start of the second send while the first use runs").isFalse();
		firstMayEnd.countDown();
		assertThat(first.result()).as("the result of the first use").isEqualTo("first");
		assertThat(secondTest.result()).as("the result of the second use").isEqualTo("second");
		assertThat(second.valid()).as("the valid values that the second send got")
			.isEqualTo(Map.of("accessToken", keptToken));
	}

	static Stream<Arguments> secondSenders() {
		return Stream.of(arguments("the same OpenCelium user", SENDER),
				arguments("another OpenCelium user of the same tenant", ANOTHER_SENDER_OF_THE_TENANT));
	}

	/**
	 * The first test holds its send, and the second test waits. Its read of the connector at its start has a valid kept
	 * value. While it waits, the stored connector session is gone: the connector storage finds no connector session for
	 * the test, for example because the connector was deleted, the access level was removed or the revision number
	 * changed. The second send then gets no valid value, also not the value of the read at the start of the test, and
	 * the use gives back what the send gives.
	 */
	@Test
	void useGivesNoValidValueToTheSendWhenTheStoredConnectorSessionIsGoneAfterTheWait() throws Exception {
		willReturn(Optional.empty()).given(storage).readSession(any(), any());
		willReturn(Optional.empty()).given(storage).keep(any(), any(), anyLong(), any());
		Running<String> first = firstSendHeld(sessions.forTest(SENDER, connector, INVOKER_REVISION));
		ConnectorForTest readWithAValue = aConnector("connector-1");
		KeptSession startSession = mock(KeptSession.class);
		given(startSession.validValues(anyLong(), any(), any()))
			.willReturn(Map.of("accessToken", "Token-" + UUID.randomUUID()));
		given(readWithAValue.session()).willReturn(startSession);
		Send second = new Send();

		Running<String> secondTest = new Running<>(
				() -> sessions.forTest(SENDER, readWithAValue, INVOKER_REVISION).use(ITEMS, second));

		await().atMost(WAIT).until(() -> second.started() || secondTest.waits());
		firstMayEnd.countDown();
		assertThat(first.result()).as("the result of the first use").isEqualTo("first");
		assertThat(secondTest.result()).as("the result of the second use").isEqualTo("second");
		assertThat(second.valid()).as("the valid values that the second send got").isEqualTo(Map.of());
	}

	/**
	 * The first test holds its send, and 2 more tests start: 1 of the same tenant and connector key, which must wait, so
	 * the first send is running, and 1 of another connector key or of another tenant, which must not wait.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("otherConnectors")
	void useStartsTheSendAtOnceWhileOnlyTheSendOfTheSameTenantAndConnectorKeyWaitsWhenAnotherConnectorRunsItsSend(
			String form, UserPrincipal otherSender, String otherKey) throws Exception {
		firstSendHeld(sessions.forTest(SENDER, connector, INVOKER_REVISION));
		Send sameConnector = new Send();
		Send otherConnector = new Send();

		Running<String> sameTest = new Running<>(
				() -> sessions.forTest(SENDER, connector, INVOKER_REVISION).use(ITEMS, sameConnector));
		Running<String> otherTest = new Running<>(
				() -> sessions.forTest(otherSender, aConnector(otherKey), INVOKER_REVISION).use(ITEMS, otherConnector));

		assertThat(otherTest.result()).as("the result of the use of %s while the first send runs", form)
			.isEqualTo("second");
		assertThat(otherConnector.started()).as("the send of %s", form).isTrue();
		await().atMost(WAIT).until(() -> sameConnector.started() || sameTest.waits());
		assertThat(sameConnector.started()).as("the start of the send of the same connector while the first use runs")
			.isFalse();
	}

	static Stream<Arguments> otherConnectors() {
		return Stream.of(arguments("another connector key", SENDER, "connector-2"),
				arguments("another tenant with the same connector key", SENDER_OF_ANOTHER_TENANT, "connector-1"));
	}

	@Test
	void useStartsTheWaitingSendAndGivesTheExceptionToTheFirstTestWhenTheFirstSendThrows() throws Exception {
		CountDownLatch firstSending = new CountDownLatch(1);
		KeptValues firstKept = sessions.forTest(SENDER, connector, INVOKER_REVISION);
		Running<String> first = new Running<>(() -> firstKept.use(ITEMS, (valid, keep) -> {
			firstSending.countDown();
			awaitThe(firstMayEnd);
			throw new IllegalStateException("The send of the first test failed.");
		}));
		assertThat(firstSending.await(WAIT.toSeconds(), TimeUnit.SECONDS)).as("the start of the first send").isTrue();
		Send second = new Send();

		Running<String> secondTest = new Running<>(
				() -> sessions.forTest(SENDER, connector, INVOKER_REVISION).use(ITEMS, second));

		await().atMost(WAIT).until(() -> second.started() || secondTest.waits());
		assertThat(second.started()).as("the start of the second send while the first use runs").isFalse();
		firstMayEnd.countDown();
		assertThatThrownBy(first::result).as("the result of the first use")
			.isExactlyInstanceOf(ExecutionException.class)
			.cause()
			.isExactlyInstanceOf(IllegalStateException.class);
		assertThat(secondTest.result()).as("the result of the second use").isEqualTo("second");
		assertThat(second.started()).as("the send of the second test").isTrue();
	}

	/**
	 * Starts the use of the first test on its own thread. Its send gives the kept token to its {@code Keep} when the test
	 * lets it end, and the call returns only after that.
	 *
	 * @return the running use of the first test, after its send started
	 */
	private Running<String> firstSendHeld(KeptValues firstKept) throws InterruptedException {
		CountDownLatch firstSending = new CountDownLatch(1);
		Running<String> first = new Running<>(() -> firstKept.use(ITEMS, (valid, keep) -> {
			firstSending.countDown();
			awaitThe(firstMayEnd);
			keep.value("accessToken", keptToken, 3600);
			return "first";
		}));
		assertThat(firstSending.await(WAIT.toSeconds(), TimeUnit.SECONDS)).as("the start of the first send").isTrue();
		return first;
	}

	/** A connector as a test read it: the connector key and a connector session without a valid value. */
	private static ConnectorForTest aConnector(String key) {
		ConnectorForTest connector = mock(ConnectorForTest.class);
		given(connector.key()).willReturn(key);
		given(connector.session()).willReturn(mock(KeptSession.class));
		return connector;
	}

	private static void awaitThe(CountDownLatch latch) {
		try {
			if (!latch.await(WAIT.toSeconds(), TimeUnit.SECONDS)) {
				throw new IllegalStateException("The test did not let the first send end.");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("The first send was interrupted.", ex);
		}
	}

	/** The send of a later test: it notes its start and the valid values that it got, and gives back "second". */
	private static final class Send implements KeptValues.Send<String> {

		private final AtomicBoolean started = new AtomicBoolean();

		private final AtomicReference<Map<String, String>> valid = new AtomicReference<>();

		@Override
		public String send(Map<String, String> kept, KeptValues.Keep keep) {
			valid.set(kept);
			started.set(true);
			return "second";
		}

		boolean started() {
			return started.get();
		}

		Map<String, String> valid() {
			return valid.get();
		}

	}

	/**
	 * A call on its own platform thread, so that the test can see whether the thread waits.
	 *
	 * @param <T> what the call gives back
	 */
	private static final class Running<T> {

		private final FutureTask<T> task;

		private final Thread thread;

		Running(Callable<T> call) {
			task = new FutureTask<>(call);
			thread = Thread.ofPlatform().daemon().start(task);
		}

		/** @return {@code true} while the thread waits for a lock or for another thread */
		boolean waits() {
			Thread.State state = thread.getState();
			return state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING
					|| state == Thread.State.BLOCKED;
		}

		/** @return what the call gave back, at most {@link #WAIT} after now */
		T result() throws Exception {
			return task.get(WAIT.toSeconds(), TimeUnit.SECONDS);
		}

	}

}
