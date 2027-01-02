package io.opencelium.core.setup.steps;

import java.io.IOException;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProtocolFamily;
import java.net.StandardProtocolFamily;
import java.nio.channels.ServerSocketChannel;
import java.util.List;
import java.util.Optional;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.setup.values.SetupValue;

public final class PortStep implements SetupStep<SetupContext> {

	/** The same default as {@code server.port} in the application's own configuration file. */
	static final int DEFAULT_PORT = 9090;

	private static final String RANGE_MESSAGE = "Please enter a port number between 1 and 65535.";

	private static final String HELP = """
			The HTTP port of the web interface and the API: http://<host>:<port>. The port must be free. A port
			below 1024 needs the root user on Linux.""";

	private final int defaultPort;

	public PortStep() {
		this(DEFAULT_PORT);
	}

	PortStep(int defaultPort) {
		this.defaultPort = defaultPort;
	}

	@Override
	public String name() {
		return "Web port";
	}

	@Override
	public List<SetupValue<?>> values() {
		return List.of(port());
	}

	private SetupValue<Integer> port() {
		return SetupValue.of("port", "Web port", HELP, String.valueOf(defaultPort), PortStep::check, Integer::valueOf)
				.property(SetupProperty.number(BootstrapProperties.SERVER_PORT));
	}

	@Override
	public void run(SetupContext context, Prompter prompter) {
		context.setPort(context.ask(port(), prompter));
	}

	static Optional<String> check(String value) {
		int port;
		try {
			port = Integer.parseInt(value);
		}
		catch (NumberFormatException ex) {
			return Optional.of(RANGE_MESSAGE);
		}
		if (port < 1 || port > 65535) {
			return Optional.of(RANGE_MESSAGE);
		}
		// A listener of either family makes the port unusable, and on macOS a bind on IPv6 alone does not see a
		// listener on IPv4.
		return probe(port, StandardProtocolFamily.INET, InetAddress.ofLiteral("0.0.0.0"))
				.or(() -> probe(port, StandardProtocolFamily.INET6, InetAddress.ofLiteral("::")));
	}

	private static Optional<String> probe(int port, ProtocolFamily family, InetAddress wildcard) {
		try (ServerSocketChannel channel = ServerSocketChannel.open(family)) {
			channel.bind(new InetSocketAddress(wildcard, port));
			return Optional.empty();
		}
		catch (UnsupportedOperationException ex) {
			// This family is not available on the host (for example IPv6 switched off): nothing to collide with.
			return Optional.empty();
		}
		catch (BindException ex) {
			// Linux refuses a port below 1024 to a normal user with "Permission denied"; everything else is in use.
			boolean permission = ex.getMessage() != null && ex.getMessage().contains("Permission denied");
			return Optional.of(permission ? "Port " + port + " cannot be opened by this user."
					: "Port " + port + " is in use.");
		}
		catch (IOException ex) {
			return Optional.of("Port " + port + " cannot be opened: " + ex.getMessage() + ".");
		}
	}

}
