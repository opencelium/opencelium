package io.opencelium.core.settings;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The read of a setting for a feature outside this package. It gives the value of the database, or the default when the
 * database has none. For an installation setting, this is the value of the installation. For a tenant setting, it is the
 * value of the current tenant, and a read without a current tenant stops with a
 * {@link io.opencelium.core.tenant.NoCurrentTenantException}.
 * <p>
 * The reader has no method that changes a setting: the settings service itself is not visible outside the package. It
 * never gives a plaintext secret and never the mask of a read of the settings API.
 */
public interface SettingReader {

	/**
	 * The items of a list setting, read from the database at each call: nothing is cached, so a change of another
	 * core instance is visible at the next call. An item has each field of the list that it has a value or a default
	 * for, in the order of the fields of the list. The secret field of an item holds its
	 * {@link io.opencelium.common.secret.SecretReference}, which the feature gives to the secret provider at the moment
	 * of use, and not the secret.
	 *
	 * @param key the setting key of a list setting
	 * @return the items in their order; empty when the setting has no value and no default items
	 * @throws IllegalArgumentException when no setting has the setting key, or the setting is not a list
	 */
	List<Map<String, Object>> items(String key);

	/**
	 * The value of an integer setting, read from the database at each call: nothing is cached, so a change of another
	 * core instance, or of the settings API, is visible at the next call.
	 *
	 * @param key the setting key of an integer setting
	 * @return the value of the database, or the default when the database has none
	 * @throws IllegalArgumentException when no setting has the setting key, or the setting is not an integer
	 * @throws IllegalStateException    when the database has no value and the setting has no default, or the value of the
	 *                                  database is not a number
	 */
	int integer(String key);

	/**
	 * The value of a setting that is {@code true} or {@code false}, read from the database at each call as
	 * {@link #integer} does.
	 *
	 * @param key the setting key of a setting of the type {@link SettingType#BOOLEAN}
	 * @return the value of the database, or the default when the database has none
	 * @throws IllegalArgumentException when no setting has the setting key, or the setting has another type
	 * @throws IllegalStateException    when the database has no value and the setting has no default, or the value of the
	 *                                  database is neither {@code true} nor {@code false}
	 */
	boolean truthValue(String key);

	/**
	 * The value of a text setting, read from the database at each call as {@link #integer} does. The value of a tenant
	 * setting is that of the current tenant. A secret setting is no text setting: the read never gives its secret
	 * reference.
	 *
	 * @param key the setting key of a setting of the type {@link SettingType#TEXT}
	 * @return the value of the database, or the default when the database has none; nothing when the setting has no
	 *         default either
	 * @throws IllegalArgumentException when no setting has the setting key, or the setting has another type
	 * @throws IllegalStateException    when the value of the database is not a text; the message names the setting key and
	 *                                  not the value
	 */
	Optional<String> text(String key);

	/**
	 * The value of a setting with a host name or an IP address, read from the database at each call as {@link #integer}
	 * does.
	 *
	 * @param key the setting key of a setting of the type {@link SettingType#HOST}
	 * @return the value of the database, or the default when the database has none; nothing when the setting has no
	 *         default either
	 * @throws IllegalArgumentException when no setting has the setting key, or the setting has another type
	 * @throws IllegalStateException    when the value of the database is not a text; the message names the setting key and
	 *                                  not the value
	 */
	Optional<String> host(String key);

}
