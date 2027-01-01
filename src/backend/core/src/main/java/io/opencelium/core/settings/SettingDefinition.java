package io.opencelium.core.settings;

import java.util.List;
import java.util.Objects;

/** Core does not store a value that is equal to the default: a later default also replaces the choice of an admin. */
public record SettingDefinition(String key, SettingType type, Object defaultValue, int min, int max, SettingList list,
		SettingRule rule, SettingOwner owner, List<String> address) {

	public SettingDefinition {
		Objects.requireNonNull(owner, "owner");
		address = List.copyOf(address);
	}

	public SettingDefinition(String key, SettingType type, Object defaultValue, int min, int max, SettingList list,
			SettingRule rule, SettingOwner owner) {
		this(key, type, defaultValue, min, max, list, rule, owner, List.of());
	}

	public SettingDefinition(String key, SettingType type, Object defaultValue, int min, int max, SettingList list,
			SettingRule rule) {
		this(key, type, defaultValue, min, max, list, rule, SettingOwner.INSTALLATION);
	}

	public SettingDefinition(String key, SettingType type, Object defaultValue, int min, int max) {
		this(key, type, defaultValue, min, max, null, null);
	}

	/**
	 * The settings that are the address of the secret of this setting. The first one is the host: only its reset leaves
	 * the secret without an address, so that a change needs no secret.
	 */
	public SettingDefinition withAddress(String... keys) {
		return new SettingDefinition(key, type, defaultValue, min, max, list, rule, owner, List.of(keys));
	}

}
