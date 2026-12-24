package io.opencelium.execution.node;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.RecordedLog;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.exists;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.login;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.response;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.aRun;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * No log line, no result and no exception of an {@code operation} node shows a value: not the value of a public item, of
 * a protected item or of a step item, not a fixed text of the node, and not a part of a response. This is true for a
 * success and for each kind of failure.
 * <p>
 * Each logger writes each level here. Apache HttpClient writes each header and each byte of a request to its loggers
 * below {@code org.apache.hc.client5.http} at the levels below INFO. The configuration of both applications keeps those
 * loggers at INFO, so the test does not examine these lines.
 */
class NodeLogTest {

	private static final String HTTP_CLIENT = " org.apache.hc.client5.http.";

	/** The first check shows that the backend gets the lines of a library with the value. */
	@Test
	void theLogHasNoValueOfTheConnectorAndOfTheNodeWhenEachLoggerWritesEachLevel(@TempDir Path backend)
			throws Exception {
		String secret = "Credential-" + UUID.randomUUID();
		String encoded = Base64.getEncoder().encodeToString((secret + ":7").getBytes(StandardCharsets.UTF_8));

		List<String> lines = RecordedLog.linesOf(NodeRuns.class, secret, backend);

		String examined = String.join("\n", lines.stream().filter(line -> !isOffInBothApplications(line)).toList());
		assertAll(
				() -> assertTrue(lines.stream().anyMatch(line -> isOffInBothApplications(line) && line.contains(secret)),
						"a line of the HTTP client with the value"),
				() -> assertFalse(examined.contains(secret), "the value in a log line"),
				() -> assertFalse(examined.contains(encoded), "the Base64 form of the value in a log line"));
	}

	private static boolean isOffInBothApplications(String line) {
		return line.startsWith("TRACE" + HTTP_CLIENT) || line.startsWith("DEBUG" + HTTP_CLIENT);
	}

	/** Executes a node with each kind of result. It is public, because the test makes it by its name. */
	public static final class NodeRuns implements Function<String, List<String>> {

		@Override
		public List<String> apply(String secret) {
			try (EvaluationThreads evaluations = new EvaluationThreads()) {
				HttpServer system = startTheExternalSystem(secret);
				try {
					new SecretNodes(actionWith(evaluations), "http://127.0.0.1:" + system.getAddress().getPort(), secret)
						.execute();
				}
				finally {
					system.stop(0);
				}
			}
			catch (IOException noServer) {
				throw new UncheckedIOException(noServer);
			}
			return RecordedLog.lines();
		}

		/**
		 * The external system is a plain server of the JDK, because it writes nothing to the log of the test. Each response
		 * has the secret. The status code is 404 for the path {@code /missing} and else 200, and the body has 1,001 levels
		 * for the path {@code /deep}.
		 */
		private static HttpServer startTheExternalSystem(String secret) throws IOException {
			HttpServer system = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			system.createContext("/", exchange -> {
				try (exchange) {
					exchange.getRequestBody().readAllBytes();
					String path = exchange.getRequestURI().getPath();
					String deep = path.equals("/deep") ? "[".repeat(1_000) + "]".repeat(1_000) : "[]";
					byte[] body = "{ \"token\": \"%1$s\", \"key\": \"%1$s\", \"deep\": %2$s }".formatted(secret, deep)
						.getBytes(StandardCharsets.UTF_8);
					exchange.getResponseHeaders().set("Content-Type", "application/json");
					exchange.getResponseHeaders().set("X-Key", secret);
					exchange.sendResponseHeaders(path.equals("/missing") ? 404 : 200, body.length);
					exchange.getResponseBody().write(body);
				}
			});
			system.start();
			return system;
		}

	}

	/**
	 * The nodes of the run. The secret is the value of the public item {@code team}, of the protected item
	 * {@code password} and of the step item {@code token}, and it is a fixed text of some nodes.
	 *
	 * @param system the external system as {@code scheme://host:port}
	 */
	private record SecretNodes(NodeAction action, String system, String secret) {

		/** The node needs the authentication step {@code login}, and each kind of item is in its request. */
		private static final String EACH_ITEM = """
				"request": { "query": { "key": "{password}" },
				             "header": { "Authorization": "{bearer}", "X-Key": "{credentials} {encodedTeam}" } }""";

		void execute() throws IOException {
			NodeConnectorFixture withACondition = aConnector().withResponses(response("200", exists("body.$.key")));
			String closedSystem = "http://127.0.0.1:" + aClosedPort();

			assertCodes("a success", List.of(), result(operationOf("POST", "{url}/" + secret + "/{token}", """
					"request": { "header": { "Authorization": "{bearer}", "X-Key": "%1$s" },
					             "body": { "password": "{password}", "team": "{team}", "note": "%1$s" } }"""
				.formatted(secret)), aConnector(), secret));
			assertCodes("the status code 404", List.of(NodeErrorCode.STATUS_CODE),
					result(getWithEachItem("{url}/missing"), aConnector(), secret));
			assertCodes("an error condition", List.of(NodeErrorCode.ERROR_CONDITION),
					result(getWithEachItem("{url}/private"), withACondition, secret));
			assertCodes("a response above a limit", List.of(NodeErrorCode.ABOVE_LIMIT),
					result(getWithEachItem("{url}/deep"), withACondition, secret));
			assertCodes("no server at the port", List.of(NodeErrorCode.NO_CONNECTION),
					result(getWithEachItem(closedSystem + "/" + secret),
							aConnector().withAcceptedAddresses(system, closedSystem), secret));
			assertCodes("a failed authentication step", List.of(NodeErrorCode.STATUS_CODE),
					result(getWithEachItem("{url}/private"), aConnector().withSteps(login("{url}/missing")), secret));
			assertCodes("an authentication step that the engine cannot make", List.of(NodeErrorCode.INCORRECT_VALUE),
					result(withHeader("{token}"), aConnector(), secret + "\r\n"));
			assertCodes("an incorrect fixed field", List.of(NodeErrorCode.INCORRECT_VALUE),
					result(withHeader(secret + "\r\n"), aConnector(), secret));
			assertCodes("an incorrect filled field", List.of(NodeErrorCode.INCORRECT_VALUE),
					result(withHeader("{password}"), aConnector(), secret + "\r\n"));
			assertCodes("an incorrect filled field after an authentication step", List.of(NodeErrorCode.INCORRECT_VALUE),
					result(withHeader("{token}\r\n"), aConnector(), secret));
			assertCodes("a new address", List.of(NodeErrorCode.NEW_ADDRESS),
					result(getWithEachItem("https://localhost/" + secret), aConnector(), secret));
			assertARefusalShowsNoValue();
		}

		/** The engine refuses a node with a reference, and its exception can come into a log. */
		private void assertARefusalShowsNoValue() {
			NodeInput withAReference = node("getPrivate_1", withHeader("{#global." + secret + "}"), aConnector().build());

			IllegalArgumentException refusal = assertThrowsExactly(IllegalArgumentException.class,
					() -> action.prepare(withAReference));

			for (Throwable cause = refusal; cause != null; cause = cause.getCause()) {
				assertFalse(cause.toString().contains(secret), "the value in an exception");
			}
		}

		/** Prepares and executes the node. The assertion fails when the text of the prepared node shows a value. */
		private NodeResult result(String json, NodeConnectorFixture connector, String password) {
			return switch (action.prepare(node("getPrivate_1", json, connector.build()))) {
				case PreparedNode prepared -> {
					assertFalse(prepared.toString().contains(secret), "the value in the text of the prepared node");
					yield action.send(prepared, List.of(), aRun(),
							FakeNodeSecrets.withProtectedValue("password", password));
				}
				case IncorrectNode incorrect -> incorrect;
			};
		}

		/** Asserts the codes of the result, and that the text of the result, which has its messages, shows no value. */
		private void assertCodes(String description, List<NodeErrorCode> codes, NodeResult result) {
			assertEquals(codes, switch (result) {
				case NodeResult.Done _ -> List.of();
				case NodeResult.FailedRequest failed -> List.of(failed.code());
				case IncorrectNode incorrect -> incorrect.errors().stream().map(NodeError::code).toList();
			}, description);
			assertFalse(result.toString().contains(secret), "the value in the result for " + description);
		}

		private NodeConnectorFixture aConnector() {
			return NodeConnectorFixture.aConnector(system).withPublicItem("team", secret);
		}

		private static String getWithEachItem(String url) {
			return operationOf("GET", url, EACH_ITEM);
		}

		private static String withHeader(String value) {
			return operationOf("GET", "{url}/private", "\"request\": { \"header\": { \"X-Key\": " + jsonOf(value) + " } }");
		}

		/** A port of the loopback address on which no server listens: a free port, closed again at once. */
		private static int aClosedPort() throws IOException {
			try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }))) {
				return socket.getLocalPort();
			}
		}

	}

}
