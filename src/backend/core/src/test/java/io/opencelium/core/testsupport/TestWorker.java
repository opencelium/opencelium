package io.opencelium.core.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.common.transport.Heartbeat;
import io.opencelium.common.transport.HeartbeatMessage;
import io.opencelium.execution.heartbeat.HeartbeatNumber;
import io.opencelium.execution.heartbeat.HeartbeatSender;
import io.opencelium.execution.heartbeat.KeptCoreKey;
import io.opencelium.execution.heartbeat.WorkerStateFile;
import io.opencelium.execution.secrets.WorkerKeyFile;
import io.opencelium.execution.secrets.WorkerKeys;
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.testsupport.fixture.KeyTexts;
import io.opencelium.execution.transport.amqp.AmqpConnection;
import io.opencelium.execution.transport.amqp.AmqpConnectionState;
import io.opencelium.execution.transport.amqp.AmqpConnectionValues;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/// The real worker side of a heartbeat. Its sender takes the numbers from the clock of the computer. A test that chooses a
/// number makes the heartbeat itself.
public record TestWorker(Path dataDirectory, WorkerKeys keys, String name, String version) {

	/// With the key pairs of the data directory, which a second worker of the same directory gets too.
	public static TestWorker in(Path dataDirectory, String name, String version) {
		try {
			Files.createDirectories(dataDirectory);
			return new TestWorker(dataDirectory, new WorkerKeyFile(dataDirectory).loadOrCreate(), name, version);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public static AmqpConnection connectionTo(LocalRabbitMq broker, BrokerUser user) {
		return connected(AmqpConnection.ofAWorker(valuesOf(broker, user), () -> user.password().getBytes(UTF_8),
				UUID.randomUUID().toString(), _ -> {
				}));
	}

	private static AmqpConnectionValues valuesOf(LocalRabbitMq broker, BrokerUser user) {
		return new AmqpConnectionValues(broker.host(), broker.port(), broker.virtualHost(), user.name(), false, null);
	}

	private static AmqpConnection connected(AmqpConnection connection) {
		connection.connect();
		// Without a connection, each send does nothing.
		assertThat(connection.state()).as("the connection of the workers").isEqualTo(AmqpConnectionState.CONNECTED);
		return connection;
	}

	public String id() {
		return keys.publicKeys().workerId();
	}

	public byte[] heartbeat(long number) {
		return HeartbeatMessage.write(new Heartbeat(name, version, keys.publicKeys(), number, null), keys::sign);
	}

	public byte[] heartbeat(long number, String coreId) {
		return HeartbeatMessage.write(new Heartbeat(name, version, keys.publicKeys(), number, coreId), keys::sign);
	}

	/// The worker stays `online` for 30 seconds of the clock of core, because it sends no more heartbeat. Core must have a
	/// connection and must be the only one on the broker.
	public void becomeOnline(MockMvcTester mvc, String admin, LocalRabbitMq broker, AmqpConnection connection) {
		connection.sendHeartbeat(heartbeat(1));
		WorkerRequests.awaitTheState(mvc, admin, id(), WorkerRequests.NEW);
		assertThat(WorkerRequests.add(mvc, admin, id())).as("the add of the worker").hasStatus2xxSuccessful();
		connection.sendHeartbeat(heartbeat(2, BrokerOfCore.coreIdIn(broker)));
		WorkerRequests.awaitTheState(mvc, admin, id(), WorkerRequests.ONLINE);
	}

	/// The worker as its application starts it: it has its own connection, and it also gets the public key of a core.
	public RunningWorker start(LocalRabbitMq broker, BrokerUser user) {
		WorkerStateFile state = new WorkerStateFile(dataDirectory);
		KeptCoreKey coreKey = new KeptCoreKey(state);
		AmqpConnection connection = connected(AmqpConnection.ofAWorker(valuesOf(broker, user),
				() -> user.password().getBytes(UTF_8), id(), coreKey::read));
		HeartbeatSender sender = new HeartbeatSender(name, version, keys,
				new HeartbeatNumber(state, Clock.systemUTC()), coreKey, connection::sendHeartbeat,
				HeartbeatSender::newThread);
		sender.start();
		return new RunningWorker(connection, sender);
	}

	/// Sends now and then each 10 seconds, until the stop of the sender.
	public HeartbeatSender startSender(AmqpConnection connection) {
		WorkerStateFile state = new WorkerStateFile(dataDirectory);
		HeartbeatSender sender = new HeartbeatSender(name, version, keys, new HeartbeatNumber(state, Clock.systemUTC()),
				new KeptCoreKey(state), connection::sendHeartbeat, HeartbeatSender::newThread);
		sender.start();
		return sender;
	}

	public List<String> privateKeys() {
		return KeyTexts.ofThePrivateKeysIn(dataDirectory.resolve("worker.keys"), keys.publicKeys());
	}

	public record RunningWorker(AmqpConnection connection, HeartbeatSender sender) implements AutoCloseable {

		@Override
		public void close() {
			sender.stop();
			connection.close();
		}

	}

}
