package io.opencelium.worker.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import io.opencelium.common.transport.WorkerName;
import io.opencelium.execution.request.ProxyAddress;
import io.opencelium.execution.secrets.TlsContext;
import io.opencelium.startup.BootstrapPropertyException;

public final class BootstrapProperties {

	public static final String NAME = "opencelium.worker.name";

	public static final String CA_CERTIFICATE_FILE = "opencelium.worker.broker-ca-certificate-file";

	public static final String HOST = "spring.rabbitmq.host";

	public static final String PORT = "spring.rabbitmq.port";

	public static final String VIRTUAL_HOST = "spring.rabbitmq.virtual-host";

	public static final String TLS = "spring.rabbitmq.ssl.enabled";

	public static final String USERNAME = "spring.rabbitmq.username";

	public static final String PASSWORD = "spring.rabbitmq.password";

	/// The variable of the placeholder that the setup writes for the broker password.
	public static final String PASSWORD_VARIABLE = "OC_BROKER_PASSWORD";

	public static final Path LINUX_DATA_DIRECTORY = Path.of("/var/lib/opencelium-worker");

	/// Not the one of core: on 1 host, a worker must not read the files of core.
	public static final Path SYSTEM_DIRECTORY = Path.of("/etc/opencelium-worker");

	private BootstrapProperties() {
	}

	/// The default of the worker name. Throws `UncheckedIOException` when Java finds no host name.
	public static String hostName() {
		try {
			return InetAddress.getLocalHost().getHostName();
		}
		catch (UnknownHostException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public static String name(String text) {
		if (!WorkerName.isCorrect(text)) {
			throw new BootstrapPropertyException(NAME, NAME + " must have 1 to " + WorkerName.MOST_CHARACTERS
					+ " characters without a control character or an invisible character. It can have normal spaces, but not"
					+ " at its start or end.");
		}
		return text;
	}

	public static String host(String text) {
		if (!ProxyAddress.isHost(text)) {
			throw new BootstrapPropertyException(HOST, HOST + " is not a host name or an IP address.");
		}
		return text;
	}

	public static int port(String text) {
		int port = converted(PORT, text, Integer.class);
		if (port < 1 || port > ProxyAddress.MAX_PORT) {
			throw new BootstrapPropertyException(PORT,
					PORT + " is not a number from 1 to " + ProxyAddress.MAX_PORT + ".");
		}
		return port;
	}

	public static boolean tls(String text) {
		return converted(TLS, text, Boolean.class);
	}

	/// The PEM text of the file. The error shows no content of it: by mistake, it can be the one with the private key of
	/// the company.
	public static String caCertificates(String file) {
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

	public static <T> Optional<T> read(Binder binder, String property, Class<T> type) {
		try {
			return Optional.ofNullable(binder.bind(property, type).orElse(null));
		}
		// Without the cause: its text holds the value, which can be a password in the wrong property.
		catch (BindException ex) {
			throw new BootstrapPropertyException(property, property + " does not have a valid value.");
		}
	}

	/// Converts the text as the binder of the start does.
	private static <T> T converted(String property, String text, Class<T> type) {
		var binder = new Binder(new MapConfigurationPropertySource(Map.of(property, text)));
		return read(binder, property, type)
				.orElseThrow(() -> new BootstrapPropertyException(property, property + " is not set."));
	}

}
