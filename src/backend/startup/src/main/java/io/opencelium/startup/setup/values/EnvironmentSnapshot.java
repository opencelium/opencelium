package io.opencelium.startup.setup.values;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationProperty;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySource;
import org.springframework.boot.context.properties.source.IterableConfigurationPropertySource;
import org.springframework.boot.origin.Origin;
import org.springframework.boot.origin.PropertySourceOrigin;
import org.springframework.core.env.AbstractEnvironment;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * Reads the variables through the binder of Spring Boot, so that each spelling that the start accepts gives the same
 * value here, for example {@code OPENCELIUM_DATADIR} and {@code OPENCELIUM_DATA_DIR}.
 */
public final class EnvironmentSnapshot {

	private final Map<String, String> variables;

	private final IterableConfigurationPropertySource source;

	private final Binder binder;

	public EnvironmentSnapshot(Map<String, String> variables) {
		this.variables = Map.copyOf(variables);
		var propertySource = new SystemEnvironmentPropertySource(
				StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, Map.<String, Object>copyOf(this.variables));
		this.source = (IterableConfigurationPropertySource) ConfigurationPropertySource.from(propertySource);
		this.binder = Binder.get(environmentOf(this.variables));
	}

	public List<String> variablesBelow(String property) {
		ConfigurationPropertyName group = ConfigurationPropertyName.of(property);
		return source.stream().filter(group::isAncestorOf).map(this::variable).flatMap(Optional::stream).distinct()
				.sorted().toList();
	}

	/** The text can be a secret: a message names the variable, never the text. */
	public Optional<String> text(String variable) {
		return Optional.ofNullable(variables.get(variable));
	}

	public ConfigurableEnvironment asEnvironment() {
		return environmentOf(variables);
	}

	private static ConfigurableEnvironment environmentOf(Map<String, String> variables) {
		var environment = new AbstractEnvironment() {
		};
		environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource(
				StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, Map.<String, Object>copyOf(variables)));
		return environment;
	}

	/// The secret variable gives the value too, because application.yml refers to it.
	public Optional<Value> value(SetupProperty property) {
		ConfigurationProperty found = source.getConfigurationProperty(ConfigurationPropertyName.of(property.name()));
		if (found == null) {
			return property.secretVariable()
					.flatMap(variable -> text(variable).map(text -> new Value(variable, text)));
		}
		String asWritten = binder.bind(property.name(), String.class).orElse(String.valueOf(found.getValue()));
		return Optional.of(new Value(variable(found), asTheStartReadsIt(property, asWritten)));
	}

	/**
	 * A text that the start cannot read stays as written, so that the check of a typed answer names the problem. The
	 * start does not expand {@code ~}.
	 */
	private String asTheStartReadsIt(SetupProperty property, String text) {
		try {
			return switch (property.form()) {
				case NUMBER -> binder.bind(property.name(), Integer.class).map(Object::toString).orElse(text);
				case PATH -> Path.of(text).toAbsolutePath().normalize().toString();
				case TEXT, FLAG -> text;
			};
		}
		catch (BindException | InvalidPathException ex) {
			return text;
		}
	}

	public Optional<String> variableOf(String property) {
		return variable(ConfigurationPropertyName.of(property));
	}

	public Optional<String> variableOf(SetupProperty property) {
		return variableOf(property.name()).or(() -> property.secretVariable().filter(variables::containsKey));
	}

	private Optional<String> variable(ConfigurationPropertyName property) {
		return Optional.ofNullable(source.getConfigurationProperty(property)).map(EnvironmentSnapshot::variable);
	}

	private static String variable(ConfigurationProperty found) {
		Origin origin = found.getOrigin();
		if (!(origin instanceof PropertySourceOrigin propertySourceOrigin)) {
			throw new IllegalStateException("The property " + found.getName() + " has no variable name.");
		}
		return propertySourceOrigin.getPropertyName();
	}

	public record Value(String variable, String text) {

		public Value {
			Objects.requireNonNull(variable, "variable");
			Objects.requireNonNull(text, "text");
		}

		/** Without the text: it can be a secret, for example a database password. */
		@Override
		public String toString() {
			return "Value[variable=" + variable + "]";
		}

	}

}
