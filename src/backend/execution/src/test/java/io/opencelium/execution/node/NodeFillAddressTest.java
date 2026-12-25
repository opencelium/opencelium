package io.opencelium.execution.node;

import java.net.URI;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.NodeConnectorFixture;

import static io.opencelium.execution.testsupport.assertion.NodeAssertions.assertOnlyError;
import static io.opencelium.execution.testsupport.assertion.NodeAssertions.errorsOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.actionWith;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.fill;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.filled;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.getOf;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.node;
import static io.opencelium.execution.testsupport.fixture.NodeFixture.operationOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A value of the run can change the scheme, the host and the port of a URL. An {@code operation} node sends the values of
 * its connector, so its filled URL must have an address that the connector accepts. The fill examines the address, so the
 * send, which gets the protected values, does not start for another address. A {@code request} node has no connector, so
 * it accepts each address when it has no secret global variable.
 * <p>
 * The connector of {@link NodeConnectorFixture} accepts only {@value #TICKETS}, which is also the value of its item
 * {@code url}. In each URL, the run has 1 value at {@value #VALUE}.
 */
class NodeFillAddressTest {

	private static final String ALIAS = "updateTicket_1";

	private static final String URL_OF_THE_NODE = "/draft/nodes/updateTicket_1/url";

	private static final String TICKETS = "https://tickets.example.com:443";

	private static final String VALUE = "{#getTicket_1.rs.body.$.value}";

	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private final NodeAction action = actionWith(EVALUATION_THREADS);

	@AfterAll
	static void stopTheThreads() {
		EVALUATION_THREADS.close();
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("newAddresses")
	void fillGivesNewAddressWhenAValueGivesAnAddressThatTheConnectorDoesNotAccept(String url, Object value) {
		NodeFillResult result = fillOperation(url, value);

		assertOnlyError(URL_OF_THE_NODE, NodeErrorCode.NEW_ADDRESS, result);
		assertEquals(List.of(37), errorsOf(result).getFirst().round());
	}

	/** Each argument: the URL of the node, and the value of the run. */
	static Stream<Arguments> newAddresses() {
		return Stream.of(arguments(VALUE, "https://hidden4711.example.com/tickets"),
				arguments(VALUE + "/tickets", "https://hidden4711.example.com"),
				arguments("https://" + VALUE + "/tickets", "hidden4711.example.com"),
				arguments("https://" + VALUE + "/{password}", "hidden4711.example.com"),
				arguments("https://" + VALUE + "tickets.example.com/tickets", "hidden4711.example.com/"),
				arguments("https://" + VALUE + "tickets.example.com/tickets", "hidden4711.example.com?"),
				arguments("https://tickets.example.com" + VALUE + "/tickets", ".hidden4711.example.com"),
				arguments("https://tickets.example.com" + VALUE + "/tickets", ":8443"),
				arguments("https://tickets.example.com:" + VALUE + "/tickets", 8443),
				arguments("{url}" + VALUE + "/tickets", 0),
				arguments(VALUE + "://tickets.example.com:443/tickets", "http"));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("urlsWithoutAnAddress")
	void fillGivesNoAddressWhenAValueGivesAUrlWithoutAnAddress(String url, Object value) {
		assertOnlyError(URL_OF_THE_NODE, NodeErrorCode.NO_ADDRESS, fillOperation(url, value));
	}

	/**
	 * Each argument: the URL of the node, and the value of the run. A backslash or a number sign of a value before the path
	 * can hide the host of the node, and no host has one.
	 */
	static Stream<Arguments> urlsWithoutAnAddress() {
		return Stream.of(arguments(VALUE, ""), arguments(VALUE, 4711), arguments(VALUE, "/tickets/hidden4711"),
				arguments(VALUE + "/tickets", "tickets.example.com"),
				arguments(VALUE + "://tickets.example.com/tickets", "ftp"), arguments("https://" + VALUE + "/tickets", ""),
				arguments("https://" + VALUE + "/tickets", "tickets hidden4711.example.com"),
				arguments("https://" + VALUE + "tickets.example.com/tickets", "hidden4711.example.com\\"),
				arguments("https://" + VALUE + "tickets.example.com/tickets", "hidden4711.example.com#"),
				arguments("https://tickets.example.com:" + VALUE + "/tickets", "hidden4711"));
	}

	@Test
	void fillGivesIncorrectValueWhenAValueGivesTheUrlAUsernameAndAPassword() {
		NodeFillResult result = fillOperation("https://" + VALUE + "tickets.example.com/tickets", "ada:hidden4711@");

		assertOnlyError(URL_OF_THE_NODE, NodeErrorCode.INCORRECT_VALUE, result);
	}

	/** The item {@code url} ends with the port, so it would be a username and a password before the host of the value. */
	@Test
	void fillGivesNewAddressWhenAValueMakesTheAcceptedAddressAUsernameOfAnotherHost() {
		NodeFillResult result = fillOperation("{url}" + VALUE + "/tickets", "@hidden4711.example.com");

		assertOnlyError(URL_OF_THE_NODE, NodeErrorCode.NEW_ADDRESS, result);
		assertFalse(result.toString().contains("hidden4711"), "the value in " + result);
	}

	/** The characters in the path of the reference divide no URL, and {@code :c} there is no path parameter. */
	@Test
	void fillGivesNewAddressWhenThePathOfTheReferenceInTheHostHasTheCharactersThatDivideAUrl() {
		String reference = "{#getTicket_1.rs.body.$['a/b:c?d@e']}";
		NodeInput node = node(ALIAS, operationOf("GET", "https://" + reference + "/tickets/:id", """
				"request": { "path": { "id": 7 } }"""), NodeConnectorFixture.aConnector(TICKETS).build());

		assertInstanceOf(FilledNode.class,
				fill(action, node, List.of(), new FakeRunValues().withValue(reference, "tickets.example.com")));
		assertOnlyError(URL_OF_THE_NODE, NodeErrorCode.NEW_ADDRESS,
				fill(action, node, List.of(), new FakeRunValues().withValue(reference, "hidden4711.example.com")));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("acceptedAddresses")
	void fillGivesTheFilledNodeWhenTheConnectorAcceptsTheAddressOfTheFilledUrl(String url, Object value) {
		assertInstanceOf(FilledNode.class, fillOperation(url, value));
	}

	/** Each argument: the URL of the node, and the value of the run. A value after the host does not change the address. */
	static Stream<Arguments> acceptedAddresses() {
		return Stream.of(arguments(VALUE, "https://tickets.example.com/tickets"),
				arguments("https://" + VALUE + "/tickets", "tickets.example.com"),
				arguments("https://tickets.example.com:" + VALUE + "/tickets", 443),
				arguments("{url}/" + VALUE, "/evil.example.com/tickets"),
				arguments("{url}/" + VALUE, "https://evil.example.com:8443"),
				arguments("{url}/" + VALUE, "../../@evil.example.com"),
				arguments("{url}/tickets?next=" + VALUE, "https://evil.example.com"));
	}

	@Test
	void fillGivesTheRequestWithTheNewAddressWhenTheNodeIsARequestNode() {
		FilledNode filled = filled(action, node(ALIAS, getOf("https://" + VALUE + "/tickets")),
				new FakeRunValues().withValue(VALUE, "chat.example.com:8443"));

		assertEquals(URI.create("https://chat.example.com:8443/tickets"),
				assertInstanceOf(FilledRequestNode.class, filled).request().uri());
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("incorrectUrlsOfARequestNode")
	void fillGivesTheErrorOfTheUrlWhenAValueGivesARequestNodeAnIncorrectUrl(String url, String value,
			NodeErrorCode code) {
		NodeFillResult result = fill(action, node(ALIAS, getOf(url)), List.of(),
				new FakeRunValues().withValue(VALUE, value));

		assertOnlyError(URL_OF_THE_NODE, code, result);
	}

	/** Each argument: the URL of the node, the value of the run, and the code. */
	static Stream<Arguments> incorrectUrlsOfARequestNode() {
		return Stream.of(arguments(VALUE, "hidden4711.example.com/tickets", NodeErrorCode.NO_ADDRESS),
				arguments("https://" + VALUE + "/tickets", "ada:hidden4711@tickets.example.com",
						NodeErrorCode.INCORRECT_VALUE));
	}

	/** Prepares the {@code operation} node with a correct result, and fills it in the round 37. */
	private NodeFillResult fillOperation(String url, Object value) {
		return fill(action, node(ALIAS, operationOf(url), NodeConnectorFixture.aConnector(TICKETS).build()), List.of(37),
				new FakeRunValues().withValue(VALUE, value));
	}

}
