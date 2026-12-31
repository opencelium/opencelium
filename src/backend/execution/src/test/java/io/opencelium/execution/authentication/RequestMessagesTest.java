package io.opencelium.execution.authentication;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.request.RequestOutcome.Reason;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * Each reason of a failed request of the run of the authentication steps has 1 fixed message in English, which tells
 * the OpenCelium user what to examine. The message names the request by its name in double quotes; without a name, by
 * the step ID, and for the request of the operation by the ID of the operation. The items are the names of the public
 * and protected items that the request uses, as "a", "a and b", "a, b and c"; a request without such an item gets
 * "Examine the request in the invoker." in place of the sentence of the items. The paths of the step references or of
 * the error conditions are joined the same way, with "or". A message names at most 5 items and 5 paths, and then the
 * number of the others, as "a, b, c, d, e and 2 more", so an invoker with many items or error conditions cannot make a
 * large stored message. A message has at most 2000 characters: a longer one is cut at the end, before a character and
 * not inside it, and ends with "...". Thus a long name, host or item name of the invoker cannot make a large stored
 * message either. The message of the time limit names {@code timeoutSeconds} of the connector. A successful request and
 * a kept step have no message.
 * <p>
 * The message of the reason {@code incorrect-value} is about a request that did not go out. It names the items of that
 * request, and also the paths of the step references that it uses, joined with "and", because a value of a response can
 * be the cause.
 * <p>
 * The messages of the reasons {@code no-connection}, {@code tls}, {@code timeout}, {@code too-large} and {@code proxy}
 * name no item on purpose: a value of an item cannot cause them. Each message names only the parts that the facts of
 * the request give, so it has no {@code null} and no placeholder without a value.
 * <p>
 * A {@code request} node has no connector and no invoker, so its messages have a second form. They name the alias of the
 * node and "its host", and they advise to examine a part that this node has.
 * <p>
 * The request of most tests is the authentication step {@code login} with the name {@code Get token}, to the host
 * {@code desk.example.com}, with the items {@code client_id} and {@code client_secret}, and a connector with the time
 * limit of 45 seconds.
 */
class RequestMessagesTest {

	private static final int TIMEOUT_SECONDS = 45;

	private static final String HOST = "desk.example.com";

	private static final List<String> ITEMS = List.of("client_id", "client_secret");

	private static final String ERROR_PATH = "body.$.error";

	private static final String TOKEN_PATH = "body.$.access_token";

	@ParameterizedTest(name = "{0}")
	@MethodSource("messagesOfEachReason")
	void ofGivesTheFixedMessageOfTheReasonWithTheNameAndThePartsWhenTheStepFailed(Reason reason, Integer statusCode,
			List<String> paths, String expected) {
		SentRequest request = aFailedStep("Get token", reason, statusCode, ITEMS, paths);

		assertEquals(expected, RequestMessages.of(request, TIMEOUT_SECONDS), "the message of " + reason);
	}

	/** Each argument: the reason, the status code, the paths of the facts, and the message. */
	static Stream<Arguments> messagesOfEachReason() {
		return Stream.of(
				arguments(Reason.STATUS_CODE, 401, List.of(),
						"The request \"Get token\" got the status code 401. Examine the values of client_id and"
								+ " client_secret."),
				arguments(Reason.ERROR_CONDITION, 200, List.of(ERROR_PATH),
						"An error condition of the request \"Get token\" applies at body.$.error. Examine the values of"
								+ " client_id and client_secret."),
				arguments(Reason.NO_VALUE, 200, List.of(TOKEN_PATH),
						"The response to the request \"Get token\" has no value at body.$.access_token. Examine the"
								+ " values of client_id and client_secret."),
				arguments(Reason.NO_CONNECTION, null, List.of(),
						"The request \"Get token\" cannot connect to the host desk.example.com. Examine the host name and"
								+ " the network."),
				arguments(Reason.TLS, null, List.of(),
						"The TLS connection of the request \"Get token\" to the host desk.example.com failed. Examine the"
								+ " TLS certificate of the host and the TLS certificate check of the connector."),
				arguments(Reason.TIMEOUT, null, List.of(),
						"The request \"Get token\" got no full response from the host desk.example.com in 45 seconds."
								+ " Examine the host and the time limit of the connector."),
				arguments(Reason.TOO_LARGE, 200, List.of(),
						"The response body of the request \"Get token\" is larger than the size limit. Examine the"
								+ " request in the invoker."),
				arguments(Reason.PROXY, null, List.of(),
						"The request \"Get token\" cannot go through the proxy. Examine the proxy of the connector."));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("messagesOfAnIncorrectValue")
	void ofNamesTheItemsAndThePathsOfTheStepReferencesWhenAValueMakesTheRequestIncorrect(String form,
			List<String> items, List<String> paths, String advice) {
		SentRequest request = aFailedStep("Get token", Reason.INCORRECT_VALUE, null, items, paths);

		assertEquals("The request \"Get token\" was not sent, because a value has a character that a header cannot have,"
				+ " or is above a limit. " + advice, RequestMessages.of(request, TIMEOUT_SECONDS),
				"the message with " + form);
	}

	/** Each argument: a description, the items and the paths of the facts, and the second sentence of the message. */
	static Stream<Arguments> messagesOfAnIncorrectValue() {
		return Stream.of(
				arguments("only items", List.of("url", "apiKey"), List.of(), "Examine the values of url and apiKey."),
				arguments("items and a path", List.of("url"), List.of(TOKEN_PATH),
						"Examine the values of url, and the values that the authentication steps give at"
								+ " body.$.access_token."),
				arguments("only paths", List.of(), List.of(TOKEN_PATH, "body.$.token_type"),
						"Examine the values that the authentication steps give at body.$.access_token and"
								+ " body.$.token_type."),
				arguments("7 paths", List.of(),
						List.of("body.$.a", "body.$.b", "body.$.c", "body.$.d", "body.$.e", "body.$.f", "body.$.g"),
						"Examine the values that the authentication steps give at body.$.a, body.$.b, body.$.c, body.$.d,"
								+ " body.$.e and 2 more."),
				arguments("no item and no path", List.of(), List.of(), "Examine the request in the invoker."));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("itemLists")
	void ofJoinsTheItemNamesWithCommasAndAndInTheOrderOfTheFactsWhenTheRequestUsesItems(String form,
			List<String> items, String joined) {
		SentRequest request = aFailedStep("Get token", Reason.STATUS_CODE, 403, items, List.of());

		assertEquals("The request \"Get token\" got the status code 403. Examine the values of " + joined + ".",
				RequestMessages.of(request, TIMEOUT_SECONDS), "the message with " + form);
	}

	/** Each argument: a description, the item names of the facts, and the text of the items in the message. */
	static Stream<Arguments> itemLists() {
		return Stream.of(arguments("1 item", List.of("apiKey"), "apiKey"),
				arguments("2 items", List.of("username", "password"), "username and password"),
				arguments("3 items", List.of("url", "username", "password"), "url, username and password"),
				arguments("4 items", List.of("url", "realm", "username", "password"),
						"url, realm, username and password"),
					arguments("5 items", List.of("url", "realm", "tenant", "username", "password"),
							"url, realm, tenant, username and password"),
					arguments("6 items", List.of("url", "realm", "tenant", "username", "password", "scope"),
							"url, realm, tenant, username, password and 1 more"),
					arguments("8 items", List.of("url", "realm", "tenant", "username", "password", "scope", "audience",
							"clientId"), "url, realm, tenant, username, password and 3 more"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("messagesWithoutItems")
	void ofAsksToExamineTheRequestInTheInvokerWhenTheRequestUsesNoItem(Reason reason, Integer statusCode,
			List<String> paths, String expected) {
		SentRequest request = aFailedStep("Get token", reason, statusCode, List.of(), paths);

		assertEquals(expected, RequestMessages.of(request, TIMEOUT_SECONDS), "the message of " + reason);
	}

	/** Each argument: the reason, the status code, the paths of the facts, and the message without items. */
	static Stream<Arguments> messagesWithoutItems() {
		return Stream.of(
				arguments(Reason.STATUS_CODE, 401, List.of(),
						"The request \"Get token\" got the status code 401. Examine the request in the invoker."),
				arguments(Reason.ERROR_CONDITION, 200, List.of(ERROR_PATH),
						"An error condition of the request \"Get token\" applies at body.$.error. Examine the request in"
								+ " the invoker."),
				arguments(Reason.NO_VALUE, 200, List.of(TOKEN_PATH),
						"The response to the request \"Get token\" has no value at body.$.access_token. Examine the"
								+ " request in the invoker."));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("pathLists")
	void ofJoinsThePathsWithCommasAndOrWhenSeveralPathsApply(String form, Reason reason, List<String> paths,
			String expected) {
		SentRequest request = aFailedStep("Get token", reason, 200, List.of("apiKey"), paths);

		assertEquals(expected, RequestMessages.of(request, TIMEOUT_SECONDS), "the message with " + form);
	}

	/** Each argument: a description, the reason, the paths of the facts, and the message. */
	static Stream<Arguments> pathLists() {
		return Stream.of(
				arguments("2 paths of error conditions", Reason.ERROR_CONDITION,
						List.of(ERROR_PATH, "header.$.x-error"),
						"An error condition of the request \"Get token\" applies at body.$.error or header.$.x-error."
								+ " Examine the values of apiKey."),
				arguments("3 paths of error conditions", Reason.ERROR_CONDITION,
						List.of(ERROR_PATH, "body.$.code", "header.$.x-error"),
						"An error condition of the request \"Get token\" applies at body.$.error, body.$.code or"
								+ " header.$.x-error. Examine the values of apiKey."),
				arguments("2 paths of step references", Reason.NO_VALUE, List.of(TOKEN_PATH, "body.$.token_type"),
						"The response to the request \"Get token\" has no value at body.$.access_token or"
								+ " body.$.token_type. Examine the values of apiKey."),
					arguments("7 paths of error conditions", Reason.ERROR_CONDITION,
							List.of("body.$.a", "body.$.b", "body.$.c", "body.$.d", "body.$.e", "body.$.f", "body.$.g"),
							"An error condition of the request \"Get token\" applies at body.$.a, body.$.b, body.$.c,"
									+ " body.$.d, body.$.e or 2 more. Examine the values of apiKey."));
	}

	/** A second time limit, so that a message with a fixed number of seconds fails. */
	@Test
	void ofNamesTheTimeLimitOfTheConnectorWhenTheRequestGetsNoFullResponseInTime() {
		SentRequest request = aFailedStep("Get token", Reason.TIMEOUT, null, ITEMS, List.of());

		assertEquals("The request \"Get token\" got no full response from the host desk.example.com in 7 seconds."
				+ " Examine the host and the time limit of the connector.", RequestMessages.of(request, 7),
				"the message of the time limit of 7 seconds");
	}

	@Test
	void ofNamesTheStepIdWhenTheStepHasNoName() {
		SentRequest request = aFailedStep(null, Reason.STATUS_CODE, 401, ITEMS, List.of());

		assertEquals("The request login got the status code 401. Examine the values of client_id and client_secret.",
				RequestMessages.of(request, TIMEOUT_SECONDS), "the message");
	}

	@Test
	void ofNamesTheIdOfTheOperationWhenItsRequestHasNoName() {
		SentRequest request = new SentRequest(null, "getStatus", null, false, Reason.NO_CONNECTION, null, null,
				new RequestFacts(HOST, ITEMS, List.of()));

		assertEquals("The request getStatus cannot connect to the host desk.example.com. Examine the host name and"
				+ " the network.", RequestMessages.of(request, TIMEOUT_SECONDS), "the message");
	}

	@Test
	void ofNamesTheRequestOfTheOperationByItsNameWhenItHasAName() {
		SentRequest request = new SentRequest(null, "getStatus", "Get the status", false, Reason.STATUS_CODE, 500, 12L,
				new RequestFacts(HOST, List.of("url"), List.of()));

		assertEquals("The request \"Get the status\" got the status code 500. Examine the values of url.",
				RequestMessages.of(request, TIMEOUT_SECONDS), "the message");
	}

	@Test
	void ofGivesNoMessageWhenTheRequestSucceeded() {
		SentRequest request = new SentRequest("login", "login", "Get token", false, null, 200, 12L,
				new RequestFacts(HOST, ITEMS, List.of()));

		assertNull(RequestMessages.of(request, TIMEOUT_SECONDS), "the message of a successful request");
	}

	@Test
	void ofGivesNoMessageWhenTheStepIsKept() {
		SentRequest request = new SentRequest("login", "login", "Get token", true, null, null, null,
				new RequestFacts(HOST, ITEMS, List.of()));

		assertNull(RequestMessages.of(request, TIMEOUT_SECONDS), "the message of a kept step");
	}

	/**
	 * The failed request has each fact that a message can name: the name, the host, the items, the paths of the reason,
	 * and the status code of a reason that has a response. The message of each reason fills each of its parts, so it
	 * holds no {@code null} and no brace of a placeholder.
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(Reason.class)
	void ofFillsEachPartOfTheMessageWhenTheFailedRequestHasEachFact(Reason reason) {
		Integer statusCode = switch (reason) {
			case STATUS_CODE -> 401;
			case ERROR_CONDITION, NO_VALUE, TOO_LARGE -> 200;
			case INCORRECT_VALUE, PROXY, NO_CONNECTION, TLS, TIMEOUT -> null;
		};
		List<String> paths = switch (reason) {
			case INCORRECT_VALUE, NO_VALUE -> List.of(TOKEN_PATH, "body.$.token_type");
			case ERROR_CONDITION -> List.of(ERROR_PATH, "header.$.x-error");
			case PROXY, NO_CONNECTION, TLS, STATUS_CODE, TIMEOUT, TOO_LARGE -> List.of();
		};
		SentRequest request = aFailedStep("Get token", reason, statusCode, ITEMS, paths);

		String message = RequestMessages.of(request, TIMEOUT_SECONDS);

		assertNotNull(message, "the message of " + reason);
		assertAll("the message of " + reason + ": " + message,
				() -> assertTrue(message.contains("\"Get token\""), "the name of the request"),
				() -> assertFalse(message.contains("null"), "no null"),
				() -> assertFalse(message.contains("{"), "no start of a placeholder"),
				() -> assertFalse(message.contains("}"), "no end of a placeholder"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("longParts")
	void ofCutsTheMessageTo2000CharactersWhenAPartOfTheInvokerIsLong(String form, SentRequest request,
			String start) {
		String message = RequestMessages.of(request, TIMEOUT_SECONDS);

		assertAll("the message with " + form,
				() -> assertEquals(2000, message.length(), "the length of the message"),
				() -> assertTrue(message.startsWith(start), "the start of the message"),
				() -> assertTrue(message.endsWith("..."), "the mark of the cut"));
	}

	/** Each argument: a description, a failed request with 1 part of 3000 characters, and the start of the message. */
	static Stream<Arguments> longParts() {
		String longText = "x".repeat(3000);
		return Stream.of(
				arguments("a long name", aFailedStep(longText, Reason.STATUS_CODE, 401, ITEMS, List.of()),
						"The request \"xxx"),
				arguments("a long host",
						new SentRequest("login", "login", "Get token", false, Reason.NO_CONNECTION, null, null,
								new RequestFacts(longText, ITEMS, List.of())),
						"The request \"Get token\" cannot connect to the host xxx"),
				arguments("a long item name",
						aFailedStep("Get token", Reason.STATUS_CODE, 401, List.of("apiKey", longText), List.of()),
						"The request \"Get token\" got the status code 401. Examine the values of apiKey and xxx"));
	}

	@Test
	void ofKeepsTheWholeMessageWhenTheMessageHasExactly2000Characters() {
		String fixedParts = "The request \"\" got the status code 401. Examine the values of client_id and"
				+ " client_secret.";
		String name = "n".repeat(2000 - fixedParts.length());
		SentRequest request = aFailedStep(name, Reason.STATUS_CODE, 401, ITEMS, List.of());

		String message = RequestMessages.of(request, TIMEOUT_SECONDS);

		assertEquals(2000, message.length(), "the length of the message");
		assertEquals("The request \"" + name + "\" got the status code 401. Examine the values of client_id and"
				+ " client_secret.", message, "the message of 2000 characters");
	}

	@Test
	void ofCutsTheMessageBeforeACharacterOfTwoCharsWhenTheCutFallsInsideIt() {
		// "The request \"" has 13 chars, and the "a" puts the first half of an emoji at char 1996, the last char
		// before the dots of a cut at 2000 characters.
		String name = "a" + "\uD83D\uDE00".repeat(1500);
		SentRequest request = aFailedStep(name, Reason.STATUS_CODE, 401, ITEMS, List.of());

		String message = RequestMessages.of(request, TIMEOUT_SECONDS);

		assertTrue(message.endsWith("..."), "the mark of the cut in the message with a long name of emoji");
		assertEquals(1999, message.length(), "the length of the message, cut 1 char earlier");
		String cut = message.substring(0, message.length() - "...".length());
		assertFalse(Character.isHighSurrogate(cut.charAt(cut.length() - 1)),
				"the last char before the dots is half of a character");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("messagesOfARequestNode")
	void ofRequestNodeGivesTheMessageWithoutAConnectorAndAnInvokerWhenTheRequestOfTheNodeFailed(Reason reason,
			Integer statusCode, String expected) {
		assertEquals(expected, RequestMessages.ofRequestNode("createTicket_1", reason, statusCode, 30));
	}

	/** Each argument: the reason, the status code, and the message. */
	static Stream<Arguments> messagesOfARequestNode() {
		return Stream.of(
				arguments(Reason.STATUS_CODE, 404,
						"The request of the node createTicket_1 got the status code 404. Examine the request in the"
								+ " workflow."),
				arguments(Reason.NO_CONNECTION, null,
						"The request of the node createTicket_1 cannot connect to its host. Examine the host name and the"
								+ " network."),
				arguments(Reason.TLS, null,
						"The TLS connection of the request of the node createTicket_1 to its host failed. Examine the TLS"
								+ " certificate of the host."),
				arguments(Reason.TIMEOUT, null,
						"The request of the node createTicket_1 got no full response from its host in 30 seconds. Examine"
								+ " the host."),
				arguments(Reason.TOO_LARGE, 200,
						"The response body of the request of the node createTicket_1 is larger than the size limit."
								+ " Examine the request in the workflow."),
				arguments(Reason.PROXY, null,
						"The request of the node createTicket_1 cannot go through the proxy. Examine the global proxy."));
	}

	@ParameterizedTest(name = "a message of {0} characters")
	@ValueSource(ints = { 1976, 2000 })
	void withTheTriesKeepsTheNumberWhenTheMessageGetsTooLong(int characters) {
		String message = RequestMessages.withTheTries("n".repeat(characters), 3);

		assertEquals(2000, message.length(), "the length of the message");
		assertTrue(message.endsWith(" The request had 3 tries."), "the end of " + message);
	}

	/** A node can have no connector, and the time limit of a connector is another one. */
	@Test
	void ofTimeLimitOfANodeNamesTheFieldOfTheNodeAndNoConnectorWhenItsOwnTimeLimitEnds() {
		String message = RequestMessages.ofTimeLimitOfANode("createTicket_1", 2);

		assertAll("the message: " + message,
				() -> assertTrue(message.startsWith("The request of the node createTicket_1 got no full response from its"
						+ " host in 2 seconds."), "the cause"),
				() -> assertTrue(message.contains("timeoutSeconds"), "the field of the node"),
				() -> assertFalse(message.contains("connector"), "no connector"));
	}

	@Test
	void ofATooLargeElementNamesTheNodeAndTheFieldWithTheLimitWhenAnElementIsAboveIt() {
		String message = RequestMessages.ofATooLargeElement("createTickets_1", 1000);

		assertAll("the message: " + message,
				() -> assertTrue(message.contains("of the node createTickets_1"), "the node"),
				() -> assertTrue(message.contains("maxBytes"), "the field of the split"),
				() -> assertTrue(message.contains("1000"), "the limit"),
				() -> assertTrue(message.endsWith("."), "a full sentence at the end"));
	}

	@Test
	void ofATooLargeElementCutsTheMessageTo2000CharactersWhenTheAliasIsLong() {
		String message = RequestMessages.ofATooLargeElement("n".repeat(3000), 1000);

		assertEquals(2000, message.length(), "the length of the message");
		assertTrue(message.endsWith("..."), "the end of " + message);
	}

	@Test
	void ofARefusedOperationNodeTellsThatTheExternalSystemGetsTooManyRequestsWhenItRefusesTheNode() {
		String message = RequestMessages.ofARefusedOperationNode("createTicket_1", 403);

		assertTellsOfTooManyRequests(message, "of the node createTicket_1", "403");
	}

	@Test
	void ofARefusedStepOfANodeTellsThatTheExternalSystemGetsTooManyRequestsWhenItRefusesTheStep() {
		SentRequest withAName = aFailedStep("Get token", Reason.STATUS_CODE, 429, ITEMS, List.of());
		SentRequest withoutAName = aFailedStep(null, Reason.STATUS_CODE, 403, ITEMS, List.of());

		assertTellsOfTooManyRequests(RequestMessages.ofARefusedStepOfANode(withAName), "\"Get token\"", "429");
		assertTellsOfTooManyRequests(RequestMessages.ofARefusedStepOfANode(withoutAName), "login", "403");
	}

	/** An OpenCelium user who reads the run possibly has no access to the connector with the host. */
	private static void assertTellsOfTooManyRequests(String message, String request, String statusCode) {
		assertAll("the message: " + message,
				() -> assertTrue(message.contains("too many requests"), "the cause"),
				() -> assertTrue(message.contains(request), "the request"),
				() -> assertTrue(message.contains(statusCode), "the status code"),
				() -> assertFalse(message.contains(HOST), "no host"),
				() -> assertFalse(message.contains("null"), "no null"),
				() -> assertTrue(message.endsWith("."), "a full sentence at the end"));
	}

	@Test
	void ofARefusedStepOfANodeCutsTheMessageTo2000CharactersWhenTheNameIsLong() {
		String message = RequestMessages
			.ofARefusedStepOfANode(aFailedStep("n".repeat(3000), Reason.STATUS_CODE, 429, ITEMS, List.of()));

		assertEquals(2000, message.length(), "the length of the message");
		assertTrue(message.endsWith("..."), "the end of " + message);
	}

	@Test
	void ofARefusedOperationNodeCutsTheMessageTo2000CharactersWhenTheAliasIsLong() {
		String message = RequestMessages.ofARefusedOperationNode("n".repeat(3000), 429);

		assertEquals(2000, message.length(), "the length of the message");
		assertTrue(message.endsWith("..."), "the end of " + message);
	}

	/**
	 * A {@code request} node has no error condition and no value path, and a value that makes its request incorrect is an
	 * error of a field of the node.
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = Reason.class, names = { "INCORRECT_VALUE", "ERROR_CONDITION", "NO_VALUE" })
	void ofRequestNodeThrowsIllegalArgumentExceptionWhenARequestNodeNeverHasTheReason(Reason reason) {
		assertThrows(IllegalArgumentException.class,
				() -> RequestMessages.ofRequestNode("createTicket_1", reason, 200, 30));
	}

	/**
	 * The authentication step {@code login} to {@value #HOST} that failed.
	 *
	 * @param name the name of the step; {@code null} for a step without a name
	 */
	private static SentRequest aFailedStep(String name, Reason reason, Integer statusCode, List<String> items,
			List<String> paths) {
		return new SentRequest("login", "login", name, false, reason, statusCode, statusCode == null ? null : 12L,
				new RequestFacts(HOST, items, paths));
	}

}
