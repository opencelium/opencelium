package io.opencelium.core.connector.store;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

final class SecretReads {

	private SecretReads() {
	}

	static Map<String, String> texts(SecretProvider secrets, Map<String, SecretReference> secretsByItem) {
		Map<String, String> texts = new LinkedHashMap<>();
		secretsByItem.forEach((item, secret) -> texts.put(item, text(secrets, secret)));
		return texts;
	}

	static Optional<Map<String, String>> textsUpTo(SecretProvider secrets, TenantId tenant,
			Map<String, String> secretIdsByItem, long maxCharacters) {
		Map<String, String> texts = new LinkedHashMap<>();
		long characters = 0;
		for (Map.Entry<String, String> secret : secretIdsByItem.entrySet()) {
			String text = text(secrets, new SecretReference(tenant, secret.getValue()));
			if (text.length() > maxCharacters - characters) {
				return Optional.empty();
			}
			texts.put(secret.getKey(), text);
			characters += text.length();
		}
		return Optional.of(texts);
	}

	private static String text(SecretProvider secrets, SecretReference secret) {
		byte[] bytes = secrets.read(secret);
		try {
			return new String(bytes, StandardCharsets.UTF_8);
		}
		finally {
			Arrays.fill(bytes, (byte) 0);
		}
	}

}
