package io.opencelium.worker;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.Environment;

import io.opencelium.execution.transport.amqp.AmqpConnectionValues;
import io.opencelium.startup.BootstrapPropertyException;
import io.opencelium.startup.DataDirectory;
import io.opencelium.startup.EnvFileEnvironmentPostProcessor;
import io.opencelium.worker.config.BootstrapProperties;

import static io.opencelium.worker.config.BootstrapProperties.CA_CERTIFICATE_FILE;
import static io.opencelium.worker.config.BootstrapProperties.HOST;
import static io.opencelium.worker.config.BootstrapProperties.NAME;
import static io.opencelium.worker.config.BootstrapProperties.PASSWORD;
import static io.opencelium.worker.config.BootstrapProperties.PORT;
import static io.opencelium.worker.config.BootstrapProperties.TLS;
import static io.opencelium.worker.config.BootstrapProperties.USERNAME;
import static io.opencelium.worker.config.BootstrapProperties.VIRTUAL_HOST;
import static java.nio.charset.StandardCharsets.UTF_8;

/// Without the broker password, so that no log line and no `toString()` can show it.
record WorkerProperties(String name, Path dataDir, AmqpConnectionValues broker) {

	private static final String VALIDATE_CERTIFICATE = "spring.rabbitmq.ssl.validate-server-certificate";

	private static final String VERIFY_HOSTNAME = "spring.rabbitmq.ssl.verify-hostname";

	static final List<String> RABBITMQ_PROPERTIES = List.of(HOST, PORT, VIRTUAL_HOST, USERNAME, PASSWORD, TLS,
			VALIDATE_CERTIFICATE, VERIFY_HOSTNAME);

	static WorkerProperties from(Environment environment) {
		Binder binder = Binder.get(environment);
		refuseWhenItStopsTheCheck(binder, VALIDATE_CERTIFICATE);
		refuseWhenItStopsTheCheck(binder, VERIFY_HOSTNAME);
		// Now, and not only at the first try to connect: a bad password property must stop the start.
		text(environment, PASSWORD);
		return new WorkerProperties(BootstrapProperties.name(required(NAME, text(environment, NAME))),
				DataDirectory.parse(required(DataDirectory.PROPERTY, text(environment, DataDirectory.PROPERTY))),
				new AmqpConnectionValues(BootstrapProperties.host(required(HOST, text(environment, HOST))),
						BootstrapProperties.port(required(PORT, BootstrapProperties.read(binder, PORT, String.class))),
						required(VIRTUAL_HOST, text(environment, VIRTUAL_HOST)),
						text(environment, USERNAME).orElse(null),
						BootstrapProperties.tls(required(TLS, BootstrapProperties.read(binder, TLS, String.class))),
						text(environment, CA_CERTIFICATE_FILE).map(BootstrapProperties::caCertificates).orElse(null)));
	}

	/// A new array at each call, because the connection zeroes it after use.
	static byte[] password(Environment environment) {
		return text(environment, PASSWORD).map(password -> password.getBytes(UTF_8)).orElseGet(() -> new byte[0]);
	}

	/// The binder of Boot keeps a placeholder without a value as it is, so a lost env file would give it as the password.
	/// The text as written is resolved here, and only 1 time: a second time would refuse an escaped placeholder.
	private static Optional<String> text(Environment environment, String property) {
		var asWritten = new Binder(ConfigurationPropertySources.get(environment), PlaceholdersResolver.NONE);
		Optional<String> written = BootstrapProperties.read(asWritten, property, String.class);
		try {
			return written.map(environment::resolveRequiredPlaceholders);
		}
		// Without the cause: its text holds the value, which can be the password.
		catch (IllegalArgumentException ex) {
			throw new BootstrapPropertyException(property,
					placeholderProblem(environment, property, written.orElseThrow()),
					"Set the variable of the placeholder in " + EnvFileEnvironmentPostProcessor.FILE_NAME
							+ " next to the configuration file, or in the environment of the process, then start again.",
					null);
		}
	}

	/// The variable is named only when the whole text is the placeholder of the setup: another text can be a password.
	private static String placeholderProblem(Environment environment, String property, String written) {
		String variable = BootstrapProperties.PASSWORD_VARIABLE;
		return written.equals("${" + variable + "}") && !environment.containsProperty(variable)
				? variable + " has no value, and " + property + " refers to it."
				: property + " has a placeholder without a value.";
	}

	private static <T> T required(String property, Optional<T> value) {
		return value.orElseThrow(() -> new BootstrapPropertyException(property, property + " is not set."));
	}

	private static void refuseWhenItStopsTheCheck(Binder binder, String property) {
		if (!BootstrapProperties.read(binder, property, Boolean.class).orElse(true)) {
			throw new BootstrapPropertyException(property,
					property + " stops the check of the certificate of RabbitMQ, which the worker always does.",
					"Remove " + property + ", then start again.", null);
		}
	}

}
