package io.opencelium.core.secrets.run;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mapping.MappingException;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.CiphertextPlace;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.JobMessageForm;
import io.opencelium.common.transport.ProxyData;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.common.transport.RunSettings;
import io.opencelium.core.secrets.SecretDecryptionException;
import io.opencelium.core.secrets.keys.WrongKeyException;
import io.opencelium.core.testsupport.OpenedSecrets;
import io.opencelium.core.testsupport.fixture.JobMessageKeys;
import io.opencelium.execution.secrets.OpenedJobMessage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * While the seal makes a job message, it encrypts each secret of the run with the key of that run. The engine finds only
 * ciphertexts in the opened data. A secret that core cannot read or decrypt stops the seal with an exception of its own:
 * a missing secret, a damaged one, and a secret whose data key is damaged. A database without an answer leaves its own
 * exception. The ciphertexts count for the limit of the data at once, so many secrets cannot use the memory of core before
 * the seal examines the full data.
 * <p>
 * The secret storage of the test gives a new array for each read, the same as the one of core.
 */
class RunSecretsTest {

	private static final String RUN = "4f9a0c27d1b84e6fa35c70d21e98b6f3";

	private static final String CONNECTOR = "6f1c2a";

	private static final long NO_LIMIT = Long.MAX_VALUE;

	private final JobMessageKeys keys = JobMessageKeys.generate();

	private final SecretProvider storage = mock(SecretProvider.class);

	/** Each array that the secret storage gave, in the order of the reads. */
	private final List<byte[]> plaintexts = new ArrayList<>();

	@Test
	void sealEncryptsEachSecretWithTheKeyOfTheRunWhenTheDataHasSecrets() {
		String apiKey = aSecret();
		String proxyPassword = aSecret();
		String keptAsText = aSecret();
		SecretReference storedKey = stored(apiKey);
		SecretReference storedPassword = stored(proxyPassword);

		byte[] jobMessage = seal(NO_LIMIT).seal(RUN,
				secrets -> aJobMessage(secrets.encrypt(storedPassword, CiphertextPlace.ofProxyPassword(CONNECTOR)),
						Map.of("apiKey", secrets.encrypt(storedKey, item("apiKey")), "team",
								secrets.encrypt(keptAsText, item("team")))));

		OpenedJobMessage opened = keys.open(jobMessage).orElseThrow();
		assertThat(new String(jsonOf(opened.message()), StandardCharsets.UTF_8)).as("the opened data")
			.doesNotContain(apiKey, proxyPassword, keptAsText);
		assertThat(OpenedSecrets.ofItems(opened, CONNECTOR)).as("the decrypted secrets")
			.isEqualTo(Map.of("apiKey", apiKey, "team", keptAsText));
		assertThat(OpenedSecrets.proxyPasswordOf(opened, CONNECTOR)).as("the decrypted proxy password")
			.isEqualTo(proxyPassword);
	}

	@Test
	void sealZeroesThePlaintextOfTheStorageWhenItEncryptedTheSecret() {
		seal(NO_LIMIT).seal(RUN, oneSecret(stored(aSecret())));

		assertThat(plaintexts).as("the arrays of the secret storage").hasSize(1);
		assertThat(plaintexts.getFirst()).as("the array after the seal").containsOnly(0);
	}

	/**
	 * The exceptions of the secret storage, in this order: the secret does not exist, its ciphertext is changed, its document
	 * lacks a field or has a field of the wrong type, and the wrapped data key of its owner is changed.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(classes = { IllegalStateException.class, SecretDecryptionException.class, MappingException.class,
			WrongKeyException.class })
	void sealThrowsSecretNotReadableExceptionWhenTheStorageCannotReadOrDecryptTheSecret(
			Class<? extends RuntimeException> failure) {
		String readable = aSecret();
		SecretReference first = stored(readable);
		SecretReference notReadable = aReference();
		given(storage.read(notReadable)).willThrow(failure);

		assertThatExceptionOfType(SecretNotReadableException.class)
			.isThrownBy(() -> seal(NO_LIMIT).seal(RUN,
					secrets -> aJobMessage(null, Map.of("apiKey", secrets.encrypt(first, item("apiKey")), "team",
							secrets.encrypt(notReadable, item("team"))))))
			.satisfies(refused -> assertThat(refused).hasMessageNotContaining(readable));
	}

	/** A database without an answer is no reason of the run, and the next start can be successful. */
	@Test
	void sealThrowsTheExceptionOfTheStorageWhenTheDatabaseDoesNotAnswer() {
		SecretReference secret = aReference();
		DataAccessResourceFailureException failure = new DataAccessResourceFailureException("No answer.");
		given(storage.read(secret)).willThrow(failure);

		assertThatThrownBy(() -> seal(NO_LIMIT).seal(RUN, oneSecret(secret))).isSameAs(failure);
	}

	/** Each ciphertext has more than 5,000 characters, so the second one goes above the limit. */
	@Test
	void sealReadsNoFurtherSecretWhenTheCiphertextsAreAboveTheLimit() {
		String secret = "x".repeat(4_000);
		SecretReference second = stored(secret);
		SecretReference third = stored(secret);

		assertThatExceptionOfType(JobMessageTooLargeException.class).isThrownBy(() -> seal(8_000).seal(RUN,
				secrets -> {
					String ofTheText = secrets.encrypt(secret, item("first"));
					String ofTheSecond = secrets.encrypt(second, item("second"));
					return aJobMessage(null, Map.of("first", ofTheText, "second", ofTheSecond, "third",
							secrets.encrypt(third, item("third"))));
				}));

		assertThat(plaintexts).as("the secrets that the storage gave").hasSize(1);
	}

	/** The data has the ciphertext, so a ciphertext that counts 2 times would refuse the data at the limit. */
	@Test
	void sealThrowsJobMessageTooLargeExceptionOnlyWhenTheDataWithItsCiphertextIsAboveTheLimit() {
		Function<RunSecrets, JobMessage> data = oneSecret(stored("x".repeat(4_000)));
		int size = jsonOf(keys.open(seal(NO_LIMIT).seal(RUN, data)).orElseThrow().message()).length;

		assertThat(keys.open(seal(size).seal(RUN, data))).as("the job message at the limit").isPresent();
		assertThatExceptionOfType(JobMessageTooLargeException.class)
			.isThrownBy(() -> seal(size - 1).seal(RUN, data));
	}

	private JobMessageSeal seal(long maxDataBytes) {
		return new JobMessageSeal(keys::ofTheEngine, keys::ofTheCore, storage, maxDataBytes);
	}

	private static String aSecret() {
		return "Pw-" + UUID.randomUUID();
	}

	/** Keeps the secret in the secret storage. */
	private SecretReference stored(String secret) {
		SecretReference reference = aReference();
		given(storage.read(reference)).willAnswer(_ -> {
			byte[] plaintext = secret.getBytes(StandardCharsets.UTF_8);
			plaintexts.add(plaintext);
			return plaintext;
		});
		return reference;
	}

	private static SecretReference aReference() {
		return new SecretReference(TenantId.of("acme"), UUID.randomUUID().toString());
	}

	private static CiphertextPlace item(String name) {
		return CiphertextPlace.ofItem(CONNECTOR, name);
	}

	private static Function<RunSecrets, JobMessage> oneSecret(SecretReference secret) {
		return secrets -> aJobMessage(null, Map.of("apiKey", secrets.encrypt(secret, item("apiKey"))));
	}

	/** The data of a run with 1 connector, which has a proxy. */
	private static JobMessage aJobMessage(String proxyPassword, Map<String, String> secrets) {
		ConnectorData connector = new ConnectorData(List.of(), List.of(), Map.of(), Set.of(), 30, true,
				new ProxyData("http://proxy.acme.com:3128", "oc-proxy", proxyPassword, List.of()), null, List.of(),
				secrets);
		return new JobMessage(RUN, TenantId.of("acme"), "user", Instant.parse("2030-01-02T03:00:00Z"), Map.of(),
				List.of(), Map.of(CONNECTOR, connector), Map.of(), Map.of(), null,
				new RunSettings("Europe/Berlin", 86_400, false),
				new RunLimits(20, 5, 1000, 500, 5, 10_000, 5, 128, 24, 3), null);
	}

	private static byte[] jsonOf(JobMessage message) {
		ByteArrayOutputStream json = new ByteArrayOutputStream();
		try {
			JobMessageForm.write(message, json);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return json.toByteArray();
	}

}
