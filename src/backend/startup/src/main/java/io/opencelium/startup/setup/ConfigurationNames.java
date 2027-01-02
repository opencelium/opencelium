package io.opencelium.startup.setup;

import java.util.List;
import java.util.Locale;

/// The properties that are a configuration of the application: with one of them, a start does not open the setup. A
/// prefix ends with a dot. `secretVariables` have the values of the placeholders in application.yml.
public record ConfigurationNames(List<String> properties, List<String> prefixes, List<String> secretVariables) {

	public ConfigurationNames {
		properties = List.copyOf(properties);
		prefixes = List.copyOf(prefixes);
		secretVariables = List.copyOf(secretVariables);
	}

	boolean hasProperty(String name) {
		return properties.contains(name) || prefixes.stream().anyMatch(name::startsWith);
	}

	boolean hasVariable(String name) {
		return properties.stream().map(ConfigurationNames::variableName).anyMatch(name::equals)
				|| prefixes.stream().map(ConfigurationNames::variableName).anyMatch(name::startsWith);
	}

	/// The name of a secret variable works as a property too, because a placeholder reads each property source.
	boolean hasPropertyOrSecret(String name) {
		return hasProperty(name.toLowerCase(Locale.ROOT)) || secretVariables.stream().anyMatch(name::equalsIgnoreCase);
	}

	/// Spring Boot reads the name of the variable without the dashes.
	static String variableName(String property) {
		return property.toUpperCase(Locale.ROOT).replace("-", "").replace('.', '_').replace('[', '_')
				.replace(']', '_');
	}

}
