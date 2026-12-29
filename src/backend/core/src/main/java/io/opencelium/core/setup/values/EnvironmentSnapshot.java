package io.opencelium.core.setup.values;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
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

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.secrets.keys.RootKeyResolver;
import io.opencelium.core.setup.files.YmlRenderer;

/**
 * Reads the variables through the binder of Spring Boot, so that each spelling that the start accepts gives the same
 * value here, for example {@code OPENCELIUM_DATADIR} and {@code OPENCELIUM_DATA_DIR}.
 */
public final class EnvironmentSnapshot {

	public static final EnvironmentSnapshot NONE = new EnvironmentSnapshot(Map.of());

	private static final ConfigurationPropertyName MONGODB = ConfigurationPropertyName.of("spring.mongodb");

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

	public List<String> names() {
		List<String> names = new ArrayList<>();
		variableOf(OpenCeliumProperties.DATA_DIR).ifPresent(names::add);
		variableOf(BootstrapProperties.SERVER_PORT).ifPresent(names::add);
		names.addAll(mongoDbVariables());
		if (variables.containsKey(YmlRenderer.MONGO_URI_VARIABLE)) {
			names.add(YmlRenderer.MONGO_URI_VARIABLE);
		}
		variableOf(OpenCeliumProperties.MASTER_KEY_FILE).ifPresent(names::add);
		if (variables.containsKey(RootKeyResolver.ENV_VARIABLE)) {
			names.add(RootKeyResolver.ENV_VARIABLE);
		}
		variableOf(OpenCeliumProperties.DEPLOYMENT_MODE).ifPresent(names::add);
		return names;
	}

	public List<String> mongoDbVariables() {
		return source.stream().filter(MONGODB::isAncestorOf).map(this::variable).flatMap(Optional::stream).distinct()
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

	public Optional<Value> value(String property) {
		ConfigurationProperty found = source.getConfigurationProperty(ConfigurationPropertyName.of(property));
		if (found == null) {
			return Optional.empty();
		}
		String asWritten = binder.bind(property, String.class).orElse(String.valueOf(found.getValue()));
		return Optional.of(new Value(variable(found), asTheStartReadsIt(property, asWritten)));
	}

	/**
	 * A text that the start cannot read stays as written, so that the check of a typed answer names the problem. The
	 * start does not expand {@code ~}.
	 */
	private String asTheStartReadsIt(String property, String text) {
		if (property.equals(BootstrapProperties.SERVER_PORT)) {
			try {
				return binder.bind(property, Integer.class).map(Object::toString).orElse(text);
			}
			catch (BindException ex) {
				return text;
			}
		}
		if (property.equals(OpenCeliumProperties.DATA_DIR) || property.equals(OpenCeliumProperties.MASTER_KEY_FILE)) {
			try {
				return Path.of(text).toAbsolutePath().normalize().toString();
			}
			catch (InvalidPathException ex) {
				return text;
			}
		}
		return text;
	}

	public Optional<String> variableOf(String property) {
		return variable(ConfigurationPropertyName.of(property));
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
