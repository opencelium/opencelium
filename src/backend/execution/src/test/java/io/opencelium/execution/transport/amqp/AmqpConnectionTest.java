package io.opencelium.execution.transport.amqp;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.testsupport.fake.BrokerRelay;

import static io.opencelium.execution.transport.amqp.AmqpConnectionState.CONNECTED;
import static io.opencelium.execution.transport.amqp.AmqpConnectionState.LOGIN_REFUSED;
import static io.opencelium.execution.transport.amqp.AmqpConnectionState.NOT_REACHABLE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The connection to a real RabbitMQ gives the cause of each failure as its state. Each next `connect()` is a new try, so the
/// connection comes back after the repair of the cause.
class AmqpConnectionTest {

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(20);

	private static final String HEARTBEATS = "opencelium.heartbeats";

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	private final BrokerRelay relay = new BrokerRelay(broker.host(), broker.port());

	private final AmqpConnection connection = connectionOf(user.name(), user.password());

	@BeforeAll
	static void makeTheVirtualHost() {
		broker = new LocalRabbitMq(AmqpConnectionTest.class);
		user = broker.newUser();
	}

	@AfterAll
	static void deleteTheVirtualHost() {
		broker.close();
	}

	@AfterEach
	void closeTheRelay() {
		relay.close();
	}

	@Test
	void connectGivesConnectedWhenTheBrokerAcceptsTheLogin() {
		try (connection) {
			connection.connect();

			assertEquals(CONNECTED, connection.state());
		}
	}

	@Test
	void connectGivesNotReachableWhenNoBrokerListensAtTheAddress() throws IOException {
		int free;
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			free = socket.getLocalPort();
		}
		try (AmqpConnection toNothing = workerConnection(
				valuesWithoutTls("127.0.0.1", free, broker.virtualHost(), user.name()),
				() -> bytesOf(user.password()))) {
			toNothing.connect();

			assertEquals(NOT_REACHABLE, toNothing.state());
		}
	}

	@Test
	void connectGivesLoginRefusedWhenThePasswordIsIncorrect() {
		try (AmqpConnection refused = connectionOf(user.name(), "Pw-" + UUID.randomUUID())) {
			refused.connect();

			assertEquals(LOGIN_REFUSED, refused.state());
		}
	}

	/// On most computers `localhost` is 127.0.0.1 and ::1, and the relay listens at the first one only. So the last failure of
	/// the 2 addresses is that nothing listens, and not the refused login.
	@Test
	void connectGivesLoginRefusedWhenOnlyOneAddressOfTheHostRefusesTheLogin() {
		try (AmqpConnection refused = workerConnection(
				valuesWithoutTls("localhost", relay.port(), broker.virtualHost(), user.name()),
				() -> bytesOf("Pw-" + UUID.randomUUID()))) {
			refused.connect();

			assertEquals(LOGIN_REFUSED, refused.state());
			assertEquals(1, relay.allConnections(), "the tries with the refused login");
		}
	}

	@Test
	void connectGivesLoginRefusedWhenTheVirtualHostDoesNotExist() {
		try (AmqpConnection refused = workerConnection(
				valuesWithoutTls(relay.host(), relay.port(), broker.virtualHost() + "_2", user.name()),
				() -> bytesOf(user.password()))) {
			refused.connect();

			assertEquals(LOGIN_REFUSED, refused.state());
		}
	}

	@Test
	void connectGivesLoginRefusedWhenTheUserHasNoPermissionForTheVirtualHost() {
		BrokerUser withoutPermission = broker.newUserWithoutPermission();
		try (AmqpConnection refused = connectionOf(withoutPermission.name(), withoutPermission.password())) {
			refused.connect();

			assertEquals(LOGIN_REFUSED, refused.state());
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "configure", "write", "read" })
	void connectGivesLoginRefusedWhenTheUserDoesNotHaveOneOfThe3Permissions(String permission) {
		// Not a user with all 3 permissions: after a change, the broker closes the connections of the user a little later.
		BrokerUser withoutIt = broker.newUserWithoutPermission();
		broker.refuse(withoutIt, permission);
		try (AmqpConnection refused = connectionOf(withoutIt.name(), withoutIt.password())) {
			refused.connect();

			assertEquals(LOGIN_REFUSED, refused.state());
		}
	}

	/// The library uses the login `guest` with the password `guest` for a value that it does not get, and the broker of the
	/// tests accepts this login.
	@ParameterizedTest
	@CsvSource({ ", ''", "guest, ''", ", guest" })
	void connectGivesLoginRefusedWhenTheLoginHasNoUsernameOrNoPassword(@Nullable String username, String password) {
		try (AmqpConnection refused = connectionOf(username, password)) {
			refused.connect();

			assertEquals(LOGIN_REFUSED, refused.state());
		}
	}

	@Test
	void stateGivesNotReachableUntilTheNextTryAfterTheBrokerIsBack() {
		try (connection) {
			connection.connect();
			assertEquals(CONNECTED, connection.state(), "the state before the broker is down");

			relay.cut();
			await("the end of the connection", () -> connection.state() == NOT_REACHABLE);
			connection.connect();
			assertEquals(NOT_REACHABLE, connection.state(), "the state after a try while the broker is down");

			relay.restore();
			connection.connect();
			assertEquals(CONNECTED, connection.state(), "the state after the broker is back");
		}
	}

	@Test
	void connectKeepsTheOneConnectionWhenItIsOpen() {
		try (connection) {
			connection.connect();
			connection.connect();

			assertEquals(CONNECTED, connection.state());
			assertEquals(1, relay.allConnections(), "the connections to the broker");
		}
	}

	@Test
	void sendHeartbeatMakesTheExchangeAgainWhenSomebodyDeletedIt() {
		try (connection) {
			connection.connect();
			broker.deleteExchange(HEARTBEATS);

			connection.sendHeartbeat(bytesOf("a heartbeat"));

			assertTrue(broker.hasExchange(HEARTBEATS));
		}
	}

	/// A worker makes the exchange again but not the binding of the queue of core.
	@Test
	void connectBindsTheQueueOfCoreAgainWhenSomebodyDeletedTheExchange() {
		List<String> read = new CopyOnWriteArrayList<>();
		try (AmqpConnection ofCore = readingConnectionOf(UUID.randomUUID().toString(), read)) {
			ofCore.connect();
			broker.deleteExchange(HEARTBEATS);

			ofCore.connect();
			ofCore.sendHeartbeat(bytesOf("a heartbeat"));

			await("the heartbeat", () -> read.contains("a heartbeat"));
		}
	}

	@Test
	void connectReadsTheHeartbeatsAgainWhenSomebodyDeletedTheQueueOfCore() {
		List<String> read = new CopyOnWriteArrayList<>();
		String coreId = UUID.randomUUID().toString();
		try (AmqpConnection ofCore = readingConnectionOf(coreId, read)) {
			ofCore.connect();
			broker.deleteQueue(HEARTBEATS + "." + coreId);

			ofCore.connect();
			ofCore.sendHeartbeat(bytesOf("a heartbeat"));

			await("the heartbeat", () -> read.contains("a heartbeat"));
			assertEquals(CONNECTED, ofCore.state());
		}
	}

	@Test
	void connectReadsTheMessagesForTheWorkerAgainWhenTheBrokerWasAway() {
		List<String> read = new CopyOnWriteArrayList<>();
		String workerId = UUID.randomUUID().toString();
		try (AmqpConnection ofAWorker = AmqpConnection.ofAWorker(
				valuesWithoutTls(relay.host(), relay.port(), broker.virtualHost(), user.name()),
				() -> bytesOf(user.password()), workerId,
				message -> read.add(new String(message, StandardCharsets.UTF_8)))) {
			ofAWorker.connect();
			sendUntilItIsRead("the first message", workerId, read);

			relay.cut();
			await("the end of the connection", () -> ofAWorker.state() == NOT_REACHABLE);
			relay.restore();
			ofAWorker.connect();

			assertEquals(CONNECTED, ofAWorker.state(), "the state after the broker is back");
			sendUntilItIsRead("the next message", workerId, read);
		}
	}

	/// The broker tells a refusal only after the send. Without a wait for it, the heartbeat would be lost without an error.
	@Test
	void sendHeartbeatFailsWhenTheBrokerDoesNotTakeIt() {
		try (connection) {
			connection.connect();
			broker.newFullQueueOn(HEARTBEATS);

			assertThrows(IllegalStateException.class, () -> connection.sendHeartbeat(bytesOf("a heartbeat")));
			assertEquals(CONNECTED, connection.state());
		}
	}

	@Test
	void closeEndsTheConnectionToTheBroker() {
		connection.connect();
		assertEquals(1, relay.openConnections(), "the open connections before the close");

		connection.close();

		await("the end of the connection to the broker", () -> relay.openConnections() == 0);
	}

	@Test
	void connectReadsThePasswordAtEachTryAndZeroesItAfterUse() {
		List<byte[]> read = new CopyOnWriteArrayList<>();
		AmqpConnectionValues values = valuesWithoutTls(relay.host(), relay.port(), broker.virtualHost(), user.name());
		try (AmqpConnection refused = workerConnection(values, () -> {
			read.add(bytesOf("Pw-incorrect"));
			return read.getLast();
		})) {
			refused.connect();
			refused.connect();

			assertTrue(read.size() >= 2, "each try must read the password");
			read.forEach(password -> assertArrayEquals(new byte[password.length], password, "the password after the try"));
		}
	}

	private AmqpConnection connectionOf(@Nullable String username, String password) {
		return workerConnection(valuesWithoutTls(relay.host(), relay.port(), broker.virtualHost(), username),
				() -> bytesOf(password));
	}

	private static AmqpConnection workerConnection(AmqpConnectionValues values, Supplier<byte[]> password) {
		return AmqpConnection.ofAWorker(values, password, UUID.randomUUID().toString(), _ -> {
		});
	}

	private AmqpConnection readingConnectionOf(String coreId, List<String> read) {
		return new AmqpConnection(valuesWithoutTls(relay.host(), relay.port(), broker.virtualHost(), user.name()),
				() -> bytesOf(user.password()), coreId,
				message -> read.add(new String(message, StandardCharsets.UTF_8)));
	}

	/// The queue of a lost connection can still take a message, so 1 send is not always enough.
	private static void sendUntilItIsRead(String message, String workerId, List<String> read) {
		await(message, () -> {
			broker.publish("opencelium.workers", workerId, bytesOf(message));
			return read.contains(message);
		});
	}

	private static AmqpConnectionValues valuesWithoutTls(String host, int port, String virtualHost,
			@Nullable String username) {
		return new AmqpConnectionValues(host, port, virtualHost, username, false, null);
	}

	private static byte[] bytesOf(String password) {
		return password.getBytes(StandardCharsets.UTF_8);
	}

	private static void await(String what, BooleanSupplier isThere) {
		long end = System.nanoTime() + LONGEST_WAIT.toNanos();
		while (!isThere.getAsBoolean()) {
			assertTrue(System.nanoTime() < end, () -> what + " did not come");
			Thread.onSpinWait();
		}
	}

}
