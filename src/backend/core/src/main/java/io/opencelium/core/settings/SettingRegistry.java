package io.opencelium.core.settings;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

final class SettingRegistry {

	private final Map<String, SettingDefinition> definitions = new TreeMap<>();

	private final Set<String> groups = new TreeSet<>();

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
		definitions.forEach(this::checkAddress);
	}

	/** Only the installation settings guard a kept secret against a reset at the same moment. */
	private void checkAddress(SettingDefinition secret) {
		for (String key : secret.address()) {
			SettingDefinition part = definitions.get(key);
			if (part == null) {
				throw new IllegalStateException("The setting " + secret.key() + " has the address key " + key
						+ ", which has no setting definition.");
			}
			if (secret.owner() != SettingOwner.INSTALLATION || part.owner() != SettingOwner.INSTALLATION) {
				throw new IllegalStateException("The setting " + secret.key() + " and its address " + key
						+ " must be installation settings.");
			}
		}
	}

	Optional<SettingDefinition> definition(String key) {
		return Optional.ofNullable(definitions.get(key));
	}

	boolean hasGroup(String name) {
		return groups.contains(name);
	}

	List<SettingDefinition> definitions() {
		return List.copyOf(definitions.values());
	}

}
