package io.opencelium.core.connector.edit;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.connector.shared.ConnectorBodyLimitAdvice;

/**
 * The body of the delete of a list of connectors: 1 JSON object with the only field {@code keys}, a list with 1 to
 * {@value ConnectorBodyLimitAdvice#MAX_DELETE_KEYS} texts, the connector keys. Any other body is no delete request: a
 * body that is not JSON or is empty, that has more or other fields, that repeats a field, or that has text after the
 * JSON value, a list that is empty or has more than {@value ConnectorBodyLimitAdvice#MAX_DELETE_KEYS} keys, or that
 * has a value that is not a text. The constructor refuses a list with no connector key and a list with more than
 * {@value ConnectorBodyLimitAdvice#MAX_DELETE_KEYS} connector keys with an {@link IllegalArgumentException}, so that
 * code that makes a request has the same limits as the reader.
 * <p>
 * The reader takes the bytes that the endpoint read under the body limit of the connector endpoints, so it adds no
 * limit of its own on the length of the body.
 *
 * @param keys the connector keys in the order of the body; 1 key can stand there 2 times
 */
record DeleteRequest(List<String> keys) {

	private static final String KEYS = "keys";

	/** Refuses a field that stands twice in an object, and each text after the first JSON value of the body. */
	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.build();

	/**
	 * @throws IllegalArgumentException when the number of connector keys is not 1 to
	 *                                  {@value ConnectorBodyLimitAdvice#MAX_DELETE_KEYS}; the text names no connector
	 *                                  key
	 */
	DeleteRequest {
		keys = List.copyOf(keys);
		if (keys.isEmpty() || keys.size() > ConnectorBodyLimitAdvice.MAX_DELETE_KEYS) {
			throw new IllegalArgumentException(
					"A delete request has 1 to " + ConnectorBodyLimitAdvice.MAX_DELETE_KEYS + " connector keys.");
		}
	}

	/**
	 * @param body the body of the request
	 * @return the delete request; nothing when the body is no delete request
	 */
	static Optional<DeleteRequest> read(byte[] body) {
		try {
			return of(JSON.readTree(body));
		}
		catch (JacksonException notJson) {
			return Optional.empty();
		}
	}

	private static Optional<DeleteRequest> of(JsonNode body) {
		if (!body.isObject() || body.size() != 1) {
			return Optional.empty();
		}
		return keysOf(body.get(KEYS)).map(DeleteRequest::new);
	}

	private static Optional<List<String>> keysOf(JsonNode keys) {
		if (keys == null || !keys.isArray() || keys.isEmpty()
				|| keys.size() > ConnectorBodyLimitAdvice.MAX_DELETE_KEYS) {
			return Optional.empty();
		}
		List<String> texts = new ArrayList<>(keys.size());
		for (JsonNode key : keys) {
			if (!key.isString()) {
				return Optional.empty();
			}
			texts.add(key.stringValue());
		}
		return Optional.of(texts);
	}

}
