package io.opencelium.core.invoker.store;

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
 * The body of a download: 1 JSON object in 1 of 2 forms. The first has the only field {@code keys}, a list with 1 to
 * {@value InvokerConfig#MAX_DOWNLOAD_KEYS} texts, the invoker keys. The second has the only field {@code all} with the
 * value {@code true}. Any other body is no download request: a body that is not JSON, that has more or other fields,
 * that repeats a field, or that has text after the JSON value, a list that is empty, that has more than
 * {@value InvokerConfig#MAX_DOWNLOAD_KEYS} keys, or that has a value that is not a text, and a field {@code all} with
 * another value than {@code true}.
 * <p>
 * The constructor refuses each other pair of values with an {@link IllegalArgumentException}, so that code that makes a
 * request has the same 2 forms as the reader.
 *
 * @param all  {@code true} for the download of each invoker of the OpenCelium user; then the list of keys is empty
 * @param keys the invoker keys in the order of the body, when {@code all} is {@code false}; 1 key can stand there 2
 *             times
 */
record DownloadRequest(boolean all, List<String> keys) {

	/**
	 * The largest body that the reader reads. A body of {@value InvokerConfig#MAX_DOWNLOAD_KEYS} invoker keys is far
	 * smaller, and the limit keeps a body of any length from filling the memory.
	 */
	static final int MAX_BODY_BYTES = 16 * 1024;

	private static final String KEYS = "keys";

	private static final String ALL = "all";

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.build();

	/**
	 * @throws IllegalArgumentException when {@code all} is {@code true} and there is an invoker key, or when
	 *                                  {@code all} is {@code false} and the number of invoker keys is not 1 to
	 *                                  {@value InvokerConfig#MAX_DOWNLOAD_KEYS}; the text names no invoker key
	 */
	DownloadRequest {
		keys = List.copyOf(keys);
		boolean valid = all ? keys.isEmpty() : !keys.isEmpty() && keys.size() <= InvokerConfig.MAX_DOWNLOAD_KEYS;
		if (!valid) {
			throw new IllegalArgumentException("A download request is for all invokers without an invoker key, or it"
					+ " has 1 to " + InvokerConfig.MAX_DOWNLOAD_KEYS + " invoker keys.");
		}
	}

	/**
	 * @param body the body of the request
	 * @return the download request; nothing when the body is no download request, also when it is longer than
	 *         {@value #MAX_BODY_BYTES} bytes
	 * @throws IOException when the stream cannot be read
	 */
	static Optional<DownloadRequest> read(InputStream body) throws IOException {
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

	private static Optional<DownloadRequest> of(JsonNode body) {
		if (!body.isObject() || body.size() != 1) {
			return Optional.empty();
		}
		JsonNode all = body.get(ALL);
		if (all != null) {
			return all.isBoolean() && all.booleanValue() ? Optional.of(new DownloadRequest(true, List.of()))
					: Optional.empty();
		}
		return keysOf(body.get(KEYS)).map(keys -> new DownloadRequest(false, keys));
	}

	private static Optional<List<String>> keysOf(JsonNode keys) {
		if (keys == null || !keys.isArray() || keys.isEmpty() || keys.size() > InvokerConfig.MAX_DOWNLOAD_KEYS) {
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
