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

	Optional<Integer> optionalInteger(String key);

	boolean truthValue(String key);

	/** Also gives the PEM text of a setting with the type certificate. */
	Optional<String> text(String key);

	Optional<String> host(String key);

	/** Each new secret gets a new reference, so an equal reference means that the setting has the same secret. */
	Optional<SecretReference> secretReference(String key);

}
