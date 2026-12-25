package io.opencelium.execution.node;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeNodeSecrets;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;
import io.opencelium.execution.testsupport.fixture.NodeFixture;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.placesOf;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.login;
import static io.opencelium.execution.testsupport.fixture.NodeConnectorFixture.step;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.aRun;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.preparedOperation;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An {@code operation} node sends the values of its connector, so its request and its authentication steps go only to an
 * address that the connector accepts. The preparation finds the address of each one from the public values alone, before
 * the first request. The send examines the address again, because a value in the user information can move the host.
 * <p>
 * The connector of {@link NodeConnectorFixture} accepts only {@code http://127.0.0.1} with the port of the external
 * system. In a URL, {@code SYSTEM} is this address, and {@code PORT} is the port alone. The external system also answers
 * for the host name {@code localhost}, so a request to a new address would arrive there.
 */
class OperationNodeAddressTest {

	private static final String ALIAS = "getPrivate_1";

	private static final String NODE = "/draft/nodes/getPrivate_1";

	/** The other fields of a node that needs the authentication step {@code login}. */
	private static final String WITH_THE_TOKEN = """
			"request": { "header": { "Authorization": "{token}" } }""";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static WireMockServer externalSystem;

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	private final String password = "Password-" + UUID.randomUUID();

	@BeforeAll
	static void startTheExternalSystem() {
		externalSystem = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());
		externalSystem.start();
	}

	@AfterAll
	static void stopTheExternalSystem() {
		externalSystem.stop();
		EVALUATION_THREADS.close();
	}

	@BeforeEach
	void forgetTheRequestsAndAnswer200() {
		externalSystem.resetAll();
		externalSystem.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(200)));
		answerTheLoginWith("Token-" + UUID.randomUUID());
	}

	@Test
	void prepareGivesTheMessageOfTheNewAddressWhenTheUrlOfTheNodeHasAnotherHost() {
		NodePreparationResult result = action
			.prepare(node(ALIAS, operationOf(inSystem("http://localhost:PORT/private")), aConnector().build()));

		assertEquals(new IncorrectNode(List.of(new NodeError(ALIAS, NODE + "/url", NodeErrorCode.NEW_ADDRESS,
				"The URL of the node getPrivate_1 has an address that its connector does not accept. Use an address of the"
						+ " connector in the workflow."))),
				result);
	}

	/** The public item {@code host} is {@code localhost}, and {@code start} is {@code localhost} and a slash. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithANewAddress")
	void prepareGivesNewAddressAtTheUrlWhenTheConnectorDoesNotAcceptTheAddress(String description, String url) {
		NodePreparationResult result = action.prepare(node(ALIAS, operationOf("GET", inSystem(url), WITH_THE_TOKEN),
				aConnector().withPublicItem("host", "localhost").withPublicItem("start", "localhost/").build()));

		assertEquals(List.of(NODE + "/url NEW_ADDRESS"), placesOf(result));
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** Each argument: a description, and the URL of the node. */
	static Stream<Arguments> urlsWithANewAddress() {
		return Stream.of(arguments("another host, and a placeholder in the path", "http://localhost:PORT/{password}"),
				arguments("another port", "http://127.0.0.1:1/private"),
				arguments("the default port", "http://127.0.0.1/private"),
				arguments("another scheme", "https://127.0.0.1:PORT/private"),
				arguments("another host in a public item", "http://{host}:PORT/private"),
				arguments("a public item in the user information that ends the host", "http://{start}@127.0.0.1:PORT/private"));
	}

	/** The item {@code room} has no value, and no item has the name {@code unknown}. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithoutAnAddress")
	void prepareGivesNoAddressAtTheUrlWhenThePublicValuesGiveNoAddress(String description, String url) {
		NodePreparationResult result = action
			.prepare(node(ALIAS, operationOf(inSystem(url)), aConnector().withPrivateItem("host", "127.0.0.1").build()));

		assertEquals(List.of(NODE + "/url NO_ADDRESS"), placesOf(result));
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** Each argument: a description, and the URL of the node. */
	static Stream<Arguments> urlsWithoutAnAddress() {
		return Stream.of(arguments("a protected item in the host", "http://{password}:PORT/private"),
				arguments("a protected item after the port", "SYSTEM{password}/private"),
				arguments("a computed item in the host", "http://{host}:PORT/private"),
				arguments("a step item in the scheme", "{token}://127.0.0.1:PORT/private"),
				arguments("a public item without a value as the host", "http://{room}:PORT/private"),
				arguments("a name without an item in the host", "http://{unknown}:PORT/private"),
				arguments("another scheme than HTTP", "ftp://127.0.0.1:PORT/private"),
				arguments("no scheme", "{team}/private"));
	}

	@Test
	void sendSendsTheRequestWhenPublicItemsGiveTheSchemeTheHostAndThePortOfAnAcceptedAddress() {
		NodeConnectorFixture connector = aConnector().withPublicItem("scheme", "http")
			.withPublicItem("host", "127.0.0.1")
			.withPublicItem("port", String.valueOf(externalSystem.port()));

		NodeResult result = send(operationOf("{scheme}://{host}:{port}/private"), connector, password);

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of("GET /private"), requestsAtTheExternalSystem());
	}

	/** The password in the header of the step would go to the new address. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("stepsWithoutAnAcceptedAddress")
	void prepareGivesTheErrorOfTheStepAtTheConnectorWhenTheConnectorDoesNotAcceptItsAddress(String description,
			String url, NodeErrorCode code, String message) {
		NodePreparationResult result = action.prepare(node(ALIAS, operationOf("GET", "{url}/private", WITH_THE_TOKEN),
				aConnector().withSteps(login(inSystem(url))).build()));

		assertEquals(new IncorrectNode(List.of(new NodeError(ALIAS, NODE + "/connector", code, message))), result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	/** Each argument: a description, the URL of the step, the code and the message. */
	static Stream<Arguments> stepsWithoutAnAcceptedAddress() {
		return Stream.of(
				arguments("another host", "http://localhost:PORT/login", NodeErrorCode.NEW_ADDRESS,
						"The authentication step login of the connector of the node getPrivate_1 has an address that the"
								+ " connector does not accept. Accept the address in the connector."),
				arguments("a protected item in the host", "http://{password}:PORT/login", NodeErrorCode.NO_ADDRESS,
						"The authentication step login of the connector of the node getPrivate_1 has no address. Examine its"
								+ " URL in the invoker and the values of the connector."));
	}

	/** The step {@code login} needs {@code session}, so {@code session} is the first step that would go out. */
	@Test
	void prepareGivesOnlyTheErrorOfTheFirstStepBeforeTheErrorsOfTheNodeWhen2StepsHaveANewAddress() {
		String another = inSystem("http://localhost:PORT");
		NodeConnectorFixture connector = aConnector().withPrivateItem("sessionId", "{#session.body.$.session}")
			.withSteps(step("login", another + "/login", new Header("X-Session", null, "{sessionId}")),
					step("session", another + "/session"));

		List<NodeError> errors = assertInstanceOf(IncorrectNode.class,
				action.prepare(node(ALIAS, operationOf("TRACE", another + "/private", WITH_THE_TOKEN), connector.build())))
			.errors();

		assertEquals(List.of(NODE + "/connector NEW_ADDRESS", NODE + "/method INCORRECT_VALUE", NODE + "/url NEW_ADDRESS"),
				errors.stream().map(error -> error.path() + " " + error.code()).toList());
		assertEquals("The authentication step session of the connector of the node getPrivate_1 has an address that the"
				+ " connector does not accept. Accept the address in the connector.", errors.getFirst().message());
	}

	@Test
	void sendSendsTheRequestWhenOnlyAStepThatTheNodeDoesNotNeedHasANewAddress() {
		Operation newAddress = login(inSystem("http://localhost:PORT/login"));

		NodeResult result = send(operationOf("{url}/private"), aConnector().withSteps(newAddress), password);

		assertInstanceOf(NodeResult.Done.class, result);
		assertEquals(List.of("GET /private"), requestsAtTheExternalSystem());
	}

	/** The slash in the password ends the host before the at sign, so the request would go to the host of the value. */
	@Test
	void sendGivesNoAddressAndSendsNoRequestWhenAProtectedValueMovesTheAddress() {
		NodeResult result = send(operationOf(inSystem("http://{password}@127.0.0.1:PORT/private")), aConnector(),
				inSystem("localhost:PORT/" + password + "/"));

		IncorrectNode incorrect = assertInstanceOf(IncorrectNode.class, result);
		assertAll(() -> assertEquals(List.of(NODE + "/url NO_ADDRESS"), placesOf(incorrect)),
				() -> assertFalse(incorrect.toString().contains(password), "the password in " + incorrect),
				() -> assertEquals(List.of(), requestsAtTheExternalSystem()));
	}

	/** The slash in the password ends the host, so the login would go to the host of the value. */
	@Test
	void sendGivesNoAddressAtTheConnectorAndSendsNoRequestWhenAProtectedValueMovesTheAddressOfTheStep() {
		Operation moved = login(inSystem("http://{password}@127.0.0.1:PORT/login"));

		NodeResult result = send(operationOf("GET", "{url}/private", WITH_THE_TOKEN), aConnector().withSteps(moved),
				inSystem("localhost:PORT/" + password + "/"));

		assertEquals(new IncorrectNode(List.of(new NodeError(ALIAS, NODE + "/connector", NodeErrorCode.NO_ADDRESS,
				"The authentication step login of the connector of the node getPrivate_1 has no address. Examine its URL in"
						+ " the invoker and the values of the connector."))),
				result);
		assertEquals(List.of(), requestsAtTheExternalSystem());
	}

	@Test
	void sendGivesAFailedRequestWithNoAddressAfterTheLoginWhenTheTokenMovesTheAddress() {
		answerTheLoginWith(inSystem("localhost:PORT/"));

		NodeResult result = send(operationOf(inSystem("http://{token}@127.0.0.1:PORT/private")), aConnector(), password);

		NodeResult.FailedRequest failed = assertInstanceOf(NodeResult.FailedRequest.class, result);
		assertAll(() -> assertEquals(NodeErrorCode.NO_ADDRESS, failed.code()),
				() -> assertNull(failed.step(), "the authentication step"),
				() -> assertNull(failed.statusCode(), "the status code"),
				() -> assertNull(failed.response(), "the response"),
				() -> assertFalse(failed.message().contains("localhost"), "the value in " + failed.message()),
				() -> assertEquals(List.of("POST /login"), requestsAtTheExternalSystem()));
	}

	/** A credential in a URL is not permitted, also when it does not move the address. */
	@Test
	void sendGivesIncorrectValueAtTheUrlWhenAProtectedValueIsInTheUserInformation() {
		NodeResult result = send(operationOf(inSystem("http://{password}@127.0.0.1:PORT/private")), aConnector(), password);

		IncorrectNode incorrect = assertInstanceOf(IncorrectNode.class, result);
		assertAll(() -> assertEquals(List.of(NODE + "/url INCORRECT_VALUE"), placesOf(incorrect)),
				() -> assertFalse(incorrect.toString().contains(password), "the password in " + incorrect),
				() -> assertEquals(List.of(), requestsAtTheExternalSystem()));
	}

	/** Executes the node 1 time, outside a LOOP and without a proxy. */
	private NodeResult send(String json, NodeConnectorFixture connector, String protectedValue) {
		return NodeFixture.send(action, preparedOperation(action, node(ALIAS, json, connector.build())), List.of(), aRun(),
				FakeNodeSecrets.withProtectedValue("password", protectedValue));
	}

	private static NodeConnectorFixture aConnector() {
		return NodeConnectorFixture.aConnector(inSystem("SYSTEM"));
	}

	private static String inSystem(String text) {
		return text.replace("SYSTEM", "http://127.0.0.1:PORT").replace("PORT", String.valueOf(externalSystem.port()));
	}

	private static void answerTheLoginWith(String token) {
		externalSystem.stubFor(post("/login").willReturn(aResponse().withStatus(200)
			.withHeader("Content-Type", "application/json")
			.withBody("{ \"token\": " + jsonOf(token) + " }")));
	}

	/** @return the method and the path of each request, in the order of arrival */
	private static List<String> requestsAtTheExternalSystem() {
		return externalSystem.findAll(anyRequestedFor(anyUrl()))
			.stream()
			.map(request -> request.getMethod() + " " + request.getUrl())
			.toList();
	}

}
