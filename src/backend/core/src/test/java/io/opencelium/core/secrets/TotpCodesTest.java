package io.opencelium.core.secrets;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A TOTP code is the code of RFC 6238 with HMAC-SHA1, 6 digits and a time step of 30 seconds from the start of the
 * epoch. Core accepts the code of the time step of the instant and of the 1 time step before and after it, and gives
 * the time step of the code. The TOTP secret of the tests is the one of the test vectors of RFC 6238 for SHA-1, the
 * ASCII text {@code 12345678901234567890}. The codes of the vectors are the last 6 digits of their 8-digit codes; the
 * codes of the single time steps are the 6-digit test values of RFC 4226 for the same secret, with the time step as
 * the counter. The secret provider of the test keeps each plaintext in memory and remembers each array that it gives.
 */
class TotpCodesTest {

	private static final byte[] RFC_SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

	/** The instant 10 seconds into the time step 5, which starts at the second 150 of the epoch. */
	private static final Instant IN_STEP_5 = Instant.ofEpochSecond(160);

	private static final String CODE_OF_STEP_3 = "969429";

	private static final String CODE_OF_STEP_4 = "338314";

	private static final String CODE_OF_STEP_5 = "254676";

	private static final String CODE_OF_STEP_6 = "287922";

	private static final String CODE_OF_STEP_7 = "162583";

	private final RememberingSecretProvider provider = new RememberingSecretProvider();

	private final SecretReference secret = provider.store(TenantId.SELF_HOST, RFC_SECRET.clone());

	private final TotpCodes totpCodes = new TotpCodes(provider);

	@ParameterizedTest
	@CsvSource({ "59, 287082, 1", "1111111109, 081804, 37037036", "1111111111, 050471, 37037037",
			"1234567890, 005924, 41152263", "2000000000, 279037, 66666666", "20000000000, 353130, 666666666" })
	void acceptedTimeStepGivesTheTimeStepOfTheInstantWhenTheCodeIsTheRfc6238CodeOfTheInstant(long epochSecond,
			String code, long timeStep) {
		OptionalLong accepted = totpCodes.acceptedTimeStep(secret, code, Instant.ofEpochSecond(epochSecond));

		assertThat(accepted).hasValue(timeStep);
	}

	@Test
	void acceptedTimeStepGivesTheTimeStepBeforeWhenTheCodeIsTheCodeOfTheTimeStepBefore() {
		assertThat(totpCodes.acceptedTimeStep(secret, CODE_OF_STEP_4, IN_STEP_5)).hasValue(4);
	}

	@Test
	void acceptedTimeStepGivesTheTimeStepAfterWhenTheCodeIsTheCodeOfTheTimeStepAfter() {
		assertThat(totpCodes.acceptedTimeStep(secret, CODE_OF_STEP_6, IN_STEP_5)).hasValue(6);
	}

	@Test
	void acceptedTimeStepGivesNothingWhenTheCodeIsTheCodeOfTwoTimeStepsBefore() {
		assertThat(totpCodes.acceptedTimeStep(secret, CODE_OF_STEP_3, IN_STEP_5)).isEmpty();
	}

	@Test
	void acceptedTimeStepGivesNothingWhenTheCodeIsTheCodeOfTwoTimeStepsAfter() {
		assertThat(totpCodes.acceptedTimeStep(secret, CODE_OF_STEP_7, IN_STEP_5)).isEmpty();
	}

	@Test
	void acceptedTimeStepGivesNothingWhenTheCodeIsTheCodeOfNoTimeStepOfTheWindow() {
		assertThat(totpCodes.acceptedTimeStep(secret, "123456", IN_STEP_5)).isEmpty();
	}

	/**
	 * Each text is not 6 digits. {@code 0254676} and {@code 2546760} hold the code of the time step of the instant with
	 * 1 more digit; the first has the value of that code as a number.
	 */
	@ParameterizedTest
	@ValueSource(strings = { "", "25467", "0254676", "2546760", "25467a", "abcdef" })
	void acceptedTimeStepGivesNothingWhenTheCodeIsNotSixDigits(String code) {
		assertThat(totpCodes.acceptedTimeStep(secret, code, IN_STEP_5)).isEmpty();
	}

	@Test
	void acceptedTimeStepZeroesThePlaintextOfTheTotpSecretWhenTheCodeIsCorrect() {
		OptionalLong accepted = totpCodes.acceptedTimeStep(secret, CODE_OF_STEP_5, IN_STEP_5);

		assertThat(accepted).hasValue(5);
		assertThat(provider.given).as("the plaintexts that the secret provider gave").isNotEmpty()
			.allSatisfy(plaintext -> assertThat(plaintext).containsOnly(0));
	}

	@Test
	void acceptedTimeStepZeroesThePlaintextOfTheTotpSecretWhenTheCodeIsWrong() {
		OptionalLong accepted = totpCodes.acceptedTimeStep(secret, "123456", IN_STEP_5);

		assertThat(accepted).isEmpty();
		assertThat(provider.given).as("the plaintexts that the secret provider gave").isNotEmpty()
			.allSatisfy(plaintext -> assertThat(plaintext).containsOnly(0));
	}

	/**
	 * A secret provider that keeps a copy of each plaintext in memory, gives a new copy at each read, and remembers
	 * each copy that it gave, so that a test can see whether the caller zeroed it.
	 */
	private static final class RememberingSecretProvider implements SecretProvider {

		private final Map<SecretReference, byte[]> kept = new LinkedHashMap<>();

		private final List<byte[]> given = new ArrayList<>();

		@Override
		public SecretReference store(TenantId owner, byte[] plaintext) {
			var reference = new SecretReference(owner, UUID.randomUUID().toString());
			kept.put(reference, plaintext.clone());
			return reference;
		}

		@Override
		public byte[] read(SecretReference reference) {
			byte[] plaintext = kept.get(reference);
			if (plaintext == null) {
				throw new IllegalStateException("The secret " + reference + " does not exist.");
			}
			byte[] copy = plaintext.clone();
			given.add(copy);
			return copy;
		}

		@Override
		public void delete(SecretReference reference) {
			kept.remove(reference);
		}

	}

}
