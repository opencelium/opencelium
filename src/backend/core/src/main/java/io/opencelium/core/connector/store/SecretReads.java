package io.opencelium.core.connector.store;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

/**
 * The reads of the connector storage from the secret storage that more than 1 class of the storage makes: the values of
 * a connector and the kept values of its connector session. The function takes the secret provider of its caller, so
 * that each class keeps the collaborators that it was given.
 */
final class SecretReads {

	private SecretReads() {
	}

	/**
	 * Reads and decrypts each secret as a text. The bytes of each secret are zeroed after the text, also when the
	 * conversion fails.
	 *
	 * @param secrets         the secret provider
	 * @param tenant          the owner of the secrets
	 * @param secretIdsByItem the secret ID of each value, by item name
	 * @return the text of each value, by item name
	 */
	static Map<String, String> texts(SecretProvider secrets, TenantId tenant, Map<String, String> secretIdsByItem) {
		Map<String, String> texts = new LinkedHashMap<>();
		secretIdsByItem.forEach((item, secretId) -> texts.put(item, text(secrets, tenant, secretId)));
		return texts;
	}

	/**
	 * Reads and decrypts the secrets as {@link #texts} does, only while the texts are in the limit: the call decrypts no
	 * further secret after the text that goes above it.
	 *
	 * @param secrets         the secret provider
	 * @param tenant          the owner of the secrets
	 * @param secretIdsByItem the secret ID of each value, by item name
	 * @param maxCharacters   the most characters that the texts have together
	 * @return the text of each value, by item name; empty when the texts have more characters together
	 */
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
