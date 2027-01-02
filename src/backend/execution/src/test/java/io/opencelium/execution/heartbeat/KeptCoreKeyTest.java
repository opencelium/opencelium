package io.opencelium.execution.heartbeat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedLog;
import io.opencelium.execution.testsupport.fixture.TestCoreKey;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/// Each person with the broker login can send a public key to a worker. Only the first one counts, until the worker gets a new
/// data directory.
class KeptCoreKeyTest {

	private static final long TEN_O_CLOCK = 1_798_884_000_000L;

	/// The X.509 form of a key of X25519 with the bytes 1 to 32.
	private static final String ENCRYPTION_KEY = "MCowBQYDK2VuAyEAAQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA=";

	@TempDir
	Path tmp;

	@Test
	void readKeepsTheFirstPublicKeyOfACoreAlsoForTheNextStart() {
		KeptCoreKey coreKey = coreKeyOfAStart();
		assertThat(coreKey.coreId()).as("the core ID of a new worker").isNull();

		coreKey.read(TestCoreKey.FIRST.message());

		assertThat(coreKey.coreId()).as("the core ID after the first public key").isEqualTo(TestCoreKey.FIRST.id());
		assertThat(coreKeyOfAStart().coreId()).as("the core ID after the next start").isEqualTo(TestCoreKey.FIRST.id());
	}

	@Test
	void readIgnoresThePublicKeyOfAnotherCoreWhenTheWorkerKeepsOne() {
		KeptCoreKey coreKey = coreKeyOfAStart();
		coreKey.read(TestCoreKey.FIRST.message());

		coreKey.read(TestCoreKey.OTHER.message());
		assertThat(coreKey.coreId()).as("the core ID after the public key of another core").isEqualTo(TestCoreKey.FIRST.id());

		KeptCoreKey ofTheNextStart = coreKeyOfAStart();
		ofTheNextStart.read(TestCoreKey.OTHER.message());
		assertThat(ofTheNextStart.coreId()).as("the core ID after the next start and the public key of another core")
			.isEqualTo(TestCoreKey.FIRST.id());
		assertThat(coreKeyOfAStart().coreId()).as("the core ID in the file").isEqualTo(TestCoreKey.FIRST.id());
	}

	/// Core sends its public key again until a heartbeat names it, so the worker can get it more than 1 time.
	@Test
	void readKeepsTheCoreIdAndLogsNoWarningWhenTheSamePublicKeyComesAgain(@TempDir Path dataDirectory,
			@TempDir Path backend) throws Exception {
		KeptCoreKey coreKey = coreKeyOfAStart();
		coreKey.read(TestCoreKey.FIRST.message());

		coreKey.read(TestCoreKey.FIRST.message());

		assertThat(coreKey.coreId()).as("the core ID after the same public key").isEqualTo(TestCoreKey.FIRST.id());
		assertThat(warningsOf(ThePublicKeyOfTheKeptCoreAgain.class, dataDirectory, backend)).as("the warnings").isEmpty();
	}

	/// The other core answers each heartbeat with its public key, so a warning for each one would fill the log.
	@Test
	void readLogs1WarningWhenThePublicKeyOfAnotherCoreComes2Times(@TempDir Path dataDirectory, @TempDir Path backend)
			throws Exception {
		assertThat(warningsOf(ThePublicKeyOfAnotherCore2Times.class, dataDirectory, backend)).as("the warnings")
			.singleElement()
			.asString()
			.contains("public key");
	}

	/// Public, because the recorded log makes it by its name.
	public static final class ThePublicKeyOfTheKeptCoreAgain implements Function<String, List<String>> {

		@Override
		public List<String> apply(String dataDirectory) {
			return logAfter(dataDirectory, TestCoreKey.FIRST, TestCoreKey.FIRST);
		}

	}

	/// Public, because the recorded log makes it by its name.
	public static final class ThePublicKeyOfAnotherCore2Times implements Function<String, List<String>> {

		@Override
		public List<String> apply(String dataDirectory) {
			return logAfter(dataDirectory, TestCoreKey.FIRST, TestCoreKey.OTHER, TestCoreKey.OTHER);
		}

	}

	static Stream<Named<byte[]>> messagesWithoutAPublicKeyOfACore() {
		return Stream.of(Named.of("no byte", new byte[0]), Named.of("a text", "a text".getBytes(UTF_8)),
				Named.of("the JSON value null", "null".getBytes(UTF_8)), Named.of("an empty object", "{}".getBytes(UTF_8)),
				Named.of("another format number", TestCoreKey.FIRST.messageWithFormat(2)),
				Named.of("no public key", "{\"format\": 1}".getBytes(UTF_8)),
				Named.of("an empty public key", TestCoreKey.messageWith(1, "")),
				Named.of("a public key that is no Base64 text", TestCoreKey.messageWith(1, "%%%")),
				Named.of("bytes that are no public key", TestCoreKey.messageWith(1, "AQID")),
				Named.of("a public key for encryption", TestCoreKey.messageWith(1, ENCRYPTION_KEY)));
	}

	/// With such a key, the worker would refuse each message of its real core, until it gets a new data directory.
	@ParameterizedTest(name = "{0}")
	@MethodSource("messagesWithoutAPublicKeyOfACore")
	void readKeepsOnlyTheNextPublicKeyOfACoreWhenAMessageHasNone(byte[] message) {
		KeptCoreKey coreKey = coreKeyOfAStart();

		coreKey.read(message);
		assertThat(coreKey.coreId()).as("the core ID after the message").isNull();

		coreKey.read(TestCoreKey.FIRST.message());
		assertThat(coreKey.coreId()).as("the core ID after the next public key").isEqualTo(TestCoreKey.FIRST.id());
	}

	/// The 2 values are in 1 file, and a clock that went back shows a lost number.
	@Test
	void stateFileKeepsThePublicKeyAndTheLastNumberWhenEachOfThemChanges() {
		MovedClock clock = new MovedClock(Instant.parse("2027-01-02T10:00:00Z"));
		WorkerStateFile state = new WorkerStateFile(tmp);
		HeartbeatNumber number = new HeartbeatNumber(state, clock);
		assertThat(number.next()).as("the first number").isEqualTo(TEN_O_CLOCK);
		new KeptCoreKey(state).read(TestCoreKey.FIRST.message());
		clock.moveTo(Instant.parse("2027-01-02T09:00:00Z"));

		for (int start = 1; start <= 2; start++) {
			WorkerStateFile ofTheNextStart = new WorkerStateFile(tmp);

			assertThat(new HeartbeatNumber(ofTheNextStart, clock).next()).as("the number after start %d", start)
				.isEqualTo(TEN_O_CLOCK + start);
			assertThat(new KeptCoreKey(ofTheNextStart).coreId()).as("the core ID after start %d", start)
				.isEqualTo(TestCoreKey.FIRST.id());
		}
	}

	/// A worker that forgets its core without an error accepts the public key of each other one.
	@Test
	void constructorStopsTheStartAndKeepsTheFileWhenThePublicKeyInItIsCutOff() throws IOException {
		coreKeyOfAStart().read(TestCoreKey.FIRST.message());
		Path file = tmp.resolve("worker.state");
		String content = Files.readString(file);
		String damaged = content.substring(0, content.length() - 10);
		Files.writeString(file, damaged);

		assertThatExceptionOfType(WorkerStateException.class).isThrownBy(() -> new WorkerStateFile(tmp))
			.withMessageContaining(file.toString());

		assertThat(Files.readString(file)).isEqualTo(damaged);
	}

	private KeptCoreKey coreKeyOfAStart() {
		return new KeptCoreKey(new WorkerStateFile(tmp));
	}

	private static List<String> logAfter(String dataDirectory, TestCoreKey... publicKeys) {
		KeptCoreKey coreKey = new KeptCoreKey(new WorkerStateFile(Path.of(dataDirectory)));
		for (TestCoreKey publicKey : publicKeys) {
			coreKey.read(publicKey.message());
		}
		return RecordedLog.lines();
	}

	private static List<String> warningsOf(Class<? extends Function<String, List<String>>> run, Path dataDirectory,
			Path backend) throws Exception {
		return RecordedLog.linesOf(run, dataDirectory.toString(), backend)
			.stream()
			.filter(line -> line.startsWith("WARN ") || line.startsWith("ERROR "))
			.toList();
	}

}
