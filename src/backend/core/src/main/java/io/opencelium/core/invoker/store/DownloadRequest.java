package io.opencelium.core.invoker.store;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The body of a download: 1 JSON object with the only field {@code keys}, a list with 1 text, the invoker key. Any
 * other body is no download request: a body that is not JSON, that has more or other fields, that repeats a field, or
 * that has text after the JSON value, and a list that is empty, that has more than 1 key, or that has a value that is
 * not a text.
 *
 * @param key the invoker key of the invoker to download
 */
record DownloadRequest(String key) {

	/**
	 * The largest body that the reader reads. A body of 1 invoker key is far smaller, and the limit keeps a body of any
	 * length from filling the memory.
	 */
	static final int MAX_BODY_BYTES = 16 * 1024;

	private static final String KEYS = "keys";

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.build();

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
		JsonNode keys = body.get(KEYS);
		boolean oneKey = body.isObject() && body.size() == 1 && keys != null && keys.isArray() && keys.size() == 1
				&& keys.get(0).isString();
		return oneKey ? Optional.of(new DownloadRequest(keys.get(0).stringValue())) : Optional.empty();
	}

}
