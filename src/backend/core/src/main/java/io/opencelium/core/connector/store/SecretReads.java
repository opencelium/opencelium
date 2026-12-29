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

	static Map<String, String> texts(SecretProvider secrets, TenantId tenant, Map<String, String> secretIdsByItem) {
		Map<String, String> texts = new LinkedHashMap<>();
		secretIdsByItem.forEach((item, secretId) -> texts.put(item, text(secrets, tenant, secretId)));
		return texts;
	}

	static Optional<Map<String, String>> textsUpTo(SecretProvider secrets, TenantId tenant,
			Map<String, String> secretIdsByItem, long maxCharacters) {
		Map<String, String> texts = new LinkedHashMap<>();
		long characters = 0;
		for (Map.Entry<String, String> secret : secretIdsByItem.entrySet()) {
			String text = text(secrets, tenant, secret.getValue());
			if (text.length() > maxCharacters - characters) {
				return Optional.empty();
			}
			texts.put(secret.getKey(), text);
			characters += text.length();
		}
		return Optional.of(texts);
	}

	private static String text(SecretProvider secrets, TenantId tenant, String secretId) {
		byte[] bytes = secrets.read(new SecretReference(tenant, secretId));
		try {
			return new String(bytes, StandardCharsets.UTF_8);
		}
		finally {
			Arrays.fill(bytes, (byte) 0);
		}
	}

}
