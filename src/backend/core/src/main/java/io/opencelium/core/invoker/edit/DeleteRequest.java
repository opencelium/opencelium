package io.opencelium.core.invoker.edit;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.invoker.model.InvokerConfig;

/**
 * The body of the delete of a list of invokers: 1 JSON object with the only field {@code keys}, a list with 1 to
 * {@value InvokerConfig#MAX_DELETE_KEYS} texts, the invoker keys. Any other body is no delete request: a body that is
 * not JSON, that has more or other fields, that repeats a field, or that has text after the JSON value, a list that is
 * empty, that has more than {@value InvokerConfig#MAX_DELETE_KEYS} keys, or that has a value that is not a text. The
 * constructor refuses a list without an invoker key and a list with more than {@value InvokerConfig#MAX_DELETE_KEYS}
 * invoker keys with an {@link IllegalArgumentException}, so that code that makes a request has the same limits as the
 * reader.
 *
 * @param keys the invoker keys in the order of the body; 1 key can stand there 2 times
 */
record DeleteRequest(List<String> keys) {

	/**
	 * The largest body that the reader reads. A body of {@value InvokerConfig#MAX_DELETE_KEYS} invoker keys is far
	 * smaller, and the limit keeps a body of any length from filling the memory.
	 */
	static final int MAX_BODY_BYTES = 16 * 1024;

	private static final String KEYS = "keys";

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.build();

	/**
	 * @throws IllegalArgumentException when the number of invoker keys is not 1 to
	 *                                  {@value InvokerConfig#MAX_DELETE_KEYS}; the text names no invoker key
	 */
	DeleteRequest {
		keys = List.copyOf(keys);
		if (keys.isEmpty() || keys.size() > InvokerConfig.MAX_DELETE_KEYS) {
			throw new IllegalArgumentException(
					"A delete request has 1 to " + InvokerConfig.MAX_DELETE_KEYS + " invoker keys.");
		}
	}

	/**
	 * @param body the body of the request
	 * @return the delete request; nothing when the body is no delete request, also when it is longer than
	 *         {@value #MAX_BODY_BYTES} bytes
	 * @throws IOException when the stream cannot be read
	 */
	static Optional<DeleteRequest> read(InputStream body) throws IOException {
		byte[] json = body.readNBytes(MAX_BODY_BYTES + 1);
		if (json.length > MAX_BODY_BYTES) {
			return Optional.empty();
		}
		try {
			return of(JSON.readTree(json));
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
		if (keys == null || !keys.isArray() || keys.isEmpty() || keys.size() > InvokerConfig.MAX_DELETE_KEYS) {
			return Optional.empty();
		}
		List<String> texts = new ArrayList<>(keys.size());
		for (int i = 0; i < keys.size(); i++) {
			if (!keys.get(i).isString()) {
				return Optional.empty();
			}
			texts.add(keys.get(i).stringValue());
		}
		return Optional.of(texts);
	}

}
