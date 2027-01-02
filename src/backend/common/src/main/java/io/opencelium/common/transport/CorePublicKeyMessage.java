package io.opencelium.common.transport;

import java.io.IOException;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

/// The message with which core gives a worker its public key. It has no signature, because the worker has no key yet.
public final class CorePublicKeyMessage {

	/// A change of the fields needs a new number when a released worker knows the old one.
	private static final int FORMAT = 1;

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
		.enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
		.build();

	private CorePublicKeyMessage() {
	}

	public static byte[] write(byte[] publicKey) {
		try {
			return JSON.writeValueAsBytes(new Fields(FORMAT, publicKey));
		}
		catch (JsonProcessingException ex) {
			throw new IllegalStateException("A public key of core cannot be written as JSON.", ex);
		}
	}

	/// Empty for bytes that do not have the form of this message. It does not examine the key.
	public static Optional<byte[]> read(byte[] message) {
		try {
			return Optional.ofNullable(JSON.readValue(message, Fields.class))
				.filter(fields -> fields.format() == FORMAT)
				.map(Fields::publicKey);
		}
		catch (IOException anotherForm) {
			return Optional.empty();
		}
	}

	/// The names of the components are the names of the fields in the JSON text.
	private record Fields(int format, byte[] publicKey) {

	}

}
