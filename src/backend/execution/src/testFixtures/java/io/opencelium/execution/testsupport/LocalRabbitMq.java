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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.stream.StreamSupport;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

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

	private static final String NOT_THE_QUEUES_OF_HEARTBEATS = "^opencelium\\\\.(?!heartbeats\\\\.)";

	private static final String EACH_PERMISSION = """
			{"configure": ".*", "write": ".*", "read": ".*"}""";

	private static final String WITHOUT_A_PLACE = """
			{"durable": true, "arguments": {"x-max-length": 0, "x-overflow": "reject-publish"}}""";

	private static final JsonMapper JSON = JsonMapper.builder().build();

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
		return newUser(newPassword());
	}

	public BrokerUser newUser(String password) {
		BrokerUser user = newUserWithoutPermission(password);
		send("PUT", permissionsOf(user), PERMISSIONS_OF_OPENCELIUM);
		return user;
	}

	public BrokerUser newUserWithoutPermission() {
		return newUserWithoutPermission(newPassword());
	}

	private BrokerUser newUserWithoutPermission(String password) {
		BrokerUser user = new BrokerUser(nameFor("user"), password);
		send("PUT", "/users/" + user.name(),
				JSON.createObjectNode().put("password", password).put("tags", "").toString());
		users.add(user);
		return user;
	}

	private static String newPassword() {
		return "Pw-" + UUID.randomUUID();
	}

	/// Takes 1 permission of OpenCelium away: `configure`, `write` or `read`. The broker closes the connections of the user.
	public void refuse(BrokerUser user, String permission) {
		limit(user, permission, "");
	}

	/// Takes 1 permission of OpenCelium away only for the queues of the heartbeats, so the user still has it for the exchange.
	public void refuseForTheQueuesOfHeartbeats(BrokerUser user, String permission) {
		limit(user, permission, NOT_THE_QUEUES_OF_HEARTBEATS);
	}

	private void limit(BrokerUser user, String permission, String names) {
		send("PUT", permissionsOf(user), PERMISSIONS_OF_OPENCELIUM.replaceAll("\"" + permission + "\": \"[^\"]*\"",
				Matcher.quoteReplacement("\"" + permission + "\": \"" + names + "\"")));
	}

	public void deleteExchange(String exchange) {
		send("DELETE", "/exchanges/" + virtualHost + "/" + exchange, "");
	}

	public void deleteQueue(String queue) {
		send("DELETE", "/queues/" + virtualHost + "/" + queue, "");
	}

	public boolean hasExchange(String exchange) {
		return isSuccess(answerTo("GET", "/exchanges/" + virtualHost + "/" + exchange, ""));
	}

	/// Gives the name of a new queue, which gets a copy of each later message of the exchange. Nobody sends a message with the
	/// routing key of this queue, so only an exchange of the type fanout fills it.
	public String newQueueOn(String exchange) {
		return newQueueOn(exchange, "{\"durable\": true}");
	}

	/// As [#newQueueOn], for an exchange that selects the queue by the routing key of a message.
	public String newQueueFor(String routingKey, String exchange) {
		String queue = newQueueOn(exchange);
		bind(queue, exchange, routingKey);
		return queue;
	}

	/// `false` when no queue got the message, also because the exchange does not exist.
	public boolean publish(String exchange, String routingKey, byte[] message) {
		String answer = answerTo("POST", "/exchanges/" + virtualHost + "/" + exchange + "/publish", """
				{"properties": {}, "routing_key": "%s", "payload": "%s", "payload_encoding": "base64"}"""
			.formatted(routingKey, Base64.getEncoder().encodeToString(message)));
		return isSuccess(answer) && jsonIn(answer).required("routed").booleanValue();
	}

	/// A queue without a place for a message, so the broker refuses each later message of the exchange.
	public void newFullQueueOn(String exchange) {
		newQueueOn(exchange, WITHOUT_A_PLACE);
	}

	/// As [#newFullQueueOn], for an exchange that selects the queue by the routing key of a message.
	public void newFullQueueFor(String routingKey, String exchange) {
		bind(newQueueOn(exchange, WITHOUT_A_PLACE), exchange, routingKey);
	}

	public Map<String, Map<String, Object>> queues() {
		Map<String, Map<String, Object>> queues = new HashMap<>();
		for (JsonNode queue : jsonIn(send("GET", "/queues/" + virtualHost, ""))) {
			queues.put(queue.required("name").textValue(),
					JSON.convertValue(queue.required("arguments"), new TypeReference<>() {
					}));
		}
		return queues;
	}

	private String newQueueOn(String exchange, String properties) {
		String queue = nameFor("queue");
		send("PUT", "/queues/" + virtualHost + "/" + queue, properties);
		bind(queue, exchange, queue);
		return queue;
	}

	private void bind(String queue, String exchange, String routingKey) {
		send("POST", "/bindings/" + virtualHost + "/e/" + exchange + "/q/" + queue,
				"{\"routing_key\": \"" + routingKey + "\"}");
	}

	/// Takes the messages out of the queue, the oldest one first.
	public List<byte[]> takeMessages(String queue) {
		String answer = send("POST", "/queues/" + virtualHost + "/" + queue + "/get",
				"{\"count\": 1000, \"ackmode\": \"ack_requeue_false\", \"encoding\": \"base64\"}");
		return StreamSupport.stream(jsonIn(answer).spliterator(), false)
			.map(message -> Base64.getDecoder().decode(message.required("payload").textValue()))
			.toList();
	}

	private JsonNode jsonIn(String answer) {
		try {
			return JSON.readTree(answer.substring(answer.indexOf("\r\n\r\n")));
		}
		catch (JsonProcessingException ex) {
			throw new IllegalStateException("The management API at " + management + " gave no JSON text.", ex);
		}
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

	private String send(String method, String path, String json) {
		String answer = answerTo(method, path, json);
		if (!isSuccess(answer)) {
			throw new IllegalStateException("The management API at " + management + " refused " + method + " " + path + ": "
					+ answer.lines().findFirst().orElse("no answer"));
		}
		return answer;
	}

	private static boolean isSuccess(String answer) {
		return answer.startsWith("HTTP/1.1 2");
	}

	/// Without an HTTP client, because the build rules permit one only in the request client of the engine.
	private String answerTo(String method, String path, String json) {
		byte[] body = json.getBytes(StandardCharsets.UTF_8);
		String login = Base64.getEncoder()
			.encodeToString((owner.name() + ":" + owner.password()).getBytes(StandardCharsets.UTF_8));
		String head = method + " /api" + path + " HTTP/1.1\r\nHost: " + management.getAuthority()
				+ "\r\nAuthorization: Basic " + login + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length
				+ "\r\nConnection: close\r\n\r\n";
		try (Socket socket = new Socket()) {
			socket.connect(new InetSocketAddress(management.getHost(), management.getPort()), LONGEST_CONNECT_MILLIS);
			socket.setSoTimeout(LONGEST_ANSWER_MILLIS);
			socket.getOutputStream().write(head.getBytes(StandardCharsets.UTF_8));
			socket.getOutputStream().write(body);
			return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException noAnswer) {
			throw new IllegalStateException("The RabbitMQ server of the tests does not answer at " + management
					+ ". Start it, or set " + SERVER_VARIABLE + " and " + MANAGEMENT_VARIABLE + ".", noAnswer);
		}
	}

	public record BrokerUser(String name, String password) {

		@Override
		public String toString() {
			return "BrokerUser[name=" + name + "]";
		}

	}

}
