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

record DeleteRequest(List<String> keys) {

	private static final String KEYS = "keys";

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.build();

	DeleteRequest {
		keys = List.copyOf(keys);
		if (keys.isEmpty() || keys.size() > ConnectorBodyLimitAdvice.MAX_DELETE_KEYS) {
			throw new IllegalArgumentException(
					"A delete request has 1 to " + ConnectorBodyLimitAdvice.MAX_DELETE_KEYS + " connector keys.");
		}
	}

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
