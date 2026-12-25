package io.opencelium.execution.secrets;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.stream.Stream;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.transport.CiphertextPlace;
import io.opencelium.execution.testsupport.fixture.SealedJobMessages;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A secret of a run decrypts only with the key of the run, for the same run and at the same place. Each other text and each
 * other key, run or place gives a {@link GeneralSecurityException}, so the engine never sends a request with an incorrect
 * secret.
 */
class RunSecretCipherTest {

	private static final String RUN = SealedJobMessages.RUN;

	private static final CiphertextPlace PLACE = new CiphertextPlace("place-1");

	private static final byte[] SECRET = utf8("Pw-4711-0815");

	private final SecretKey key = newKey();

	@ParameterizedTest(name = "{0}")
	@MethodSource("secrets")
	void decryptGivesTheSecretWhenTheKeyTheRunAndThePlaceAreTheOnesOfTheEncryption(byte[] secret)
			throws GeneralSecurityException {
		String ciphertext = RunSecretCipher.encrypt(key, RUN, PLACE, secret.clone());

		assertArrayEquals(secret, RunSecretCipher.decrypt(key, RUN, PLACE, ciphertext));
	}

	static Stream<Named<byte[]>> secrets() {
		return Stream.of(Named.of("no character", new byte[0]),
				Named.of("characters outside ASCII", utf8("Größe 日本 🚀\n")),
				Named.of("bytes that are no text", new byte[] { 0, -1, -128, 127, 0 }));
	}

	/** Core counts a secret for the limit of the data before it knows the ciphertext. */
	@ParameterizedTest(name = "{0} bytes")
	@CsvSource({ "0, 40", "1, 40", "2, 40", "3, 44", "4000, 5372" })
	void lengthOfGivesTheLengthOfTheCiphertextWhenTheSecretHasTheNumberOfBytes(int bytes, int characters) {
		assertEquals(characters, RunSecretCipher.lengthOf(bytes));
		assertEquals(characters, RunSecretCipher.encrypt(key, RUN, PLACE, new byte[bytes]).length());
	}

	/** With equal ciphertexts, a person could see that 2 connectors have the same password. */
	@Test
	void encryptGivesAnotherCiphertextWhenTheSecretIsTheSame() {
		assertNotEquals(encrypted(), encrypted());
	}

	@Test
	void decryptThrowsGeneralSecurityExceptionWhenTheKeyTheRunOrThePlaceIsAnotherOne() throws GeneralSecurityException {
		String ciphertext = encrypted();
		assertArrayEquals(SECRET, RunSecretCipher.decrypt(key, RUN, PLACE, ciphertext));

		assertThrows(GeneralSecurityException.class, () -> RunSecretCipher.decrypt(newKey(), RUN, PLACE, ciphertext),
				"another key");
		assertThrows(GeneralSecurityException.class,
				() -> RunSecretCipher.decrypt(key, "b07e51d93c6a4f28906d1ef47ac2583b", PLACE, ciphertext), "another run");
		assertThrows(GeneralSecurityException.class,
				() -> RunSecretCipher.decrypt(key, RUN, new CiphertextPlace("place-2"), ciphertext), "another place");
	}

	/** The last 4 characters stay as they are: some of their bits, and the characters that fill the text, hold no data. */
	@Test
	void decryptThrowsGeneralSecurityExceptionWhenTheCiphertextIsChangedOrCut() {
		String ciphertext = encrypted();

		for (int index = 0; index < ciphertext.length() - 4; index++) {
			char another = ciphertext.charAt(index) == 'A' ? 'B' : 'A';
			assertRefused(ciphertext.substring(0, index) + another + ciphertext.substring(index + 1),
					"a change of character " + index);
			assertRefused(ciphertext.substring(0, index), "the first " + index + " characters");
		}
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "Pw-4711-0815", "no Base64!", "=", "Größe" })
	void decryptThrowsGeneralSecurityExceptionWhenTheTextIsNoCiphertext(String text) {
		assertRefused(text, text);
	}

	private void assertRefused(String ciphertext, String description) {
		assertThrows(GeneralSecurityException.class, () -> RunSecretCipher.decrypt(key, RUN, PLACE, ciphertext),
				description);
	}

	private String encrypted() {
		return RunSecretCipher.encrypt(key, RUN, PLACE, SECRET.clone());
	}

	private static SecretKey newKey() {
		return new SecretKeySpec(SealedJobMessages.newRunKey(), "AES");
	}

	private static byte[] utf8(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

}
