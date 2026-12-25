package io.opencelium.core.secrets.keys;

import java.security.SecureRandom;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.testsupport.Bytes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class JobMessageKeyCipherTest {

	private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");

	private final JobMessageKeyCipher cipher = new JobMessageKeyCipher();

	private final byte[] systemDek = randomBytes(32);

	@ParameterizedTest
	@EnumSource
	void encryptShowsNoPrivateKeyWhenItMakesTheDocument(JobMessageKeyPurpose purpose) {
		JobMessageKeyPair keyPair = JobMessageKeyPair.generate(purpose, 1);
		byte[] privateKey = Bytes.of(keyPair.privateKey());

		EncryptedJobMessageKey stored = cipher.encrypt(systemDek, keyPair, NOW);

		assertThat(stored.purpose()).isEqualTo(purpose);
		assertThat(stored.version()).isEqualTo(1);
		assertThat(stored.createdAt()).isEqualTo(NOW);
		assertThat(Bytes.contains(stored.ciphertext(), privateKey)).as("private key in the ciphertext").isFalse();
		assertThat(Bytes.contains(stored.publicKey(), privateKey)).as("private key in the public key").isFalse();
	}

	@Test
	void encryptUsesANewIvWhenItRunsTwice() {
		JobMessageKeyPair keyPair = JobMessageKeyPair.generate(JobMessageKeyPurpose.ENGINE, 1);

		EncryptedJobMessageKey first = cipher.encrypt(systemDek, keyPair, NOW);
		EncryptedJobMessageKey second = cipher.encrypt(systemDek, keyPair, NOW);

		assertThat(first.iv()).hasSize(12).isNotEqualTo(second.iv());
		assertThat(first.ciphertext()).isNotEqualTo(second.ciphertext());
	}

	@ParameterizedTest
	@EnumSource
	void decryptGivesTheKeyPairWhenTheSystemDekIsTheSame(JobMessageKeyPurpose purpose) {
		JobMessageKeyPair keyPair = JobMessageKeyPair.generate(purpose, 1);

		JobMessageKeyPair decrypted = cipher.decrypt(systemDek, cipher.encrypt(systemDek, keyPair, NOW));

		assertThat(Bytes.of(decrypted.privateKey())).isEqualTo(Bytes.of(keyPair.privateKey()));
		assertThat(decrypted.publicKey()).isEqualTo(keyPair.publicKey());
	}

	@Test
	void decryptStopsWhenTheSystemDekIsDifferent() {
		EncryptedJobMessageKey stored = encrypted(JobMessageKeyPurpose.ENGINE);

		assertThatExceptionOfType(WrongKeyException.class).isThrownBy(() -> cipher.decrypt(randomBytes(32), stored));
	}

	@Test
	void decryptStopsWhenThePurposeIsDifferent() {
		EncryptedJobMessageKey stored = encrypted(JobMessageKeyPurpose.ENGINE);
		var otherPurpose = new EncryptedJobMessageKey(stored.id(), JobMessageKeyPurpose.SIGNATURE, stored.version(),
				stored.publicKey(), stored.iv(), stored.ciphertext(), stored.createdAt());

		assertThatExceptionOfType(WrongKeyException.class).isThrownBy(() -> cipher.decrypt(systemDek, otherPurpose));
	}

	@Test
	void decryptStopsWhenTheVersionIsDifferent() {
		EncryptedJobMessageKey stored = encrypted(JobMessageKeyPurpose.ENGINE);
		var otherVersion = new EncryptedJobMessageKey(stored.id(), stored.purpose(), 2, stored.publicKey(), stored.iv(),
				stored.ciphertext(), stored.createdAt());

		assertThatExceptionOfType(WrongKeyException.class).isThrownBy(() -> cipher.decrypt(systemDek, otherVersion));
	}

	/** The private key signs, so a replaced public key would make each job message of core wrong for the engine. */
	@Test
	void decryptStopsWhenThePublicKeyIsOfAnotherKeyPair() {
		EncryptedJobMessageKey stored = encrypted(JobMessageKeyPurpose.SIGNATURE);
		var otherPublicKey = new EncryptedJobMessageKey(stored.id(), stored.purpose(), stored.version(),
				encrypted(JobMessageKeyPurpose.SIGNATURE).publicKey(), stored.iv(), stored.ciphertext(),
				stored.createdAt());

		assertThatExceptionOfType(WrongKeyException.class).isThrownBy(() -> cipher.decrypt(systemDek, otherPublicKey));
	}

	@Test
	void decryptStopsWhenTheCiphertextIsChanged() {
		EncryptedJobMessageKey stored = encrypted(JobMessageKeyPurpose.ENGINE);
		byte[] changed = stored.ciphertext().clone();
		changed[0] ^= 1;
		var tampered = new EncryptedJobMessageKey(stored.id(), stored.purpose(), stored.version(), stored.publicKey(),
				stored.iv(), changed, stored.createdAt());

		assertThatExceptionOfType(WrongKeyException.class).isThrownBy(() -> cipher.decrypt(systemDek, tampered));
	}

	@ParameterizedTest
	@ValueSource(strings = { "publicKey", "iv", "ciphertext" })
	void decryptNamesTheFieldWhenTheDocumentLacksIt(String field) {
		EncryptedJobMessageKey stored = encrypted(JobMessageKeyPurpose.ENGINE);
		var damaged = new EncryptedJobMessageKey("id-1", stored.purpose(), stored.version(),
				"publicKey".equals(field) ? null : stored.publicKey(), "iv".equals(field) ? null : stored.iv(),
				"ciphertext".equals(field) ? null : stored.ciphertext(), stored.createdAt());

		assertThatIllegalArgumentException().isThrownBy(() -> cipher.decrypt(systemDek, damaged))
				.withMessageContaining("id-1").withMessageContaining("damaged").withMessageContaining("its " + field);
	}

	/** The document of a new key pair, encrypted with the system data key of the test. */
	private EncryptedJobMessageKey encrypted(JobMessageKeyPurpose purpose) {
		return cipher.encrypt(systemDek, JobMessageKeyPair.generate(purpose, 1), NOW);
	}

	private static byte[] randomBytes(int length) {
		byte[] bytes = new byte[length];
		new SecureRandom().nextBytes(bytes);
		return bytes;
	}

}
