package io.opencelium.execution.node;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.common.invoker.RefusalRule;
import io.opencelium.common.workflow.OnError;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.FakeWait;
import io.opencelium.execution.testsupport.fake.MovedClock;
import io.opencelium.execution.testsupport.fake.RecordedLog;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.noElementForm;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.exists;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.login;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.response;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.aRun;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.send;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.sendWithRepeats;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withRetry;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSecretVariable;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.withSplit;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.TICKETS;
import static io.opencelium.execution.testsupport.fixture.SplitFixture.upToBytes;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * No log line, no result and no exception of a node shows a value: not the value of a public item, of a protected item or
 * of a step item, not a fixed text of the node, not a value of the run, not a secret global variable, not the text of a
 * refusal rule, and not a part of a response. This is true for a success and for each kind of failure.
 * <p>
 * Each logger writes each level here. Apache HttpClient writes each header and each byte of a request to its loggers
 * below {@code org.apache.hc.client5.http} at the levels below INFO. The configuration of both applications keeps those
 * loggers at INFO, so the test does not examine these lines.
 */
class NodeLogTest {

	private static final String HTTP_CLIENT = " org.apache.hc.client5.http.";

	private static final String RETRY_AFTER_SECONDS = "735192648301";

	private static final String RETRY_AFTER_DATE = "Wed, 02 Jan 2030 02:17:43 GMT";

	/** The text of a {@link Duration} shows the seconds as 204220180 hours. */
	private static final List<String> FORMS_OF_RETRY_AFTER = List.of(RETRY_AFTER_SECONDS, "204220180", "02:17:43",
			"PT17M43S");

	@Test
	void theLogHasNoValueOfTheConnectorAndOfTheNodeWhenEachLoggerWritesEachLevel(@TempDir Path backend)
			throws Exception {
		assertNoValueInTheLogOf(NodeRuns.class, backend);
	}

	@Test
	void theLogHasNoValueOfTheRunWhenAFilledNodeHasEachKindOfResult(@TempDir Path backend) throws Exception {
		assertNoValueInTheLogOf(FilledNodeRuns.class, backend);
	}

	@Test
	void theLogHasNoPartOfASecretGlobalVariableWhenItsNodeHasEachKindOfResult(@TempDir Path backend) throws Exception {
		assertNoValueInTheLogOf(SecretVariableRuns.class, backend);
	}

	@Test
	void theLogHasNoValueWhenTheNodeRepeatsItsFailedRequest(@TempDir Path backend) throws Exception {
		assertNoValueInTheLogOf(RepeatedNodeRuns.class, backend);
	}

	@Test
	void theLogHasNoValueOfAnElementWhenANodeSendsItsListInParts(@TempDir Path backend) throws Exception {
		assertNoValueInTheLogOf(DividedNodeRuns.class, backend);
	}

	@Test
	void theLogHasNoFormOfRetryAfterWhenAFailedRequestGetsTheHeader(@TempDir Path backend) throws Exception {
		List<String> lines = RecordedLog.linesOf(RetryAfterRuns.class, RETRY_AFTER_SECONDS, backend);

		for (String header : List.of(RETRY_AFTER_SECONDS, RETRY_AFTER_DATE)) {
			assertTrue(lines.stream().anyMatch(line -> isOffInBothApplications(line) && line.contains(header)),
					"a line of the HTTP client with the header " + header);
		}
		String examined = linesOfBothApplications(lines);
		for (String form : FORMS_OF_RETRY_AFTER) {
			assertFalse(examined.contains(form), form + " in a log line");
		}
	}

	@Test
	void theLogHasNoFormOfRetryAfterWhenTheExternalSystemRefusesAnOperationNodeAndItsAuthenticationStep(
			@TempDir Path backend) throws Exception {
		List<String> lines = RecordedLog.linesOf(RefusedNodeRuns.class, RETRY_AFTER_SECONDS, backend);

		assertTrue(lines.stream().anyMatch(line -> isOffInBothApplications(line) && line.contains(RETRY_AFTER_SECONDS)),
				"a line of the HTTP client with the header");
		String examined = linesOfBothApplications(lines);
		for (String form : FORMS_OF_RETRY_AFTER) {
			assertFalse(examined.contains(form), form + " in a log line");
		}
	}

	@Test
	void theLogHasNoTextOfARefusalRuleWhenTheRuleAppliesToANodeAndToItsAuthenticationStep(@TempDir Path backend)
			throws Exception {
		assertNoValueInTheLogOf(RefusalRuleRuns.class, backend);
	}

	/**
	 * The first check shows that the backend gets the lines of a library with the value. The end of the value has 12 random
	 * characters, so a line with it shows a part of the value.
	 */
	private static void assertNoValueInTheLogOf(Class<? extends Function<String, List<String>>> run, Path backend)
			throws Exception {
		String secret = "Credential-" + UUID.randomUUID();
		String end = secret.substring(secret.length() - 12);
		String encoded = Base64.getEncoder().encodeToString((secret + ":7").getBytes(StandardCharsets.UTF_8));

		List<String> lines = RecordedLog.linesOf(run, secret, backend);

		String examined = linesOfBothApplications(lines);
		assertAll(
				() -> assertTrue(lines.stream().anyMatch(line -> isOffInBothApplications(line) && line.contains(secret)),
						"a line of the HTTP client with the value"),
				() -> assertFalse(examined.contains(secret), "the value in a log line"),
				() -> assertFalse(examined.contains(end), "the end of the value in a log line"),
				() -> assertFalse(examined.contains(encoded), "the Base64 form of the value in a log line"));
	}

	private static String linesOfBothApplications(List<String> lines) {
		return String.join("\n", lines.stream().filter(line -> !isOffInBothApplications(line)).toList());
	}

	private static boolean isOffInBothApplications(String line) {
		return line.startsWith("TRACE" + HTTP_CLIENT) || line.startsWith("DEBUG" + HTTP_CLIENT);
	}

	/** Executes a node with each kind of result. It is public, because the test makes it by its name. */
	public static final class NodeRuns implements Function<String, List<String>> {

		@Override
		public List<String> apply(String secret) {
			return ExternalSystem.linesOf(secret, SecretNodes::execute);
		}

	}

	/** Executes a node with values of the run and with each kind of result. The test makes this class by its name too. */
	public static final class FilledNodeRuns implements Function<String, List<String>> {

		@Override
		public List<String> apply(String secret) {
			return ExternalSystem.linesOf(secret, SecretNodes::executeWithValuesOfTheRun);
		}

	}

	/** Executes a node with a secret global variable and with each kind of result. The test makes it by its name too. */
	public static final class SecretVariableRuns implements Function<String, List<String>> {

		@Override
		public List<String> apply(String secret) {
			return ExternalSystem.linesOf(secret, SecretNodes::executeWithASecretGlobalVariable);
		}

	}

	/** Executes nodes whose tries all fail. The test makes this class by its name too. */
	public static final class RepeatedNodeRuns implements Function<String, List<String>> {

		@Override
		public List<String> apply(String secret) {
			return ExternalSystem.linesOf(secret, SecretNodes::executeWithRepeats);
		}

	}

	/** It is public, because the test makes it by its name. */
	public static final class DividedNodeRuns implements Function<String, List<String>> {

		@Override
		public List<String> apply(String secret) {
			return ExternalSystem.linesOf(secret, SecretNodes::executeWithADividedList);
		}

	}

	/** It is public, because the test makes it by its name. */
	public static final class RetryAfterRuns implements Function<String, List<String>> {

		@Override
		public List<String> apply(String seconds) {
			return ExternalSystem.linesOf(seconds, SecretNodes::executeWithRetryAfter);
		}

	}

	/** It is public, because the test makes it by its name. */
	public static final class RefusedNodeRuns implements Function<String, List<String>> {

		@Override
		public List<String> apply(String seconds) {
			return ExternalSystem.linesOf(seconds, SecretNodes::executeWithARefusal);
		}

	}

	/** It is public, because the test makes it by its name. */
	public static final class RefusalRuleRuns implements Function<String, List<String>> {

		@Override
		public List<String> apply(String secret) {
			return ExternalSystem.linesOf(secret, SecretNodes::executeWithARefusalRule);
		}

	}

	/** The external system of 1 run. */
	private static final class ExternalSystem {

		/** Executes the nodes with the external system, and gives each line of the log. */
		static List<String> linesOf(String secret, Consumer<SecretNodes> nodes) {
			try (EvaluationThreads evaluations = new EvaluationThreads()) {
				HttpServer system = start(secret);
				try {
					MovedClock clock = new MovedClock(Instant.parse("2030-01-02T02:00:00Z"));
					nodes.accept(new SecretNodes(actionWith(evaluations, clock), clock,
							"http://127.0.0.1:" + system.getAddress().getPort(), secret));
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
		 * has the secret.
		 */
		private static HttpServer start(String secret) throws IOException {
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
					int statusCode = switch (path) {
						case "/missing" -> 404;
						case "/busy" -> 503;
						case "/limited", "/limited-until" -> 429;
						default -> 200;
					};
					if (statusCode == 429) {
						exchange.getResponseHeaders()
							.set("Retry-After", path.equals("/limited") ? secret : RETRY_AFTER_DATE);
					}
					exchange.sendResponseHeaders(statusCode, body.length);
					exchange.getResponseBody().write(body);
				}
			});
			system.start();
			return system;
		}

	}

	/**
	 * The nodes of the run. The secret is the value of the public item {@code team}, of the protected item
	 * {@code password} and of the step item {@code token}, and it is a fixed text and a value of the run of some nodes.
	 *
	 * @param system the external system as {@code scheme://host:port}
	 */
	private record SecretNodes(NodeAction action, MovedClock clock, String system, String secret) {

		/** The node needs the authentication step {@code login}, and each kind of item is in its request. */
		private static final String EACH_ITEM = """
				"request": { "query": { "key": "{password}" },
				             "header": { "Authorization": "{bearer}", "X-Key": "{credentials} {encodedTeam}" } }""";

		/** An address where no server listens. */
		private static final String CLOSED = "http://127.0.0.1:1";

		void execute() {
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

		/** Each value of the run has the secret, and so has a fixed text of the node. */
		void executeWithValuesOfTheRun() {
			assertCodes("a success", List.of(), filledResult(operationOf("POST", "{url}/{#getTicket_1.rs.body.$.value}", """
					"request": { "query": { "key": "{#getTicket_1.rs.body.$.values}" },
					             "header": { "Authorization": "{bearer}", "X-Key": "%1$s {#getTicket_1.rs.body.$.value}" },
					             "body": { "value": "{#getTicket_1.rs.body.$.value}", "note": "%1$s",
					                       "text": { "$oc_expr": "lower({#getTicket_1.rs.body.$.value})" } } }"""
				.formatted(secret))));
			assertCodes("a success of a request node", List.of(), result(node("createTicket_1", """
					{ "type": "request", "method": "POST", "url": "%s/{#getTicket_1.rs.body.$.value}",
					  "request": { "header": { "X-Key": "{#getTicket_1.rs.body.$.value}" },
					               "body": "{#getTicket_1.rs.body.$.values}" } }""".formatted(system))));
			assertCodes("the status code 404", List.of(NodeErrorCode.STATUS_CODE),
					filledResult(operationOf("GET", "{url}/missing", """
							"request": { "query": { "key": "{#getTicket_1.rs.body.$.value}" } }""")));
			assertCodes("a missing value next to a value", List.of(NodeErrorCode.MISSING_VALUE),
					filledResult(withHeader("{#getTicket_1.rs.body.$.value} {#getTicket_1.rs.body.$.none}")));
			assertCodes("a value with a wrong type", List.of(NodeErrorCode.WRONG_TYPE),
					filledResult(withHeader("{#getTicket_1.rs.body.$.values}")));
			assertCodes("a value with a line break", List.of(NodeErrorCode.INCORRECT_VALUE),
					filledResult(withHeader("{#getTicket_1.rs.body.$.line}")));
			assertCodes("an error in an expression", List.of(NodeErrorCode.INCORRECT_VALUE),
					filledResult(operationOf("GET", "{url}/private", """
							"request": { "query": { "key": { "$oc_expr": "number({#getTicket_1.rs.body.$.value})" } } }""")));
			assertCodes("an unknown format", List.of(NodeErrorCode.UNKNOWN_FORMAT),
					filledResult(operationOf("POST", "{url}/private", """
							"contentType": "{#getTicket_1.rs.body.$.type}", "request": { "body": 7 }""")));
			assertCodes("a new address", List.of(NodeErrorCode.NEW_ADDRESS),
					filledResult(operationOf("https://{#getTicket_1.rs.body.$.value}/private")));
			assertCodes("a username in the URL", List.of(NodeErrorCode.INCORRECT_VALUE),
					filledResult(operationOf(system.replace("://", "://{#getTicket_1.rs.body.$.value}@") + "/private")));
			assertASecretMarkShowsNoValue();
		}

		/** The success has the secret in each form that a header permits, also in its Base64 form. */
		void executeWithASecretGlobalVariable() {
			String bearer = "\"header\": { \"Authorization\": \"Bearer {#global.token}\" }";

			assertCodes("a success", List.of(), secretResult(system + "/private", secret, """
					"header": { "X-Key": "{#global.token}", "Authorization": "Bearer {#global.token}",
					            "X-Text": { "$oc_expr": "concat('Bearer ', {#global.token})" },
					            "X-Basic": { "$oc_expr": "base64(concat({#global.token}, ':7'))" } }"""));
			assertCodes("the status code 404", List.of(NodeErrorCode.STATUS_CODE),
					secretResult(system + "/missing", secret, bearer));
			assertCodes("no server at the port", List.of(NodeErrorCode.NO_CONNECTION),
					secretResult(CLOSED + "/private", secret, bearer));
			assertCodes("a new address", List.of(NodeErrorCode.NEW_ADDRESS),
					secretResult("https://localhost/private", secret, bearer));
			assertCodes("a new address from the run", List.of(NodeErrorCode.NEW_ADDRESS),
					secretResult("https://{#getTicket_1.rs.body.$.value}/private", secret, bearer));
			assertCodes("the secret in another place", List.of(NodeErrorCode.SECRET_PLACE),
					secretResult(system + "/private", secret, "\"body\": { \"key\": \"{#global.token}\" }"));
			assertCodes("a secret with a line break", List.of(NodeErrorCode.INCORRECT_VALUE),
					secretResult(system + "/private", secret + "\r\n", bearer));
			assertCodes("a function that does not copy the secret", List.of(NodeErrorCode.SECRET_NOT_PERMITTED),
					secretResult(system + "/private", secret, """
							"header": { "X-Key": { "$oc_expr": "lower({#global.token})" } }"""));
			assertCodes("the secret as the media type", List.of(NodeErrorCode.UNKNOWN_FORMAT),
					secretResult(system + "/private", "application/xml; key=" + secret, """
							"header": { "Content-Type": "{#global.token}" }, "body": 7"""));
		}

		void executeWithRepeats() {
			assertCodes("the status code 503", List.of(NodeErrorCode.STATUS_CODE),
					repeatedResult(node("getPrivate_1", getWithEachItem("{url}/busy"), aConnector().build())));
			assertCodes("an authentication step with the status code 503", List.of(NodeErrorCode.STATUS_CODE),
					repeatedResult(node("getPrivate_1", getWithEachItem("{url}/private"),
							aConnector().withSteps(login("{url}/busy")).build())));
			for (String url : List.of(system + "/busy", CLOSED + "/busy")) {
				assertCodes("a secret global variable at " + url,
						List.of(url.startsWith(system) ? NodeErrorCode.STATUS_CODE : NodeErrorCode.NO_CONNECTION),
						repeatedResult(withSecretVariable(node("sendMessage_1", """
								{ "type": "request", "method": "POST", "url": "%s", "request": {
								    "header": { "Authorization": "Bearer {#global.token}" },
								    "body": { "text": "{#getTicket_1.rs.body.$.value}" } } }""".formatted(url)),
								"token", system, CLOSED)));
			}
		}

		/** Each element has the secret, and each failed request is an error of its own. */
		void executeWithADividedList() {
			List<String> tickets = List.of(secret + "-1", secret + "-2");
			String tooLarge = secret + "x".repeat(1000);

			assertCodes("a success", List.of(), dividedResult(system + "/tickets", tickets));
			assertCodes("the status code 404 for each request",
					List.of(NodeErrorCode.STATUS_CODE, NodeErrorCode.STATUS_CODE),
					dividedResult(system + "/missing", tickets));
			assertCodes("no server at the port for each request",
					List.of(NodeErrorCode.NO_CONNECTION, NodeErrorCode.NO_CONNECTION),
					dividedResult(CLOSED + "/tickets", tickets));
			assertCodes("an element that is too large", List.of(NodeErrorCode.ELEMENT_TOO_LARGE),
					dividedResult(system + "/tickets", List.of(secret, tooLarge)));
		}

		private NodeResult dividedResult(String url, List<String> tickets) {
			NodeInput node = node("createTickets_1", """
					{ "type": "request", "method": "POST", "url": "%s", "request": { "body": { "tickets": "%s" } } }"""
				.formatted(url, TICKETS));
			return result(preparedOperation(action, withSplit(node, upToBytes(1000, 1, OnError.CONTINUE))),
					valuesOfTheRun().withValue(TICKETS, tickets));
		}

		/** The date is over after the first wait of the second node. */
		void executeWithRetryAfter() {
			assertWaitsWithoutAFormOfRetryAfter(List.of(), "/limited");
			assertWaitsWithoutAFormOfRetryAfter(List.of(Duration.ofSeconds(1_063), Duration.ZERO), "/limited-until");
		}

		private void assertWaitsWithoutAFormOfRetryAfter(List<Duration> waits, String path) {
			FakeWait wait = new FakeWait(clock);

			NodeResult result = sendWithRepeats(action, withRetry(node("getPrivate_1", getOf(system + path)), 3, 1),
					List.of(), valuesOfTheRun(), aRun(), FakeNodeSecrets.none(), wait);

			assertEquals(waits, wait.lengths(), "the waits for " + path);
			NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
			for (String form : FORMS_OF_RETRY_AFTER) {
				assertFalse(failed.toString().contains(form), form + " in the text of the result");
				assertFalse(failed.message().contains(form), form + " in the message");
			}
		}

		void executeWithARefusal() {
			for (String path : List.of("/limited", "/limited-until")) {
				assertTellsOfTooManyRequests("the node at " + path,
						node("getPrivate_1", operationOf("{url}" + path), anotherConnector().build()));
				assertTellsOfTooManyRequests("the authentication step at " + path,
						node("getPrivate_1", getWithEachItem("{url}/private"),
								anotherConnector().withSteps(login("{url}" + path)).build()));
			}
		}

		/** The secret is the text of the rules, and each response has it. */
		void executeWithARefusalRule() {
			RefusalRule[] rules = { new RefusalRule("200", secret), new RefusalRule("404", secret) };
			String password = "Password-" + UUID.randomUUID();

			assertCodes("a refused node with the status code 200", List.of(NodeErrorCode.ERROR_CONDITION),
					result(operationOf("{url}/private"), anotherConnector().withRefusalRules(rules), password));
			assertCodes("a refused node with the status code 404", List.of(NodeErrorCode.STATUS_CODE),
					result(operationOf("{url}/missing"), anotherConnector().withRefusalRules(rules), password));
			assertCodes("a refused authentication step with the status code 200", List.of(NodeErrorCode.ERROR_CONDITION),
					result(getWithEachItem("{url}/private"), anotherConnector().withRefusalRules(rules), password));
			assertCodes("a refused authentication step with the status code 404", List.of(NodeErrorCode.STATUS_CODE),
					result(getWithEachItem("{url}/private"),
							anotherConnector().withSteps(login("{url}/missing")).withRefusalRules(rules), password));
		}

		/** The seconds of the header are the secret of this run, so the connector has another value. */
		private NodeConnectorFixture anotherConnector() {
			return NodeConnectorFixture.aConnector(system);
		}

		private void assertTellsOfTooManyRequests(String description, NodeInput node) {
			NodeResult result = sendWithRepeats(action, node, List.of(), valuesOfTheRun(), aRun(),
					FakeNodeSecrets.withProtectedValue("password", "Password-" + UUID.randomUUID()), new FakeWait(clock));

			NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result, description);
			assertTrue(failed.message().contains("too many requests"), description + ": " + failed.message());
			for (String form : FORMS_OF_RETRY_AFTER) {
				assertFalse(failed.toString().contains(form), form + " in the text of the result for " + description);
				assertFalse(failed.message().contains(form), form + " in the message for " + description);
			}
		}

		private NodeResult repeatedResult(NodeInput node) {
			NodeResult result = sendWithRepeats(action, withRetry(node, 3, 1), List.of(37), valuesOfTheRun(), aRun(),
					FakeNodeSecrets.withProtectedValue("password", secret),
					new FakeWait(clock));
			assertEquals(2, result.repeats());
			return result;
		}

		/**
		 * Prepares, fills and sends a {@code request} node in a run whose secret global variable {@code token} has the
		 * addresses of the external system and of the closed port.
		 *
		 * @param token  the value of the global variable
		 * @param fields the parts of the field {@code request}, as JSON
		 */
		private NodeResult secretResult(String url, String token, String fields) {
			NodeInput node = withSecretVariable(node("sendMessage_1", """
					{ "type": "request", "method": "POST", "url": "%s", "request": { %s } }""".formatted(url, fields)),
					"token", system, CLOSED);
			return switch (action.prepare(node)) {
				case PreparedNode prepared ->
					result(prepared, valuesOfTheRun().withSecret("{#global.token}", token));
				case IncorrectNode incorrect -> incorrect;
			};
		}

		/**
		 * The preparation knows no secret global variable here. So a value with the secret mark is an error of the engine,
		 * and its exception can come into a log.
		 */
		private void assertASecretMarkShowsNoValue() {
			PreparedNode prepared = preparedOperation(action,
					node("getPrivate_1", withHeader("Bearer {#global.token}"), aConnector().build()));

			assertShowsNoValue(assertThrowsExactly(IllegalStateException.class,
					() -> action.fill(prepared, List.of(), valuesOfTheRun(), noElementForm(), Optional.empty())));
		}

		private FakeRunValues valuesOfTheRun() {
			return new FakeRunValues().withValue("{#getTicket_1.rs.body.$.value}", secret)
				.withValue("{#getTicket_1.rs.body.$.values}", List.of(secret))
				.withValue("{#getTicket_1.rs.body.$.line}", secret + "\r\n")
				.withValue("{#getTicket_1.rs.body.$.type}", "application/xml; note=" + secret)
				.withMissing("{#getTicket_1.rs.body.$.none}", MissingReason.NO_PLACE)
				.withSecret("{#global.token}", secret);
		}

		private NodeResult filledResult(String json) {
			return result(node("getPrivate_1", json, aConnector().build()));
		}

		/** Prepares, fills and sends the node. The assertion fails when the text of a node shows a value. */
		private NodeResult result(NodeInput node) {
			return result(preparedOperation(action, node), valuesOfTheRun());
		}

		private NodeResult result(PreparedNode prepared, FakeRunValues values) {
			assertFalse(prepared.toString().contains(secret), "the value in the text of the prepared node");
			return switch (action.fill(prepared, List.of(37), values, noElementForm(), Optional.empty())) {
				case FilledNode filled -> {
					assertFalse(filled.toString().contains(secret), "the value in the text of the filled node");
					yield send(action, filled, aRun(), FakeNodeSecrets.withProtectedValue("password", secret),
							new RunStop());
				}
				case IncorrectNode incorrect -> incorrect;
			};
		}

		/** The engine refuses a node with a marker that it does not know, and its exception can come into a log. */
		private void assertARefusalShowsNoValue() {
			NodeInput withAMarker = node("getPrivate_1", operationOf("GET", "{url}/private",
					"\"request\": { \"header\": { \"X-Key\": { \"$oc_other\": " + jsonOf(secret) + " } } }"),
					aConnector().build());

			assertShowsNoValue(
					assertThrowsExactly(IllegalArgumentException.class, () -> action.prepare(withAMarker)));
		}

		private void assertShowsNoValue(Throwable failure) {
			for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
				assertFalse(cause.toString().contains(secret), "the value in an exception");
			}
		}

		/** Prepares and executes the node. The assertion fails when the text of the prepared node shows a value. */
		private NodeResult result(String json, NodeConnectorFixture connector, String password) {
			return switch (action.prepare(node("getPrivate_1", json, connector.build()))) {
				case PreparedNode prepared -> {
					assertFalse(prepared.toString().contains(secret), "the value in the text of the prepared node");
					yield send(action, prepared, List.of(), aRun(),
							FakeNodeSecrets.withProtectedValue("password", password));
				}
				case IncorrectNode incorrect -> incorrect;
			};
		}

		/** Asserts the codes of the result, and that the text of the result and each of its messages show no value. */
		private void assertCodes(String description, List<NodeErrorCode> codes, NodeResult result) {
			assertEquals(codes, switch (result) {
				case NodeResult.Done _ -> List.of();
				case NodeResult.Divided divided -> divided.errors().stream().map(FailedPart::code).toList();
				case NodeResult.FailedRequest failed -> List.of(failed.code());
				case NodeResult.Stopped _ -> throw new AssertionError("Nothing stops the run.");
				case IncorrectNode incorrect -> incorrect.errors().stream().map(NodeError::code).toList();
			}, description);
			assertFalse(result.toString().contains(secret), "the value in the result for " + description);
			assertFalse(result instanceof NodeResult.FailedRequest failed && failed.message().contains(secret),
					"the value in the message for " + description);
			assertFalse(result instanceof NodeResult.Divided divided
					&& divided.errors().stream().anyMatch(error -> error.message().contains(secret)),
					"the value in a message for " + description);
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
		private static int aClosedPort() {
			try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[] { 127, 0, 0, 1 }))) {
				return socket.getLocalPort();
			}
			catch (IOException noPort) {
				throw new UncheckedIOException(noPort);
			}
		}

	}

}
