package io.opencelium.core.settings;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.secret.SecretReference;

/**
 * Nothing is cached, so that a change of another core instance applies at the next read. The read of a tenant setting
 * throws without a current tenant.
 */
public interface SettingReader {

	/**
	 * The secret field of an item holds its {@link io.opencelium.common.secret.SecretReference}, and is missing when
	 * the item has no secret or when the stored reference is not valid.
	 */
	List<Map<String, Object>> items(String key);

	int integer(String key);

	boolean truthValue(String key);

	Optional<String> text(String key);

	Optional<String> host(String key);

	Optional<SecretReference> secretReference(String key);

}
