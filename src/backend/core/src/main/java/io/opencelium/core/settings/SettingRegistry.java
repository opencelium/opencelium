package io.opencelium.core.settings;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The setting definitions of all features, collected at the start, and the setting groups of their keys. A setting key
 * has the form {@code group.name}: the settings API gives each setting in the JSON object of its group. A setting key
 * that 2 definitions declare stops the start, because the settings API could then not tell which definition a value
 * belongs to. A setting key without exactly 1 dot between a group and a name stops the start too, because the
 * settings API could then not split it into its group and its name.
 */
final class SettingRegistry {

	private final Map<String, SettingDefinition> definitions = new TreeMap<>();

	private final Set<String> groups = new TreeSet<>();

	/**
	 * @throws IllegalStateException when 2 definitions declare the same setting key, or when a setting key has not the
	 *                               form {@code group.name}; the message names the key
	 */
	SettingRegistry(List<SettingDefinition> definitions) {
		for (SettingDefinition definition : definitions) {
			String key = definition.key();
			int dot = key.indexOf('.');
			if (dot <= 0 || dot == key.length() - 1 || key.indexOf('.', dot + 1) >= 0) {
				throw new IllegalStateException("The setting key '" + key
						+ "' has not the form group.name with exactly 1 dot.");
			}
			if (this.definitions.putIfAbsent(key, definition) != null) {
				throw new IllegalStateException("The setting key " + key + " has more than 1 setting definition.");
			}
			groups.add(key.substring(0, dot));
		}
	}

	/** The definition of the setting key, or empty when no feature declares it. */
	Optional<SettingDefinition> definition(String key) {
		return Optional.ofNullable(definitions.get(key));
	}

	/** {@code true} when the name is the setting group of a declared setting key. */
	boolean hasGroup(String name) {
		return groups.contains(name);
	}

	/** All definitions. */
	List<SettingDefinition> definitions() {
		return List.copyOf(definitions.values());
	}

}
