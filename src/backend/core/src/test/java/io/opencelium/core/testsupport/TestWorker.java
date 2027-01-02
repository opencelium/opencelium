package io.opencelium.core.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;

import io.opencelium.common.transport.Heartbeat;
import io.opencelium.common.transport.HeartbeatMessage;
import io.opencelium.execution.heartbeat.HeartbeatNumber;
import io.opencelium.execution.heartbeat.HeartbeatSender;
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
		AmqpConnection connection = new AmqpConnection(
				new AmqpConnectionValues(broker.host(), broker.port(), broker.virtualHost(), user.name(), false, null),
				() -> user.password().getBytes(UTF_8));
		connection.connect();
		// Without a connection, each send does nothing.
		assertThat(connection.state()).as("the connection of the workers").isEqualTo(AmqpConnectionState.CONNECTED);
		return connection;
	}

	public String id() {
		return keys.publicKeys().workerId();
	}

	public byte[] heartbeat(long number) {
		return HeartbeatMessage.write(new Heartbeat(name, version, keys.publicKeys(), number), keys::sign);
	}

	/// Sends now and then each 10 seconds, until the stop of the sender.
	public HeartbeatSender startSender(AmqpConnection connection) {
		HeartbeatSender sender = new HeartbeatSender(name, version, keys,
				new HeartbeatNumber(dataDirectory, Clock.systemUTC()), connection::sendHeartbeat, HeartbeatSender::newThread);
		sender.start();
		return sender;
	}

	public List<String> privateKeys() {
		return KeyTexts.ofThePrivateKeysIn(dataDirectory.resolve("worker.keys"), keys.publicKeys());
	}

}
