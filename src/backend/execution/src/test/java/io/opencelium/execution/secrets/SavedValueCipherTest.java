package io.opencelium.execution.secrets;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.testsupport.fixture.SealedJobMessages;
import io.opencelium.execution.testsupport.fixture.WorkingFileCopy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/// The test decrypts with its own code, so it also holds the form of the bytes: [WorkingFileCopy#decrypt] has it.
class SavedValueCipherTest {

	private static final String RUN = "4f9a0c27d1b84e6fa35c70d21e98b6f3";

	private static final String TITLE = "Ticket 4711: no power in room 12 €";

	private final byte[] runKey = SealedJobMessages.newRunKey();

	private final SavedValueCipher cipher = new SavedValueCipher(RUN, new RunKey(runKey.clone()));

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "9001", TITLE })
	void encryptGivesBytesThatTheKeyOfTheRunDecryptsWhenTheValueIsAText(String value) {
		byte[] encrypted = cipher.encrypt(7, bytesOf(value));

		assertEquals(Optional.of(value), WorkingFileCopy.decrypt(encrypted, runKey, RUN, 7));
	}

	@Test
	void encryptGivesBytesWithoutTheTextWhenTheValueIsATitle() {
		byte[] encrypted = cipher.encrypt(7, bytesOf(TITLE));

		assertFalse(new String(encrypted, StandardCharsets.ISO_8859_1).contains("Ticket"), "the title in the bytes");
	}

	/// A person who can write the file must not give a later step the value of another step or of another run.
	@ParameterizedTest(name = "run {0}, step {1}")
	@CsvSource({ "4f9a0c27d1b84e6fa35c70d21e98b6f3, 8", "4f9a0c27d1b84e6fa35c70d21e98b6f3, 0",
			"5a0b1d38e2c95f70b46d81e32fa9c704, 7" })
	void encryptGivesBytesThatDoNotDecryptWhenTheRunOrTheStepIsAnotherOne(String run, long step) {
		byte[] encrypted = cipher.encrypt(7, bytesOf(TITLE));

		assertEquals(Optional.empty(), WorkingFileCopy.decrypt(encrypted, runKey, run, step));
	}

	@Test
	void encryptGivesBytesThatDoNotDecryptWhenTheKeyIsTheOneOfAnotherRun() {
		byte[] encrypted = cipher.encrypt(7, bytesOf(TITLE));

		assertEquals(Optional.empty(), WorkingFileCopy.decrypt(encrypted, SealedJobMessages.newRunKey(), RUN, 7));
	}

	/// AES-GCM protects nothing when 2 values have the same initialization vector.
	@Test
	void encryptUsesAnotherInitializationVectorEachTimeWhenTheStepAndTheValueAreTheSame() {
		assertEquals(1000,
				IntStream.range(0, 1000)
					.mapToObj(_ -> Arrays.toString(Arrays.copyOf(cipher.encrypt(7, bytesOf("9001")), 12)))
					.collect(Collectors.toSet())
					.size());
	}

	/// The end of the run zeroes the key, and a node with a late answer must not use the zeroes as a key.
	@Test
	void encryptFailsWhenTheKeyOfTheRunIsClosed() {
		RunKey closed = new RunKey(SealedJobMessages.newRunKey());
		closed.close();

		IllegalStateException refused = assertThrows(IllegalStateException.class,
				() -> new SavedValueCipher(RUN, closed).encrypt(7, bytesOf(TITLE)));

		assertTrue(refused.getMessage().contains("closed"), refused.getMessage());
	}

	private static byte[] bytesOf(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

}
