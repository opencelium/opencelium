package io.opencelium.execution.heartbeat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.transport.Heartbeat;
import io.opencelium.execution.secrets.WorkerKeyFile;
import io.opencelium.execution.secrets.WorkerKeys;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.MovedTimer;
import io.opencelium.execution.testsupport.fake.RecordedLog;
import io.opencelium.execution.testsupport.fixture.ReceivedHeartbeat;
import io.opencelium.execution.testsupport.fixture.TestCoreKey;

import static io.opencelium.execution.testsupport.assertion.SignatureAssertions.isSignatureOf;
import static org.assertj.core.api.Assertions.assertThat;

class HeartbeatSenderTest {

	private static final Duration INTERVAL = Duration.ofSeconds(10);

	private static final String TEXT_OF_THE_FAILURE = "a value of the broker login";

	private final MovedTimer timer = new MovedTimer();

	private final List<byte[]> sent = new ArrayList<>();

	/// What the connection does with a message.
	private Runnable connection = () -> {
	};

	private WorkerKeys keys;

	private HeartbeatSender sender;

	@BeforeEach
	void makeTheSender(@TempDir Path dataDirectory) {
		keys = new WorkerKeyFile(dataDirectory).loadOrCreate();
		sender = senderWith(keys, dataDirectory, message -> {
			connection.run();
			sent.add(message);
		}, timer);
	}

	@Test
	void senderSendsTheNameTheVersionAndThePublicKeysWithASignatureOfTheirPrivateKey() {
		sender.start();
		timer.moveBy(INTERVAL);

		assertThat(sent).isNotEmpty();
		ReceivedHeartbeat received = ReceivedHeartbeat.of(sent.getFirst());
		Heartbeat heartbeat = received.heartbeat();
		assertThat(heartbeat.name()).isEqualTo("worker-1");
		assertThat(heartbeat.version()).isEqualTo("1.2.0");
		assertThat(heartbeat.publicKeys().encryptionKey()).isEqualTo(keys.publicKeys().encryptionKey());
		assertThat(heartbeat.publicKeys().signatureKey()).isEqualTo(keys.publicKeys().signatureKey());
		assertThat(isSignatureOf(heartbeat.publicKeys().signatureKey(), received.signedBytes(), received.signature()))
			.as("the signature, with the public key of the heartbeat")
			.isTrue();
	}

	@Test
	void senderSendsOneHeartbeatWithAHigherNumberEach10Seconds() {
		sender.start();
		timer.moveBy(Duration.ZERO);
		int atTheStart = sent.size();

		for (int i = 1; i <= 3; i++) {
			timer.moveBy(INTERVAL);
			assertThat(sent).as("the heartbeats after %d times 10 seconds", i).hasSize(atTheStart + i);
		}

		assertThat(sent.stream().map(message -> ReceivedHeartbeat.of(message).heartbeat().number()).toList())
			.isSorted()
			.doesNotHaveDuplicates();
	}

	/// The worker list shows the worker as `online` only after this heartbeat, so it must not wait for the next 10 seconds.
	@Test
	void senderNamesTheCoreAndSendsImmediatelyWhenTheWorkerGetsThePublicKeyOfACore(@TempDir Path dataDirectory) {
		KeptCoreKey coreKey = startWithACoreKey(dataDirectory);
		assertThat(sent).as("the heartbeats at the start").hasSize(1);
		assertThat(ReceivedHeartbeat.of(sent.getFirst()).heartbeat().coreId()).as("the core ID at the start").isNull();

		coreKey.read(TestCoreKey.FIRST.message());
		timer.moveBy(Duration.ZERO);

		assertThat(sent).as("the heartbeats after the public key of the core").hasSize(2);
		ReceivedHeartbeat received = ReceivedHeartbeat.of(sent.getLast());
		assertThat(received.heartbeat().coreId()).isEqualTo(TestCoreKey.FIRST.id());
		assertThat(isSignatureOf(keys.publicKeys().signatureKey(), received.signedBytes(), received.signature()))
			.as("the signature of the heartbeat with the core ID")
			.isTrue();
	}

	/// A core answers each heartbeat without its core ID with its public key, so a heartbeat as the answer would never end.
	@Test
	void senderSendsNoHeartbeatImmediatelyWhenTheWorkerGetsThePublicKeyOfAnotherCore(@TempDir Path dataDirectory) {
		KeptCoreKey coreKey = startWithACoreKey(dataDirectory);
		coreKey.read(TestCoreKey.FIRST.message());
		timer.moveBy(Duration.ZERO);
		int before = sent.size();

		coreKey.read(TestCoreKey.OTHER.message());
		timer.moveBy(Duration.ZERO);

		assertThat(sent).as("the heartbeats after the public key of another core").hasSize(before);
		timer.moveBy(INTERVAL);
		assertThat(sent).as("the heartbeats 10 seconds later").hasSizeGreaterThan(before);
		assertThat(ReceivedHeartbeat.of(sent.getLast()).heartbeat().coreId()).isEqualTo(TestCoreKey.FIRST.id());
	}

	static Stream<Named<Runnable>> failures() {
		return Stream.of(Named.of("no connection", () -> {
			throw new UncheckedIOException(new IOException("The broker connection is not open."));
		}), Named.of("a full memory", () -> {
			throw new OutOfMemoryError();
		}));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("failures")
	void senderSendsTheNextHeartbeatAfter10SecondsWhenTheLastOnesFailed(Runnable failure) {
		connection = failure;
		sender.start();
		timer.moveBy(INTERVAL.multipliedBy(3));
		assertThat(sent).as("the heartbeats while each one fails").isEmpty();

		connection = () -> {
		};
		timer.moveBy(INTERVAL);

		assertThat(sent).as("the heartbeats 10 seconds later").hasSize(1);
	}

	@Test
	void senderLogsTheClassOnceForFailuresInSequenceAndAgainAfterAHeartbeatThatWorked(@TempDir Path dataDirectory,
			@TempDir Path backend) throws Exception {
		List<String> lines = RecordedLog.linesOf(FailuresBeforeAndAfterAHeartbeat.class, dataDirectory.toString(), backend);

		assertThat(lines.stream().filter(line -> line.contains(UncheckedIOException.class.getName())).toList())
			.as("the log lines about the 2 sequences of failures")
			.hasSize(2)
			.allMatch(line -> line.startsWith("WARN ") || line.startsWith("ERROR "))
			.allMatch(line -> line.contains(IOException.class.getName()), "has the class of the cause");
		assertThat(lines).as("the application log").noneMatch(line -> line.contains(TEXT_OF_THE_FAILURE));
	}

	/// Public, because the recorded log makes it by its name.
	public static final class FailuresBeforeAndAfterAHeartbeat implements Function<String, List<String>> {

		@Override
		public List<String> apply(String directory) {
			Path dataDirectory = Path.of(directory);
			MovedTimer timer = new MovedTimer();
			AtomicBoolean connected = new AtomicBoolean();
			HeartbeatSender sender = senderWith(new WorkerKeyFile(dataDirectory).loadOrCreate(), dataDirectory, _ -> {
				if (!connected.get()) {
					throw new UncheckedIOException(new IOException(TEXT_OF_THE_FAILURE));
				}
			}, timer);

			sender.start();
			timer.moveBy(INTERVAL.multipliedBy(2));
			connected.set(true);
			timer.moveBy(INTERVAL);
			connected.set(false);
			timer.moveBy(INTERVAL.multipliedBy(2));
			return RecordedLog.lines();
		}

	}

	@Test
	void stopEndsTheHeartbeats() {
		sender.start();
		timer.moveBy(INTERVAL);
		assertThat(sender.isRunning()).as("the sender runs after its start").isTrue();
		int beforeTheStop = sent.size();

		sender.stop();
		timer.moveBy(INTERVAL.multipliedBy(3));

		assertThat(sender.isRunning()).as("the sender runs after its stop").isFalse();
		assertThat(sent).as("the heartbeats after the stop").hasSize(beforeTheStop);
	}

	private KeptCoreKey startWithACoreKey(Path dataDirectory) {
		WorkerStateFile state = new WorkerStateFile(dataDirectory);
		KeptCoreKey coreKey = new KeptCoreKey(state);
		HeartbeatNumber number = new HeartbeatNumber(state, new MovedClock(Instant.parse("2027-01-02T10:00:00Z")));
		new HeartbeatSender("worker-1", "1.2.0", keys, number, coreKey, sent::add, () -> timer).start();
		timer.moveBy(Duration.ZERO);
		return coreKey;
	}

	private static HeartbeatSender senderWith(WorkerKeys keys, Path dataDirectory, Consumer<byte[]> broker,
			MovedTimer timer) {
		MovedClock clock = new MovedClock(Instant.parse("2027-01-02T10:00:00Z"));
		WorkerStateFile state = new WorkerStateFile(dataDirectory);
		return new HeartbeatSender("worker-1", "1.2.0", keys, new HeartbeatNumber(state, clock), new KeptCoreKey(state),
				broker, () -> timer);
	}

}
