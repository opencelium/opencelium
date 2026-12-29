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

record DownloadRequest(boolean all, List<String> keys) {

	/** Must have room for {@link InvokerConfig#MAX_DOWNLOAD_KEYS} invoker keys of 22 characters. */
	static final int MAX_BODY_BYTES = 16 * 1024;

	private static final String KEYS = "keys";

	private static final String ALL = "all";

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.build();

	DownloadRequest {
		keys = List.copyOf(keys);
		boolean valid = all ? keys.isEmpty() : !keys.isEmpty() && keys.size() <= InvokerConfig.MAX_DOWNLOAD_KEYS;
		if (!valid) {
			throw new IllegalArgumentException("A download request is for all invokers without an invoker key, or it"
					+ " has 1 to " + InvokerConfig.MAX_DOWNLOAD_KEYS + " invoker keys.");
		}
	}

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
