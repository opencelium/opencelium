package io.opencelium.worker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.Environment;

import io.opencelium.execution.host.BootstrapPropertyException;
import io.opencelium.execution.host.DataDirectory;
import io.opencelium.execution.host.EnvFileEnvironmentPostProcessor;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.secrets.TlsContext;
import io.opencelium.execution.transport.amqp.AmqpConnectionValues;

import static java.nio.charset.StandardCharsets.UTF_8;

/// Without the broker password, so that no log line and no `toString()` can show it.
record WorkerProperties(String name, Path dataDir, AmqpConnectionValues broker) {

	static final String NAME = "opencelium.worker.name";

	static final String PORT = "spring.rabbitmq.port";

	static final String VIRTUAL_HOST = "spring.rabbitmq.virtual-host";

	static final String TLS = "spring.rabbitmq.ssl.enabled";

	private static final String CA_CERTIFICATE_FILE = "opencelium.worker.broker-ca-certificate-file";

	private static final String HOST = "spring.rabbitmq.host";

	private static final String USERNAME = "spring.rabbitmq.username";

	private static final String PASSWORD = "spring.rabbitmq.password";

	private static final String VALIDATE_CERTIFICATE = "spring.rabbitmq.ssl.validate-server-certificate";

	private static final String VERIFY_HOSTNAME = "spring.rabbitmq.ssl.verify-hostname";

	static final List<String> RABBITMQ_PROPERTIES = List.of(HOST, PORT, VIRTUAL_HOST, USERNAME, PASSWORD, TLS,
			VALIDATE_CERTIFICATE, VERIFY_HOSTNAME);

	private static final int LONGEST_NAME = 255;

	static WorkerProperties from(Environment environment) {
		Binder binder = Binder.get(environment);
		refuseWhenItStopsTheCheck(binder, VALIDATE_CERTIFICATE);
		refuseWhenItStopsTheCheck(binder, VERIFY_HOSTNAME);
		// Now, and not only at the first try to connect: a bad password property must stop the start.
		text(environment, PASSWORD);
		return new WorkerProperties(name(environment),
				DataDirectory.parse(required(DataDirectory.PROPERTY, text(environment, DataDirectory.PROPERTY))),
				new AmqpConnectionValues(host(environment), port(binder),
						required(VIRTUAL_HOST, text(environment, VIRTUAL_HOST)),
						text(environment, USERNAME).orElse(null), required(TLS, read(binder, TLS, Boolean.class)),
						text(environment, CA_CERTIFICATE_FILE).map(WorkerProperties::caCertificates).orElse(null)));
	}

	/// A new array at each call, because the connection zeroes it after use.
	static byte[] password(Environment environment) {
		return text(environment, PASSWORD).map(password -> password.getBytes(UTF_8)).orElseGet(() -> new byte[0]);
	}

	static <T> Optional<T> read(Binder binder, String property, Class<T> type) {
		try {
			return Optional.ofNullable(binder.bind(property, type).orElse(null));
		}
		// Without the cause: its text holds the value, which can be a password in the wrong property.
		catch (BindException ex) {
			throw new BootstrapPropertyException(property, property + " does not have a valid value.");
		}
	}

	/// The binder of Boot keeps a placeholder without a value as it is, so a lost env file would give it as the password.
	/// The text as written is resolved here, and only 1 time: a second time would refuse an escaped placeholder.
	private static Optional<String> text(Environment environment, String property) {
		var asWritten = new Binder(ConfigurationPropertySources.get(environment), PlaceholdersResolver.NONE);
		try {
			return read(asWritten, property, String.class).map(environment::resolveRequiredPlaceholders);
		}
		// Without the cause: its text holds the value, which can be the password.
		catch (IllegalArgumentException ex) {
			throw new BootstrapPropertyException(property, property + " has a placeholder without a value.",
					"Set the variable of the placeholder in " + EnvFileEnvironmentPostProcessor.FILE_NAME
							+ " next to the configuration file, or in the environment of the process, then start again.",
					null);
		}
	}

	private static <T> T required(String property, Optional<T> value) {
		return value.orElseThrow(() -> new BootstrapPropertyException(property, property + " is not set."));
	}

	private static String name(Environment environment) {
		String name = required(NAME, text(environment, NAME));
		if (name.isEmpty() || name.codePointCount(0, name.length()) > LONGEST_NAME || !name.equals(name.strip())
				|| name.codePoints().anyMatch(Character::isISOControl)) {
			throw new BootstrapPropertyException(NAME, NAME + " must have 1 to " + LONGEST_NAME
					+ " characters without a control character, and no space at its start or end.");
		}
		return name;
	}

	private static String host(Environment environment) {
		String host = required(HOST, text(environment, HOST));
		if (!ProxyAddress.isHost(host)) {
			throw new BootstrapPropertyException(HOST, HOST + " is not a host name or an IP address.");
		}
		return host;
	}

	private static int port(Binder binder) {
		int port = required(PORT, read(binder, PORT, Integer.class));
		if (port < 1 || port > ProxyAddress.MAX_PORT) {
			throw new BootstrapPropertyException(PORT,
					PORT + " is not a number from 1 to " + ProxyAddress.MAX_PORT + ".");
		}
		return port;
	}

	private static void refuseWhenItStopsTheCheck(Binder binder, String property) {
		if (!read(binder, property, Boolean.class).orElse(true)) {
			throw new BootstrapPropertyException(property,
					property + " stops the check of the certificate of RabbitMQ, which the worker always does.",
					"Remove " + property + ", then start again.", null);
		}
	}

	/// The error shows no content of the file: by mistake, it can be the one with the private key of the company.
	private static String caCertificates(String file) {
		// The setting of core takes the PEM text, so an admin can put the text here, also with the private key.
		if (file.contains("-----BEGIN")) {
			throw new BootstrapPropertyException(CA_CERTIFICATE_FILE,
					CA_CERTIFICATE_FILE + " has PEM text. It takes the path of a file.");
		}
		String pem;
		try {
			pem = Files.readString(Path.of(file));
		}
		catch (IOException | InvalidPathException ex) {
			throw new BootstrapPropertyException(CA_CERTIFICATE_FILE,
					"The file of " + CA_CERTIFICATE_FILE + " cannot be read: " + ex, ex);
		}
		if (TlsContext.certificatesOf(pem).isEmpty()) {
			throw new BootstrapPropertyException(CA_CERTIFICATE_FILE,
					file + " has no PEM certificate, or text that is not a certificate.");
		}
		return pem;
	}

}
