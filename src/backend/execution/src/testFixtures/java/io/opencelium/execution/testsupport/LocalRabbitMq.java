package io.opencelium.execution.testsupport;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/// The RabbitMQ server of the tests: `OC_TEST_RABBITMQ_URI`, default `amqp://guest:guest@localhost:5672`, and its management
/// API: `OC_TEST_RABBITMQ_MANAGEMENT_URI`, default `http://localhost:15672`, with the same login. Each test class makes its
/// own virtual host here before its first test, and [#close()] deletes it with the users of the class.
public final class LocalRabbitMq implements AutoCloseable {

	public static final String SERVER_VARIABLE = "OC_TEST_RABBITMQ_URI";

	public static final String DEFAULT_SERVER = "amqp://guest:guest@localhost:5672";

	public static final String MANAGEMENT_VARIABLE = "OC_TEST_RABBITMQ_MANAGEMENT_URI";

	public static final String DEFAULT_MANAGEMENT = "http://localhost:15672";

	private static final String PERMISSIONS_OF_OPENCELIUM = """
			{"configure": "^opencelium\\\\.", "write": "^opencelium\\\\.", "read": "^opencelium\\\\."}""";

	private static final String EACH_PERMISSION = """
			{"configure": ".*", "write": ".*", "read": ".*"}""";

	private static final int LONGEST_CONNECT_MILLIS = 5_000;

	/// A new virtual host starts processes on the broker, which takes some seconds on a busy computer.
	private static final int LONGEST_ANSWER_MILLIS = 30_000;

	private final URI server = uriOf(SERVER_VARIABLE, DEFAULT_SERVER);

	private final URI management = uriOf(MANAGEMENT_VARIABLE, DEFAULT_MANAGEMENT);

	private final BrokerUser owner = ownerIn(server);

	private final String virtualHost;

	private final List<BrokerUser> users = new ArrayList<>();

	/// Makes the virtual host `oc_test_<class>_<6 random chars>`. The login of the server has each permission there.
	public LocalRabbitMq(Class<?> testClass) {
		virtualHost = nameFor(testClass.getSimpleName());
		send("PUT", "/vhosts/" + virtualHost, "{}");
		send("PUT", permissionsOf(owner), EACH_PERMISSION);
	}

	public String host() {
		return server.getHost();
	}

	public int port() {
		return server.getPort();
	}

	public String virtualHost() {
		return virtualHost;
	}

	public BrokerUser newUser() {
		BrokerUser user = newUserWithoutPermission();
		send("PUT", permissionsOf(user), PERMISSIONS_OF_OPENCELIUM);
		return user;
	}

	public BrokerUser newUserWithoutPermission() {
		BrokerUser user = new BrokerUser(nameFor("user"), "Pw-" + UUID.randomUUID());
		send("PUT", "/users/" + user.name(), "{\"password\": \"" + user.password() + "\", \"tags\": \"\"}");
		users.add(user);
		return user;
	}

	@Override
	public void close() {
		users.forEach(user -> send("DELETE", "/users/" + user.name(), ""));
		send("DELETE", "/vhosts/" + virtualHost, "");
	}

	private String permissionsOf(BrokerUser user) {
		return "/permissions/" + virtualHost + "/" + user.name();
	}

	private static String nameFor(String text) {
		return "oc_test_" + text.toLowerCase(Locale.ROOT) + "_" + UUID.randomUUID().toString().substring(0, 6);
	}

	private static URI uriOf(String variable, String defaultUri) {
		try {
			return new URI(System.getenv().getOrDefault(variable, defaultUri));
		}
		catch (URISyntaxException ex) {
			// Without the cause: its text holds the address with the password.
			throw new IllegalStateException(variable + " is not a valid address.");
		}
	}

	private static BrokerUser ownerIn(URI server) {
		String login = server.getRawUserInfo();
		int colon = login == null ? -1 : login.indexOf(':');
		if (colon < 0) {
			throw new IllegalStateException(SERVER_VARIABLE + " must have a username and a password.");
		}
		return new BrokerUser(decode(login.substring(0, colon)), decode(login.substring(colon + 1)));
	}

	private static String decode(String value) {
		// The decoder reads a plus sign as a space, but in a URI it is a plus sign.
		return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
	}

	/// Without an HTTP client, because the build rules permit one only in the request client of the engine.
	private void send(String method, String path, String json) {
		byte[] body = json.getBytes(StandardCharsets.UTF_8);
		String login = Base64.getEncoder()
			.encodeToString((owner.name() + ":" + owner.password()).getBytes(StandardCharsets.UTF_8));
		String head = method + " /api" + path + " HTTP/1.1\r\nHost: " + management.getAuthority()
				+ "\r\nAuthorization: Basic " + login + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length
				+ "\r\nConnection: close\r\n\r\n";
		String answer;
		try (Socket socket = new Socket()) {
			socket.connect(new InetSocketAddress(management.getHost(), management.getPort()), LONGEST_CONNECT_MILLIS);
			socket.setSoTimeout(LONGEST_ANSWER_MILLIS);
			socket.getOutputStream().write(head.getBytes(StandardCharsets.UTF_8));
			socket.getOutputStream().write(body);
			answer = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException noAnswer) {
			throw new IllegalStateException("The RabbitMQ server of the tests does not answer at " + management
					+ ". Start it, or set " + SERVER_VARIABLE + " and " + MANAGEMENT_VARIABLE + ".", noAnswer);
		}
		if (!answer.startsWith("HTTP/1.1 2")) {
			throw new IllegalStateException("The management API at " + management + " refused " + method + " " + path + ": "
					+ answer.lines().findFirst().orElse("no answer"));
		}
	}

	public record BrokerUser(String name, String password) {

		@Override
		public String toString() {
			return "BrokerUser[name=" + name + "]";
		}

	}

}
