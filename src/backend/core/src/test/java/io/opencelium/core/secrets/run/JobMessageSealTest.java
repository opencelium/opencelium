package io.opencelium.core.secrets.run;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.JobMessageForm;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.common.transport.RunSettings;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.JobMessageChanges;
import io.opencelium.execution.secrets.EngineKeys;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * Core makes the bytes of a job message for 1 engine: only the engine with the private key opens them, and only when it
 * has the public key of this core. Each call makes a new key for the run. The bytes show the format number and the run ID,
 * and no part of the data and no key.
 */
class JobMessageSealTest {

	private static final String RUN = "4f9a0c27d1b84e6fa35c70d21e98b6f3";

	private static final String NEXT_RUN = "b07e51d93c6a4f28906d1ef47ac2583b";

	private static final String URL = "https://api.example.com/tickets";

	private final KeyPair engine = newKeyPair("X25519");

	private final KeyPair core = newKeyPair("Ed25519");

	private final JobMessageSeal seal = new JobMessageSeal(engine::getPublic, core::getPrivate);

	private final JobMessageOpen jobMessages = open(engine, core);

	@Test
	void sealGivesBytesThatTheEngineOpensWhenItHasTheKeys() {
		JobMessage message = aJobMessage(RUN, URL);

		OpenedJobMessage opened = jobMessages.open(seal.seal(message)).orElseThrow();

		assertThat(opened.message()).isEqualTo(message);
		assertThat(keyOf(opened)).as("the key of the run, with 256 bits").hasSize(32);
	}

	@Test
	void sealGivesAnotherKeyAndOtherBytesWhenTheWorkflowRunsAgain() {
		byte[] first = seal.seal(aJobMessage(RUN, URL));
		byte[] second = seal.seal(aJobMessage(NEXT_RUN, URL));
		byte[] sameRun = seal.seal(aJobMessage(RUN, URL));

		assertThat(first).as("the bytes").isNotEqualTo(second).isNotEqualTo(sameRun);
		assertThat(keyOf(first)).as("the key of the first run").isNotEqualTo(keyOf(second)).isNotEqualTo(keyOf(sameRun));
	}

	@Test
	void sealShowsOnlyTheFormatNumberAndTheRunIdWhenAPersonReadsTheBytes() {
		byte[] jobMessage = seal.seal(aJobMessage(RUN, URL));

		String text = new String(jobMessage, StandardCharsets.ISO_8859_1);
		assertThat(text).matches("(?s)1\\W+" + RUN + ".*")
			.doesNotContain("acme")
			.doesNotContain("request_1")
			.doesNotContain("api.example.com")
			.doesNotContain("Europe/Berlin");
		assertThat(Bytes.contains(jobMessage, keyOf(jobMessage))).as("the key of the run in the bytes").isFalse();
	}

	@Test
	void sealGivesBytesThatAnotherEngineCannotOpenWhenItHasAnotherPrivateKey() {
		byte[] jobMessage = seal.seal(aJobMessage(RUN, URL));
		assertThat(jobMessages.open(jobMessage)).as("the engine of core").isPresent();

		Optional<OpenedJobMessage> opened = open(newKeyPair("X25519"), core).open(jobMessage);

		assertThat(opened).isEmpty();
	}

	/** An engine with the public key of another core, and an engine of this core that gets the signature of another key. */
	@Test
	void sealGivesBytesThatTheEngineRefusesWhenTheSignatureIsNotTheOneOfItsCore() {
		byte[] jobMessage = seal.seal(aJobMessage(RUN, URL));
		assertThat(jobMessages.open(jobMessage)).as("the signature of core").isPresent();

		assertThat(open(engine, newKeyPair("Ed25519")).open(jobMessage)).as("the public key of another core").isEmpty();
		assertThat(jobMessages.open(JobMessageChanges.signWithAnotherKey(jobMessage))).as("the signature of another key")
			.isEmpty();
	}

	/** 1,000,000 equal characters: without a compression, the bytes are longer than the text. */
	@Test
	void sealCompressesTheDataWhenTheTextsAreSimilar() {
		JobMessage message = aJobMessage(RUN, URL + "?text=" + "x".repeat(1_000_000));

		byte[] jobMessage = seal.seal(message);

		assertThat(jobMessage).hasSizeLessThan(50_000);
		assertThat(jobMessages.open(jobMessage)).map(OpenedJobMessage::message).contains(message);
	}

	/** The data is the JSON text before the compression, so equal characters count too. */
	@Test
	void sealThrowsJobMessageTooLargeExceptionWhenTheDataHasOneByteMoreThanTheLimit() throws IOException {
		JobMessage message = aJobMessage(RUN, URL + "?text=" + "x".repeat(1_000_000));
		ByteArrayOutputStream data = new ByteArrayOutputStream();
		JobMessageForm.write(message, data);

		byte[] atTheLimit = new JobMessageSeal(engine::getPublic, core::getPrivate, data.size()).seal(message);

		assertThat(jobMessages.open(atTheLimit)).map(OpenedJobMessage::message).contains(message);
		assertThatExceptionOfType(JobMessageTooLargeException.class)
			.isThrownBy(() -> new JobMessageSeal(engine::getPublic, core::getPrivate, data.size() - 1).seal(message));
	}

	private static JobMessage aJobMessage(String run, String url) {
		return new JobMessage(run, TenantId.of("acme"), "user", Instant.parse("2030-01-02T03:00:00Z"),
				Map.of("request_1", Map.of("type", "request", "method", "GET", "url", url)),
				List.of(new OrderEntry.Step("request_1")), Map.of(), Map.of(),
				new RunSettings("Europe/Berlin", 86_400, false),
				new RunLimits(20, 5, 1000, 500, 5, 10_000));
	}

	private byte[] keyOf(byte[] jobMessage) {
		return keyOf(jobMessages.open(jobMessage).orElseThrow());
	}

	private static byte[] keyOf(OpenedJobMessage opened) {
		return opened.key().secretKey().getEncoded();
	}

	private static JobMessageOpen open(KeyPair engine, KeyPair core) {
		return new JobMessageOpen(new Keys(engine.getPrivate(), core.getPublic()));
	}

	private static KeyPair newKeyPair(String algorithm) {
		try {
			return KeyPairGenerator.getInstance(algorithm).generateKeyPair();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private record Keys(PrivateKey engineKey, PublicKey coreKey) implements EngineKeys {

	}

}
