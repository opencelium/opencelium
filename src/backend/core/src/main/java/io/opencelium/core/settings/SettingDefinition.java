package io.opencelium.core.settings;

import java.util.Objects;

/** Core does not store a value that is equal to the default: a later default also replaces the choice of an admin. */
public record SettingDefinition(String key, SettingType type, Object defaultValue, int min, int max, SettingList list,
		SettingRule rule, SettingOwner owner) {

	public SettingDefinition {
		Objects.requireNonNull(owner, "owner");
	}

	public SettingDefinition(String key, SettingType type, Object defaultValue, int min, int max, SettingList list,
			SettingRule rule) {
		this(key, type, defaultValue, min, max, list, rule, SettingOwner.INSTALLATION);
	}

	public SettingDefinition(String key, SettingType type, Object defaultValue, int min, int max) {
		this(key, type, defaultValue, min, max, null, null);
	}

}
