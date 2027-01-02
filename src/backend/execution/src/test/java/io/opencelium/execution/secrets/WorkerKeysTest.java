package io.opencelium.execution.secrets;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.spec.X509EncodedKeySpec;

import org.junit.jupiter.api.Test;

import io.opencelium.common.transport.WorkerPublicKeys;

import static io.opencelium.execution.testsupport.assertion.SignatureAssertions.isSignatureOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/// A worker needs 1 key pair for the encryption and 1 for the signatures. A reader has only the 2 public keys.
class WorkerKeysTest {

	private static final byte[] MESSAGE = "a message of a worker".getBytes(StandardCharsets.UTF_8);

	private final WorkerKeys keys = WorkerKeys.generate();

	@Test
	void signGivesASignatureThatOnlyThePublicKeyOfThisWorkerAccepts() {
		byte[] signature = keys.sign(MESSAGE);

		assertThat(isSignatureOf(keys.publicKeys().signatureKey(), MESSAGE, signature)).as("with its public key").isTrue();
		assertThat(isSignatureOf(WorkerKeys.generate().publicKeys().signatureKey(), MESSAGE, signature))
			.as("with the public key of another worker")
			.isFalse();
	}

	@Test
	void signGivesASignatureThatIsIncorrectForOtherBytes() {
		byte[] signature = keys.sign(MESSAGE);
		byte[] changed = MESSAGE.clone();
		changed[0]++;

		assertThat(isSignatureOf(keys.publicKeys().signatureKey(), changed, signature)).isFalse();
	}

	@Test
	void publicKeysGivesAnX25519KeyForTheEncryptionAndAnEd25519KeyForTheSignatures() {
		WorkerPublicKeys publicKeys = keys.publicKeys();

		assertThatCode(() -> KeyFactory.getInstance("X25519")
			.generatePublic(new X509EncodedKeySpec(publicKeys.encryptionKey()))).doesNotThrowAnyException();
		assertThatCode(() -> KeyFactory.getInstance("Ed25519")
			.generatePublic(new X509EncodedKeySpec(publicKeys.signatureKey()))).doesNotThrowAnyException();
	}

	@Test
	void generateGives2NewKeyPairsAtEachCall() {
		WorkerKeys others = WorkerKeys.generate();

		assertThat(others.publicKeys().encryptionKey()).isNotEqualTo(keys.publicKeys().encryptionKey());
		assertThat(others.publicKeys().signatureKey()).isNotEqualTo(keys.publicKeys().signatureKey());
	}

}
