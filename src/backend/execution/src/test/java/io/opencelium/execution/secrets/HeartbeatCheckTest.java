package io.opencelium.execution.secrets;

import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.Heartbeat;
import io.opencelium.common.transport.HeartbeatMessage;
import io.opencelium.common.transport.WorkerPublicKeys;
import io.opencelium.execution.testsupport.fixture.TestCoreKey;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/// Each person with the broker login can send bytes to core. Core takes a heartbeat only with a proof of the private key that
/// belongs to its public key, and only with correct values.
class HeartbeatCheckTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final int LARGEST_HEARTBEAT = 8 * 1024;

	private static final int LENGTH_OF_THE_LABEL = "opencelium-heartbeat".length();

	private static final long NUMBER = 1_798_884_000_000L;

	private static final WorkerKeys KEYS = WorkerKeys.generate();

	private static final WorkerKeys OTHER_KEYS = WorkerKeys.generate();

	@Test
	void heartbeatInGivesEachFieldWhenTheProofIsCorrect() {
		Heartbeat sent = new Heartbeat("Größe \"7\" 🚀", "1.2.0", KEYS.publicKeys(), NUMBER, null);

		Optional<Heartbeat> received = HeartbeatCheck.heartbeatIn(HeartbeatMessage.write(sent, KEYS::sign));

		assertThat(received).get().usingRecursiveComparison().isEqualTo(sent);
	}

	static Stream<Named<String>> correctNames() {
		return Stream.of(Named.of("1 character", "w"), Named.of("255 characters", "n".repeat(255)),
				Named.of("255 characters with 2 parts each in Java", "🚀".repeat(255)),
				Named.of("spaces inside", "Worker 1 (München)"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("correctNames")
	void heartbeatInGivesTheHeartbeatWhenTheNameIsCorrect(String name) {
		assertThat(HeartbeatCheck.heartbeatIn(heartbeatWith(name))).map(Heartbeat::name).contains(name);
	}

	static Stream<Named<String>> incorrectNames() {
		return Stream.of(Named.of("no character", ""), Named.of("256 characters", "n".repeat(256)),
				Named.of("256 characters with 2 parts each in Java", "🚀".repeat(256)),
				Named.of("a space at the start", " worker"), Named.of("a space at the end", "worker "),
				Named.of("only a space", " "), Named.of("a line feed", "wor\nker"),
				Named.of("the control character 7", "wor\u0007ker"),
				Named.of("the control character 127", "wor\u007fker"),
				Named.of("an invisible character at the end", "worker-1\u200b"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectNames")
	void heartbeatInGivesNothingWhenTheWorkerSignedAnIncorrectName(String name) {
		assertThat(HeartbeatCheck.heartbeatIn(heartbeatWith(name))).isEmpty();
	}

	static Stream<Named<Consumer<ObjectNode>>> changes() {
		return Stream.of(Named.of("another name", json -> json.put("name", "worker-2")),
				Named.of("another version", json -> json.put("version", "1.2.1")),
				Named.of("a higher number", json -> json.put("number", NUMBER + 1)),
				Named.of("another format number", json -> json.put("format", 2)),
				Named.of("the encryption key of another worker",
						json -> json.put("encryptionKey", OTHER_KEYS.publicKeys().encryptionKey())),
				Named.of("the signature key of another worker",
						json -> json.put("signatureKey", OTHER_KEYS.publicKeys().signatureKey())),
				Named.of("the 2 public keys of another worker",
						json -> json.put("encryptionKey", OTHER_KEYS.publicKeys().encryptionKey())
							.put("signatureKey", OTHER_KEYS.publicKeys().signatureKey())),
				Named.of("an empty signature", json -> json.put("signature", new byte[0])),
				Named.of("a signature of zeros", json -> json.put("signature", new byte[64])),
				Named.of("a signature that is no Base64 text", json -> json.put("signature", "%%%")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("changes")
	void heartbeatInGivesNothingWhenSomebodyChangedTheHeartbeat(Consumer<ObjectNode> change) {
		assertThat(HeartbeatCheck.heartbeatIn(changed(heartbeatWith("worker-1"), change))).isEmpty();
	}

	/// Core shows an added worker as `online` only with its own core ID, so nobody else can set it, change it or take it away.
	@Test
	void heartbeatInGivesTheCoreIdOnlyAsTheWorkerSignedIt() {
		byte[] message = HeartbeatMessage.write(
				new Heartbeat("worker-1", "1.2.0", KEYS.publicKeys(), NUMBER, TestCoreKey.FIRST.id()), KEYS::sign);

		assertThat(HeartbeatCheck.heartbeatIn(message)).as("the heartbeat of the worker")
			.map(Heartbeat::coreId)
			.contains(TestCoreKey.FIRST.id());
		assertThat(HeartbeatCheck.heartbeatIn(changed(message, json -> json.put("coreId", TestCoreKey.OTHER.id()))))
			.as("with the ID of another core")
			.isEmpty();
		assertThat(HeartbeatCheck.heartbeatIn(changed(message, json -> json.remove("coreId")))).as("without its core ID")
			.isEmpty();
		assertThat(HeartbeatCheck
			.heartbeatIn(changed(heartbeatWith("worker-1"), json -> json.put("coreId", TestCoreKey.FIRST.id()))))
			.as("with a core ID that the worker did not sign")
			.isEmpty();
	}

	static Stream<Named<String>> incorrectCoreIds() {
		String coreId = TestCoreKey.FIRST.id();
		return Stream.of(Named.of("no character", ""), Named.of("4 characters", "c0de"),
				Named.of("65 characters", coreId + "0"),
				Named.of("64 characters with upper-case letters", coreId.toUpperCase(Locale.ROOT)),
				Named.of("64 characters with a letter that is not hexadecimal", coreId.replace('f', 'g')));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectCoreIds")
	void heartbeatInGivesNothingWhenTheWorkerSignedAnIncorrectCoreId(String coreId) {
		Heartbeat heartbeat = new Heartbeat("worker-1", "1.2.0", KEYS.publicKeys(), NUMBER, coreId);

		assertThat(HeartbeatCheck.heartbeatIn(HeartbeatMessage.write(heartbeat, KEYS::sign))).isEmpty();
	}

	/// Java writes a question mark into the signed bytes for half of a character, so the 2 names have the same signature.
	@Test
	void heartbeatInGivesNothingWhenHalfOfACharacterReplacedAQuestionMarkInTheName() {
		String message = new String(heartbeatWith("wor?ker"), UTF_8).replace("wor?ker", "wor\\uD83Dker");

		assertThat(HeartbeatCheck.heartbeatIn(message.getBytes(UTF_8))).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "format", "name", "version", "encryptionKey", "signatureKey", "number", "signature" })
	void heartbeatInGivesNothingWhenAFieldIsMissingOrNull(String field) {
		byte[] message = heartbeatWith("worker-1");

		assertThat(HeartbeatCheck.heartbeatIn(changed(message, json -> json.remove(field)))).as("without the field")
			.isEmpty();
		assertThat(HeartbeatCheck.heartbeatIn(changed(message, json -> json.putNull(field)))).as("with the value null")
			.isEmpty();
	}

	@Test
	void heartbeatInGivesNothingWhenAnotherSenderSignedWithItsOwnPrivateKey() {
		Heartbeat heartbeat = new Heartbeat("worker-1", "1.2.0", KEYS.publicKeys(), NUMBER, null);

		assertThat(HeartbeatCheck.heartbeatIn(HeartbeatMessage.write(heartbeat, OTHER_KEYS::sign))).isEmpty();
	}

	/// The label keeps a signature of another message of the worker from being a proof of a heartbeat.
	@Test
	void heartbeatInGivesNothingWhenTheWorkerSignedTheFieldsWithoutTheLabel() {
		Heartbeat heartbeat = new Heartbeat("worker-1", "1.2.0", KEYS.publicKeys(), NUMBER, null);

		byte[] message = HeartbeatMessage.write(heartbeat,
				signed -> KEYS.sign(Arrays.copyOfRange(signed, LENGTH_OF_THE_LABEL, signed.length)));

		assertThat(HeartbeatCheck.heartbeatIn(message)).isEmpty();
	}

	static Stream<Named<WorkerPublicKeys>> incorrectKeys() {
		byte[] encryptionKey = KEYS.publicKeys().encryptionKey();
		byte[] signatureKey = KEYS.publicKeys().signatureKey();
		return Stream.of(Named.of("bytes that are no encryption key", new WorkerPublicKeys(new byte[] { 1, 2, 3 }, signatureKey)),
				Named.of("a signature key as the encryption key", new WorkerPublicKeys(signatureKey, signatureKey)),
				Named.of("bytes that are no signature key", new WorkerPublicKeys(encryptionKey, new byte[] { 1, 2, 3 })),
				Named.of("an encryption key as the signature key", new WorkerPublicKeys(encryptionKey, encryptionKey)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectKeys")
	void heartbeatInGivesNothingWhenAPublicKeyIsIncorrect(WorkerPublicKeys keys) {
		Heartbeat heartbeat = new Heartbeat("worker-1", "1.2.0", keys, NUMBER, null);

		assertThat(HeartbeatCheck.heartbeatIn(HeartbeatMessage.write(heartbeat, KEYS::sign))).isEmpty();
	}

	static Stream<Named<byte[]>> otherMessages() {
		byte[] heartbeat = heartbeatWith("worker-1");
		return Stream.of(Named.of("no byte", new byte[0]), Named.of("text", "a text".getBytes(UTF_8)),
				Named.of("the first half of a heartbeat", Arrays.copyOf(heartbeat, heartbeat.length / 2)),
				Named.of("the JSON value null", "null".getBytes(UTF_8)), Named.of("an empty array", "[]".getBytes(UTF_8)),
				Named.of("an empty object", "{}".getBytes(UTF_8)),
				Named.of("8,000 open arrays", "[".repeat(8_000).getBytes(UTF_8)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("otherMessages")
	void heartbeatInGivesNothingWhenTheMessageIsNoHeartbeat(byte[] message) {
		assertThat(HeartbeatCheck.heartbeatIn(message)).isEmpty();
	}

	/// Spaces after the JSON object change no value and no proof, so only the size can be the reason.
	@Test
	void heartbeatInGivesNothingOnlyWhenTheHeartbeatIsAbove8Kb() {
		byte[] message = heartbeatWith("worker-1");

		assertThat(HeartbeatCheck.heartbeatIn(withSpacesTo(LARGEST_HEARTBEAT, message))).as("with 8 KB").isPresent();
		assertThat(HeartbeatCheck.heartbeatIn(withSpacesTo(LARGEST_HEARTBEAT + 1, message))).as("with 8 KB and 1 byte")
			.isEmpty();
	}

	private static byte[] heartbeatWith(String name) {
		return HeartbeatMessage.write(new Heartbeat(name, "1.2.0", KEYS.publicKeys(), NUMBER, null), KEYS::sign);
	}

	private static byte[] changed(byte[] message, Consumer<ObjectNode> change) {
		try {
			ObjectNode json = (ObjectNode) JSON.readTree(message);
			change.accept(json);
			return JSON.writeValueAsBytes(json);
		}
		catch (IOException ex) {
			throw new AssertionError("The message is no JSON object.", ex);
		}
	}

	private static byte[] withSpacesTo(int size, byte[] message) {
		byte[] larger = Arrays.copyOf(message, size);
		Arrays.fill(larger, message.length, size, (byte) ' ');
		return larger;
	}

}
