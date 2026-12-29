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

record DeleteRequest(List<String> keys) {

	/** Must have room for {@link InvokerConfig#MAX_DELETE_KEYS} invoker keys of 22 characters. */
	static final int MAX_BODY_BYTES = 16 * 1024;

	private static final String KEYS = "keys";

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.build();

	DeleteRequest {
		keys = List.copyOf(keys);
		if (keys.isEmpty() || keys.size() > InvokerConfig.MAX_DELETE_KEYS) {
			throw new IllegalArgumentException(
					"A delete request has 1 to " + InvokerConfig.MAX_DELETE_KEYS + " invoker keys.");
		}
	}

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
