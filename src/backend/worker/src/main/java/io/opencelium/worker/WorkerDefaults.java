package io.opencelium.worker;

import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.apache.commons.logging.Log;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MapPropertySource;

import io.opencelium.execution.transport.amqp.AmqpConnectionValues;
import io.opencelium.startup.BootstrapPropertyException;
import io.opencelium.startup.DataDirDefaults;
import io.opencelium.startup.DataDirectory;
import io.opencelium.worker.config.BootstrapProperties;

import static io.opencelium.worker.config.BootstrapProperties.NAME;
import static io.opencelium.worker.config.BootstrapProperties.PORT;
import static io.opencelium.worker.config.BootstrapProperties.TLS;
import static io.opencelium.worker.config.BootstrapProperties.VIRTUAL_HOST;

final class WorkerDefaults implements EnvironmentPostProcessor, Ordered {

	private final Log log;

	private final DataDirDefaults dataDirDefaults;

	private final Supplier<String> hostName;

	public WorkerDefaults(DeferredLogFactory logFactory) {
		this(logFactory, dataDirDefaultsOfThisHost(), BootstrapProperties::hostName);
	}

	WorkerDefaults(DeferredLogFactory logFactory, DataDirDefaults dataDirDefaults, Supplier<String> hostName) {
		this.log = logFactory.getLog(WorkerDefaults.class);
		this.dataDirDefaults = dataDirDefaults;
		this.hostName = hostName;
	}

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		Binder binder = Binder.get(environment);
		Map<String, Object> defaults = new LinkedHashMap<>();
		if (!isSet(binder, NAME)) {
			defaults.put(NAME, nameOfThisHost());
		}
		if (!isSet(binder, DataDirectory.PROPERTY)) {
			defaults.put(DataDirectory.PROPERTY, dataDirDefaults.resolve().toString());
		}
		Optional<Boolean> tls = BootstrapProperties.read(binder, TLS, Boolean.class);
		if (tls.isEmpty()) {
			defaults.put(TLS, AmqpConnectionValues.DEFAULT_TLS);
		}
		if (!isSet(binder, PORT)) {
			defaults.put(PORT, AmqpConnectionValues.defaultPort(tls.orElse(AmqpConnectionValues.DEFAULT_TLS)));
		}
		if (!isSet(binder, VIRTUAL_HOST)) {
			defaults.put(VIRTUAL_HOST, AmqpConnectionValues.DEFAULT_VIRTUAL_HOST);
		}
		environment.getPropertySources().addLast(new MapPropertySource("openceliumDefaults", defaults));
		defaults.forEach((name, value) -> log.info(name + " = " + value + " (default)"));
		warnAboutPropertiesWithoutEffect(environment);
	}

	@Override
	public int getOrder() {
		// After the configuration files and the env file.
		return Ordered.LOWEST_PRECEDENCE;
	}

	private static boolean isSet(Binder binder, String property) {
		return binder.bind(property, String.class).isBound();
	}

	static DataDirDefaults dataDirDefaultsOfThisHost() {
		return DataDirDefaults.forThisHost(BootstrapProperties.LINUX_DATA_DIRECTORY);
	}

	private String nameOfThisHost() {
		try {
			return hostName.get();
		}
		catch (UncheckedIOException ex) {
			throw new BootstrapPropertyException(NAME,
					"Java finds no host name: " + ex.getCause().getMessage(), ex);
		}
	}

	/// The worker uses no automatic configuration of RabbitMQ. The warning has no value: an address can hold a login.
	private void warnAboutPropertiesWithoutEffect(ConfigurableEnvironment environment) {
		Set<String> read = WorkerProperties.RABBITMQ_PROPERTIES.stream()
			.map(WorkerDefaults::withoutSeparators)
			.collect(Collectors.toSet());
		environment.getPropertySources()
			.stream()
			.filter(EnumerablePropertySource.class::isInstance)
			.flatMap(source -> Arrays.stream(((EnumerablePropertySource<?>) source).getPropertyNames()))
			// Spring Boot reads a yml file without a value, `{}`, as a property without a name.
			.filter(Objects::nonNull)
			.filter(name -> name.toLowerCase(Locale.ROOT).replace('_', '.').startsWith("spring.rabbitmq."))
			.filter(name -> !read.contains(withoutSeparators(name)))
			.distinct()
			.forEach(name -> log.warn(name + " has no effect, because the worker does not read it."));
	}

	/// A property has more than 1 form, for example SPRING_RABBITMQ_VIRTUALHOST and spring.rabbitmq.virtual-host.
	private static String withoutSeparators(String name) {
		return name.toLowerCase(Locale.ROOT).replaceAll("[._-]", "");
	}

}
