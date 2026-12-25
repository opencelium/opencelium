package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rules of the request of a raw request and of a connector operation. The {@code :name} parts of the URL and the
 * names in {@code request.path} are the same, a query name holds no reference and occurs 1 time, and a node
 * has no clear-text credential.
 * <p>
 * The URL has 1 error for all of its names that {@code request.path} does not have, and each name of
 * {@code request.path} that the URL does not have has its own error. An error of a query name is at the name in
 * {@code request.query}, and at the URL when only the query string of the URL has the fault.
 * <p>
 * A clear-text credential is a username or a password in the URL, or a value of a header {@code Authorization},
 * {@code Proxy-Authorization} or {@code Cookie}, each without a reference. In a connector operation, a placeholder
 * passes too, also one that names no item of the connector. A header name is not case-sensitive. Each element of a list
 * in such a header is a value of its own, and the header has 1 error. In an expression, only a reference or a
 * placeholder outside a quoted text passes. An incorrect expression has only its own error. A placeholder in an expression
 * of a raw request does not pass, and it has an error of its own there, because a raw request has no connector.
 * <p>
 * The full {@code path}, {@code query} or {@code header} cannot be an expression. That part then has only the error
 * {@code expression-not-permitted}, because core knows none of its names and does not examine the expression.
 * <p>
 * Core does not know the result of a script. So the full {@code path}, {@code query} or {@code header} cannot be a script,
 * and no script gives a value of a header that carries a credential, also not a script that reads a reference. Both have
 * the error {@code script-not-permitted}. A URL that is a script has no {@code :name} part, so each name of
 * {@code request.path} has the error {@code url-parameter-mismatch} there.
 * <p>
 * A test of correct requests has 1 more node with an error, so that it shows that the examination names only that node.
 */
class RequestRulesTest {

	private static final String ALIAS = "node_1";

	private static final String NODE = "/draft/nodes/" + ALIAS;

	private static final String INCORRECT = "incorrect_1";

	private static final String MISMATCH = "url-parameter-mismatch";

	private static final String CLEAR_TEXT = "clear-text-credential";

	private static final String NOT_PERMITTED = "expression-not-permitted";

	private static final String PLACEHOLDER_NOT_USABLE = "placeholder-not-usable";

	private static final String SCRIPT_NOT_PERMITTED = "script-not-permitted";

	/**
	 * The last column has the place of each error, with a space between 2 places. The name of a path parameter has no
	 * hyphen, so the URL with {@code :ticket-id} names {@code ticket}.
	 */
	@ParameterizedTest(name = "{0} {1} with {2}")
	@CsvSource(delimiter = '|', textBlock = """
			request   | https://api.example.com/tickets/:id               | {}                            | /url
			request   | https://api.example.com/tickets/:id               | { "query": { "id": 1 } }      | /url
			request   | https://api.example.com/tickets/:id/notes/:noteId | {}                            | /url
			request   | https://api.example.com/tickets/:id/notes/:noteId | { "path": { "id": 1 } }       | /url
			request   | https://api.example.com/tickets                   | { "path": { "id": 1 } }       | /request/path/id
			request   | https://api.example.com/tickets                   | { "path": { "a": 1, "b": 2 } } | /request/path/a /request/path/b
			request   | https://api.example.com/tickets                   | { "path": { "a/b": 1 } }      | /request/path/a~1b
			request   | https://api.example.com/tickets/:id               | { "path": { "ID": 1 } }       | /url /request/path/ID
			request   | https://api.example.com/tickets/:ticket-id        | { "path": { "ticket-id": 1 } } | /url /request/path/ticket-id
			operation | {url}/tickets/:id                                 | {}                            | /url
			operation | {url}/tickets                                     | { "path": { "id": 1 } }       | /request/path/id
			""")
	void examineGivesUrlParameterMismatchWhenTheUrlAndThePathHaveDifferentNames(String type, String url, String request,
			String places) {
		List<Found> expected = Stream.of(places.split(" "))
			.map(place -> new Found(ALIAS, NODE + place, MISMATCH))
			.toList();

		assertThat(errorsOfNode(node(type, url, request))).containsExactlyInAnyOrderElementsOf(expected);
	}

	@Test
	void examineGivesUrlParameterMismatchAtTheUrlWhenANodeWithANameInItsUrlHasNoRequest() {
		String node = "{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"https://api.example.com/tickets/:id\" }";

		assertThat(errorsOfNode(node)).containsExactly(new Found(ALIAS, NODE + "/url", MISMATCH));
	}

	/** A backslash before a colon gives the colon, and an item name can hold a colon: neither is a {@code :name}. */
	@Test
	void examineGivesOnlyTheErrorOfTheIncorrectNodeWhenOtherUrlsAndPathsHaveTheSameNames() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("channel_1", node("request", "https://chat.example.com/channels/:channel",
				"{ \"path\": { \"channel\": \"support\" } }"));
		nodes.put("close_1", node("operation", "{url}/tickets/:ticketId/close",
				"{ \"path\": { \"ticketId\": \"{#webhook.body.$.id}\" } }"));
		nodes.put("same_name_2_times_1",
				node("request", "https://api.example.com/tickets/:id/copies/:id", "{ \"path\": { \"id\": 1 } }"));
		nodes.put("no_name_1", node("request", "https://api.example.com/tickets", "{ \"path\": {} }"));
		nodes.put("port_1", node("request", "https://api.example.com:8080/tickets", "{}"));
		nodes.put("time_1", node("request", "https://api.example.com/at/12:30", "{}"));
		nodes.put("query_1", node("request", "https://api.example.com/tickets?range=a:b", "{}"));
		nodes.put("reference_1", node("request", "https://api.example.com/tickets/{#webhook.body.$['a:b']}", "{}"));
		nodes.put("escape_1", node("operation", "{url}/tags/a\\\\:b", "{}"));
		nodes.put("placeholder_1", node("operation", "{url}/{tenant:id}", "{}"));
		nodes.put(INCORRECT, node("request", "https://api.example.com/tickets/:id", "{}"));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes)))
			.containsExactly(new Found(INCORRECT, "/draft/nodes/" + INCORRECT + "/url", MISMATCH));
	}

	/** The last column has the place of the error. The URL has 1 error for each code, also with 2 incorrect names. */
	@ParameterizedTest(name = "{1} with {2}")
	@CsvSource(delimiter = '|', textBlock = """
			query-name-repeated  | https://api.example.com/tickets?state=new                         | { "query": { "state": "open" } }                   | /request/query/state
			query-name-repeated  | https://api.example.com/tickets?a/b=1                             | { "query": { "a/b": 2 } }                          | /request/query/a~1b
			query-name-repeated  | https://api.example.com/tickets?state=new&page=1&state=open       | {}                                                 | /url
			query-name-repeated  | https://api.example.com/tickets?a=1&a=2&b=1&b=2                   | {}                                                 | /url
			query-name-reference | https://api.example.com/tickets                                   | { "query": { "{#webhook.query.$.name}": "open" } } | /request/query/{#webhook.query.$.name}
			query-name-reference | https://api.example.com/tickets                                   | { "query": { "filter[{#global.field}]": "open" } } | /request/query/filter[{#global.field}]
			query-name-reference | https://api.example.com/tickets?{#webhook.query.$.name}=open      | {}                                                 | /url
			query-name-reference | https://api.example.com/tickets?filter[{#global.field}]=open      | {}                                                 | /url
			""")
	void examineGivesTheErrorOfTheQueryWhenANameOccurs2TimesOrHoldsAReference(String code, String url, String request,
			String place) {
		assertThat(errorsOfNode(node("request", url, request))).containsExactly(new Found(ALIAS, NODE + place, code));
	}

	/** In the node {@code reference_1}, the text {@code &page=} is a part of a reference and not a query name. */
	@Test
	void examineGivesOnlyTheErrorOfTheIncorrectNodeWhenOtherQueryNamesOccur1Time() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("query_1", node("request", "https://api.example.com/tickets?state=new&page=1",
				"{ \"query\": { \"sort\": \"state\", \"limit\": \"{#global.limit}\" } }"));
		nodes.put("value_1", node("operation", "{url}/tickets?state={#webhook.query.$.state}",
				"{ \"query\": { \"page\": 1 }, \"path\": {}, \"body\": { \"state\": \"new\" } }"));
		nodes.put("reference_1",
				node("request", "https://api.example.com/tickets?page={#webhook.body.$['a&page=1']}", "{}"));
		nodes.put("fragment_1", node("request", "https://api.example.com/tickets?state=new#a&state=open", "{}"));
		nodes.put(INCORRECT, node("request", "https://api.example.com/tickets?state=new",
				"{ \"query\": { \"state\": \"new\" } }"));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactly(new Found(INCORRECT,
				"/draft/nodes/" + INCORRECT + "/request/query/state", "query-name-repeated"));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("urlsWithACredential")
	void examineGivesClearTextCredentialAtTheUrlWhenItHasAUsernameOrAPassword(String type, String form, String url) {
		assertThat(errorsOfNode(node(type, url, "{}"))).containsExactly(new Found(ALIAS, NODE + "/url", CLEAR_TEXT));
	}

	static Stream<Arguments> urlsWithACredential() {
		String password = randomText();
		return Stream.of(arguments("request", "a username", "https://bob@api.example.com/tickets"),
				arguments("request", "a username and a password",
						"https://bob:" + password + "@api.example.com/tickets"),
				arguments("request", "a password after a reference",
						"https://{#global.user}:" + password + "@api.example.com/tickets"),
				arguments("request", "a password without a username",
						"https://:" + password + "@api.example.com/tickets"),
				arguments("request", "a scheme in capital letters", "HTTPS://bob@api.example.com/tickets"),
				arguments("request", "no path", "https://bob@api.example.com"),
				arguments("request", "a reference in another part",
						"https://bob@api.example.com/tickets/{#webhook.body.$.id}"),
				arguments("request", "a reference as the scheme", "{#global.scheme}://bob@api.example.com/tickets"),
				arguments("request", "a placeholder", "https://{username}@api.example.com/tickets"),
				arguments("request", "an escaped reference", "https://{##global.user}@api.example.com/tickets"),
				arguments("operation", "a username", "https://bob@api.example.com/tickets"),
				arguments("request", "a reference as the start of the URL",
						"{#global.base}bob:" + password + "@api.example.com/tickets"),
				arguments("request", "a third slash before the username", "https:///bob@api.example.com/tickets"),
				arguments("operation", "a password after a placeholder",
						"https://{username}:" + password + "@api.example.com/tickets"),
				arguments("operation", "a placeholder in another part", "https://bob@api.example.com/{version}"));
	}

	/** An empty username and an empty password are no credential, and a colon in a reference divides nothing. */
	@Test
	void examineGivesOnlyTheErrorOfTheIncorrectNodeWhenOtherUrlsHaveNoClearTextCredential() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("path_1", node("request", "https://api.example.com/users/bob@example.com", "{}"));
		nodes.put("query_1", node("request", "https://api.example.com/users?mail=bob@example.com", "{}"));
		nodes.put("query_without_a_path_1", node("request", "https://api.example.com?mail=bob@example.com", "{}"));
		nodes.put("reference_1", node("request", "https://{#global.user}@api.example.com/tickets", "{}"));
		nodes.put("reference_2",
				node("request", "https://{#global.user}:{#global.password}@api.example.com/tickets", "{}"));
		nodes.put("reference_3", node("request", "https://{#webhook.body.$['a:b']}@api.example.com/tickets", "{}"));
		nodes.put("no_password_1", node("request", "https://{#global.user}:@api.example.com/tickets", "{}"));
		nodes.put("no_username_1", node("request", "https://:{#global.password}@api.example.com/tickets", "{}"));
		nodes.put("filter_1",
				node("request", "https://{#webhook.body.$.hosts[?(@.main == 1)].name}/tickets", "{}"));
		nodes.put("placeholder_1", node("operation", "https://{username}@api.example.com/tickets", "{}"));
		nodes.put("placeholder_2", node("operation", "https://{username}:{password}@api.example.com/tickets", "{}"));
		nodes.put(INCORRECT, node("request", "https://bob@api.example.com/tickets", "{}"));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes)))
			.containsExactly(new Found(INCORRECT, "/draft/nodes/" + INCORRECT + "/url", CLEAR_TEXT));
	}

	@ParameterizedTest(name = "{0} {1}")
	@CsvSource({ "request, Authorization", "request, Proxy-Authorization", "request, Cookie", "request, authorization",
			"request, PROXY-AUTHORIZATION", "request, cookie", "request, 'Authorization '", "request, ' Cookie'",
			"operation, Authorization",
			"operation, Proxy-Authorization", "operation, Cookie", "operation, authorization" })
	void examineGivesClearTextCredentialAtTheHeaderWhenItHasNoReference(String type, String header) {
		assertThat(errorsOfNode(nodeWithHeader(type, header, "\"Bearer " + randomText() + "\"")))
			.containsExactly(new Found(ALIAS, NODE + "/request/header/" + header, CLEAR_TEXT));
	}

	/** <code>{##</code> gives the text <code>{#</code>, and an item name has no space and does not start with #. */
	@ParameterizedTest(name = "{0} {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			request   | "{token}"
			request   | "Basic {basicAuth}"
			request   | "Bearer {##global.token}"
			request   | 5
			request   | ""
			request   | null
			request   | [ "Bearer abc" ]
			request   | [ "Bearer abc", "Bearer def" ]
			request   | [ "{#global.token}", "Bearer abc" ]
			request   | { "$oc_expr": "'Bearer abc'" }
			operation | "Bearer {##global.token}"
			operation | "Bearer {my token}"
			operation | "Bearer {}"
			operation | "Bearer \\\\{token}"
			operation | 5
			operation | ""
			operation | null
			operation | [ "{token}", "Bearer abc" ]
			""")
	void examineGivesClearTextCredentialWhenTheHeaderHasNoReferenceAndNoPlaceholderOfAnOperation(String type,
			String value) {
		assertThat(errorsOfNode(nodeWithHeader(type, "Authorization", value)))
			.containsExactly(new Found(ALIAS, NODE + "/request/header/Authorization", CLEAR_TEXT));
	}

	/** Core examines no other place for a credential: the last 2 nodes have one in another header and in the body. */
	@Test
	void examineGivesOnlyTheErrorOfTheIncorrectNodeWhenOtherHeadersHoldAReferenceOrAPlaceholderOfAnOperation() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("reference_1", nodeWithHeader("request", "Authorization", "\"{#global.token}\""));
		nodes.put("reference_2", nodeWithHeader("request", "Cookie", "\"session={#webhook.header.$.session}\""));
		nodes.put("reference_3", nodeWithHeader("operation", "Proxy-Authorization", "\"Basic {#global.token}\""));
		nodes.put("list_1", nodeWithHeader("request", "Cookie", "[ \"{#global.token}\", \"{#global.other}\" ]"));
		nodes.put("list_2", nodeWithHeader("request", "Cookie", "[]"));
		nodes.put("expression_1",
				nodeWithHeader("request", "Authorization", "{ \"$oc_expr\": \"{#global.token} orElse 'none'\" }"));
		nodes.put("placeholder_1", nodeWithHeader("operation", "Authorization", "\"{token}\""));
		nodes.put("placeholder_2", nodeWithHeader("operation", "authorization", "\"Basic {basicAuth}\""));
		nodes.put("placeholder_3", nodeWithHeader("operation", "Cookie", "\"session={no-such.item}\""));
		nodes.put("other_header_1", nodeWithHeader("request", "X-Api-Key", "\"" + randomText() + "\""));
		nodes.put("body_1", node("request", "https://api.example.com/login",
				"{ \"body\": { \"Authorization\": \"" + randomText() + "\" } }"));
		nodes.put(INCORRECT, nodeWithHeader("request", "Authorization", "\"Bearer " + randomText() + "\""));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactly(
				new Found(INCORRECT, "/draft/nodes/" + INCORRECT + "/request/header/Authorization", CLEAR_TEXT));
	}

	/**
	 * A permitted value is a reference, and in an operation also a placeholder. In the row of {@code cookie}, the 2
	 * quoted texts look like 1 reference together.
	 */
	@ParameterizedTest(name = "{0} {1}: {2}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			request   | Authorization       | { "$oc_expr": "'Bearer {#global.token}'" }
			request   | Proxy-Authorization | { "$oc_expr": "concat('Basic ', '{#global.token}')" }
			request   | cookie              | { "$oc_expr": "'{#global.token' orElse '}'" }
			request   | Authorization       | [ { "$oc_expr": "{#global.token}" }, { "$oc_expr": "'{#global.token}'" } ]
			operation | Authorization       | { "$oc_expr": "'Bearer {token}'" }
			operation | Proxy-Authorization | { "$oc_expr": "'{#global.token}' orElse '{token}'" }
			operation | Cookie              | [ { "$oc_expr": "{token}" }, { "$oc_expr": "'session={token}'" } ]
			""")
	void examineGivesClearTextCredentialWhenAnExpressionInTheHeaderHasNoPermittedValueOutsideAQuotedText(String type,
			String header, String value) {
		assertThat(errorsOfNode(nodeWithHeader(type, header, value)))
			.containsExactly(new Found(ALIAS, NODE + "/request/header/" + header, CLEAR_TEXT));
	}

	/** A raw request has no connector, so the placeholder is no permitted value and names no item. */
	@Test
	void examineGivesTheErrorsOfTheCredentialAndOfThePlaceholderWhenTheExpressionOfARawRequestHasAPlaceholder() {
		String node = nodeWithHeader("request", "Authorization", expression("'{#global.token}' orElse {token}"));

		assertThat(errorsOfNode(node)).containsExactlyInAnyOrder(
				new Found(ALIAS, NODE + "/request/header/Authorization", CLEAR_TEXT),
				new Found(ALIAS, NODE + "/request/header/Authorization/$oc_expr", PLACEHOLDER_NOT_USABLE));
	}

	/** The header of {@code plain_1} is no expression, so its quotes have no effect. */
	@Test
	void examineGivesOnlyTheErrorsOfTheIncorrectNodesWhenOtherExpressionsHaveAReferenceOutsideAQuotedText() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("outside_1",
				nodeWithHeader("request", "Authorization", expression("'{#global.old}' orElse {#global.token}")));
		nodes.put("between_1", nodeWithHeader("request", "Cookie",
				expression("'{#webhook.body.$[\\\"' orElse {#global.token} orElse '\\\"]}'")));
		nodes.put("placeholder_1",
				nodeWithHeader("operation", "Authorization", expression("concat('{token} ', {token})")));
		nodes.put("plain_1", nodeWithHeader("request", "Authorization", "\"'{#global.token}'\""));
		nodes.put("no_end_1", nodeWithHeader("request", "Authorization", expression("'Bearer abc")));
		nodes.put(INCORRECT, nodeWithHeader("request", "Authorization", expression("'{#global.token}'")));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactlyInAnyOrder(
				new Found("no_end_1", "/draft/nodes/no_end_1/request/header/Authorization/$oc_expr",
						"invalid-expression"),
				new Found(INCORRECT, "/draft/nodes/" + INCORRECT + "/request/header/Authorization", CLEAR_TEXT));
	}

	/** Core does not know the names in an expression, so it compares none of them with the URL. */
	@ParameterizedTest(name = "{0} {1}: {2}")
	@CsvSource({ "request, https://api.example.com/tickets, path", "request, https://api.example.com/tickets/:id, path",
			"request, https://api.example.com/tickets?state=new, query",
			"request, https://api.example.com/tickets, header",
			"operation, {url}/tickets, path", "operation, {url}/tickets, query", "operation, {url}/tickets, header" })
	void examineGivesExpressionNotPermittedAtThePartWhenTheFullPathQueryOrHeaderIsAnExpression(String type, String url,
			String part) {
		String request = "{ \"" + part + "\": " + expression("{#webhook.body.$.values}") + " }";

		assertThat(errorsOfNode(node(type, url, request)))
			.containsExactly(new Found(ALIAS, NODE + "/request/" + part, NOT_PERMITTED));
	}

	/** The first expression does not follow the language, and the second one names a node that no test workflow has. */
	@Test
	void examineGivesOnlyExpressionNotPermittedWhenTheExpressionOfAFullPartHasAnErrorToo() {
		Map<String, String> nodes = new LinkedHashMap<>();
		List<Found> expected = new ArrayList<>();
		for (String part : List.of("path", "query", "header")) {
			for (String expression : List.of("1 = 2", "{#createCI_9.rs.body.$}")) {
				String alias = part + "_" + (nodes.size() + 1);
				nodes.put(alias, node("request", "https://api.example.com/tickets",
						"{ \"" + part + "\": " + expression(expression) + " }"));
				expected.add(new Found(alias, "/draft/nodes/" + alias + "/request/" + part, NOT_PERMITTED));
			}
		}

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactlyInAnyOrderElementsOf(expected);
	}

	/** The field {@code request} permits only its 4 fields, so the key of an expression is an unknown field there. */
	@Test
	void examineGivesOnlyTheErrorsOfTheHeaderAndOfTheRequestWhenTheFullBodyIsAnExpressionToo() {
		String expression = expression("{#webhook.body.$.values}");
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("body_1", node("request", "https://api.example.com/tickets", "{ \"body\": " + expression + " }"));
		nodes.put("values_1", node("request", "https://api.example.com/tickets/:id", """
				{ "path": { "id": EXPR }, "query": { "state": EXPR }, "header": { "X-State": EXPR } }
				""".replace("EXPR", expression)));
		nodes.put("request_1", node("request", "https://api.example.com/tickets", expression));
		nodes.put(INCORRECT, node("request", "https://api.example.com/tickets", "{ \"header\": " + expression + " }"));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactlyInAnyOrder(
				new Found("request_1", "/draft/nodes/request_1/request/$oc_expr", "unknown-field"),
				new Found(INCORRECT, "/draft/nodes/" + INCORRECT + "/request/header", NOT_PERMITTED));
	}

	/** The rule of a clear-text credential does not apply to the script, so the header has only 1 error. */
	@ParameterizedTest(name = "{0} {1}")
	@CsvSource({ "request, Authorization", "request, Proxy-Authorization", "request, Cookie", "request, authorization",
			"request, PROXY-AUTHORIZATION", "request, 'Cookie '", "operation, Authorization",
			"operation, Proxy-Authorization", "operation, Cookie", "operation, cookie" })
	void examineGivesOnlyScriptNotPermittedAtTheHeaderWhenAHeaderWithACredentialIsAScript(String type, String header) {
		for (String inputs : List.of("{}", "{ \"token\": \"{#global.token}\" }",
				"{ \"token\": { \"$oc_expr\": \"{#global.token} orElse 'none'\" } }", "{ \"token\": \"{token}\" }")) {
			assertThat(errorsOfNode(nodeWithHeader(type, header, script(inputs, "return token;"))))
				.as("the errors of a script with the inputs %s", inputs)
				.containsExactly(new Found(ALIAS, NODE + "/request/header/" + header, SCRIPT_NOT_PERMITTED));
		}
	}

	/** Each script has an input with a reference, which passes the rule of a clear-text credential for the full header. */
	@ParameterizedTest(name = "{0} {1}")
	@CsvSource(delimiter = '|', textBlock = """
			request   | [ "{#global.token}", SCRIPT ] | /1
			request   | [ SCRIPT ]                    | /0
			operation | [ "{token}", [ SCRIPT ] ]     | /1/0
			request   | { "a": SCRIPT }               | /a
			""")
	void examineGivesOnlyScriptNotPermittedAtTheScriptWhenAListOrAnObjectInTheHeaderAuthorizationHoldsIt(String type,
			String value, String path) {
		String header = value.replace("SCRIPT", script("{ \"token\": \"{#global.token}\" }", "return token;"));

		assertThat(errorsOfNode(nodeWithHeader(type, "Authorization", header)))
			.containsExactly(new Found(ALIAS, NODE + "/request/header/Authorization" + path, SCRIPT_NOT_PERMITTED));
	}

	/** Core does not know the names that the script gives, so it compares none of them with the URL. */
	@ParameterizedTest(name = "{0} {1}: {2}")
	@CsvSource({ "request, https://api.example.com/tickets, path", "request, https://api.example.com/tickets/:id, path",
			"request, https://api.example.com/tickets?state=new, query",
			"request, https://api.example.com/tickets, header",
			"operation, {url}/tickets, path", "operation, {url}/tickets, query", "operation, {url}/tickets, header" })
	void examineGivesOnlyScriptNotPermittedAtThePartWhenTheFullPathQueryOrHeaderIsAScript(String type, String url,
			String part) {
		String request = "{ \"" + part + "\": " + script("{ \"id\": \"{#webhook.body.$.id}\" }", "return { id };") + " }";

		assertThat(errorsOfNode(node(type, url, request)))
			.containsExactly(new Found(ALIAS, NODE + "/request/" + part, SCRIPT_NOT_PERMITTED));
	}

	/** The last column has the place of each error, with a space between 2 places. The code of the script holds a name. */
	@ParameterizedTest(name = "{0} with {1}")
	@CsvSource(delimiter = '|', textBlock = """
			request   | { "path": { "id": 1 } }                         | /request/path/id
			request   | { "path": { "id": 1, "a/b": "{#global.id}" } }  | /request/path/id /request/path/a~1b
			operation | { "path": { "id": "{#webhook.body.$.id}" } }    | /request/path/id
			""")
	void examineGivesUrlParameterMismatchAtEachPathParameterWhenTheUrlIsAScript(String type, String request,
			String places) {
		List<Found> expected = Stream.of(places.split(" "))
			.map(place -> new Found(ALIAS, NODE + place, MISMATCH))
			.toList();

		assertThat(errorsOfNode(nodeWithAScriptAsTheUrl(type, request)))
			.containsExactlyInAnyOrderElementsOf(expected);
	}

	/** The first 3 nodes have no error. The other ones show that a script as the URL hides no error of the request. */
	@Test
	void examineGivesOnlyTheErrorsOfTheIncorrectNodesWhenTheUrlOfEachNodeIsAScript() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("request_1", nodeWithAScriptAsTheUrl("request", "{}"));
		nodes.put("request_2", nodeWithAScriptAsTheUrl("request",
				"{ \"path\": {}, \"query\": { \"id\": 1 }, \"header\": { \"Cookie\": \"{#global.id}\" }, \"body\": 5 }"));
		nodes.put("operation_1",
				nodeWithAScriptAsTheUrl("operation", "{ \"header\": { \"Authorization\": \"{token}\" } }"));
		nodes.put("credential_1",
				nodeWithAScriptAsTheUrl("request", "{ \"header\": { \"Cookie\": \"" + randomText() + "\" } }"));
		nodes.put("query_1", nodeWithAScriptAsTheUrl("request", "{ \"query\": { \"{#global.field}\": 1 } }"));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactlyInAnyOrder(
				new Found("credential_1", "/draft/nodes/credential_1/request/header/Cookie", CLEAR_TEXT),
				new Found("query_1", "/draft/nodes/query_1/request/query/{#global.field}", "query-name-reference"));
	}

	@Test
	void examineGivesEachErrorWhen1RequestBreaksEachRule() {
		String node = node("request", "https://bob@api.example.com/tickets/:id?state=new", """
				{ "query": { "state": "open" }, "colour": "red",
				  "header": { "Authorization": "Bearer abc", "Cookie": "a=b" } }
				""");

		assertThat(errorsOfNode(node)).containsExactlyInAnyOrder(new Found(ALIAS, NODE + "/url", CLEAR_TEXT),
				new Found(ALIAS, NODE + "/url", MISMATCH),
				new Found(ALIAS, NODE + "/request/query/state", "query-name-repeated"),
				new Found(ALIAS, NODE + "/request/header/Authorization", CLEAR_TEXT),
				new Found(ALIAS, NODE + "/request/header/Cookie", CLEAR_TEXT),
				new Found(ALIAS, NODE + "/request/colour", "unknown-field"));
	}

	/** Without a readable URL and without a readable path, core has nothing to compare, and it names only that part. */
	@Test
	void examineGivesOnlyTheErrorOfThePartWhenTheUrlOrThePathOfARequestIsUnreadable() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("no_url_1", "{ \"type\": \"request\", \"method\": \"GET\", \"request\": { \"path\": { \"id\": 1 } } }");
		nodes.put("wrong_url_1", "{ \"type\": \"request\", \"method\": \"GET\", \"url\": 5,"
				+ " \"request\": { \"path\": { \"id\": 1 } } }");
		nodes.put("wrong_path_1", node("request", "https://api.example.com/tickets/:id", "{ \"path\": \"1\" }"));
		nodes.put(INCORRECT, node("request", "https://bob@api.example.com/tickets", "{}"));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactlyInAnyOrder(
				new Found("no_url_1", "/draft/nodes/no_url_1/url", "missing-field"),
				new Found("wrong_url_1", "/draft/nodes/wrong_url_1/url", "wrong-type"),
				new Found("wrong_path_1", "/draft/nodes/wrong_path_1/request/path", "wrong-type"),
				new Found(INCORRECT, "/draft/nodes/" + INCORRECT + "/url", CLEAR_TEXT));
	}

	/**
	 * The path reader needs many seconds for the wrong paths, and for the filters, of a body of almost 5 MB. The URL and
	 * the header {@code Cookie} are texts in which the rules of a request look for a reference.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("requestsOfAlmost5Megabytes")
	@Timeout(value = 4, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void examineStopsInAShortTimeWhenARequestHoldsAlmost5MegabytesOfReferences(String form, String path,
			String request) {
		List<Found> errors = errorsOfNode(node("request", "https://bob@api.example.com/" + path, request));

		assertThat(errors).contains(new Found(ALIAS, NODE + "/url", CLEAR_TEXT));
	}

	static Stream<Arguments> requestsOfAlmost5Megabytes() {
		String wrongPaths = "{#webhook.body.$x}".repeat(130_000);
		return Stream.of(
				arguments("wrong paths in the URL and in a header", wrongPaths,
						"{ \"header\": { \"Cookie\": \"session=" + wrongPaths + "\" } }"),
				arguments("filters in the URL", "{#webhook.body.$[?(@.a)]}".repeat(190_000), "{}"));
	}

	/**
	 * The long list has more errors than the result can have, and no rule says which of them the result has. The short
	 * list shows that the examination reads each element: only the first one has no reference.
	 */
	@Test
	@Timeout(value = 4, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void examineStopsInAShortTimeWhenAHeaderIsAListOf200000TextsWithAWrongPath() {
		String wrongPath = "\"{#webhook.body.$x}\"";
		String longList = "[" + (wrongPath + ",").repeat(199_999) + wrongPath + "]";

		assertThat(errorsOfNode(nodeWithHeader("request", "Cookie", longList))).hasSizeBetween(1, 100);
		assertThat(errorsOfNode(nodeWithHeader("request", "Cookie", "[ \"session=abc\", " + wrongPath + " ]")))
			.containsExactlyInAnyOrder(new Found(ALIAS, NODE + "/request/header/Cookie", CLEAR_TEXT),
					new Found(ALIAS, NODE + "/request/header/Cookie/1", "invalid-reference"));
	}

	/** @param request the JSON text of the field {@code request} */
	private static String node(String type, String url, String request) {
		String connector = type.equals("operation") ? "\"connector\": \"6f1c2a\", " : "";
		return "{ \"type\": \"" + type + "\", " + connector + "\"method\": \"POST\", \"url\": \"" + url
				+ "\", \"request\": " + request + " }";
	}

	/** @param value the JSON text of the value of the header */
	private static String nodeWithHeader(String type, String header, String value) {
		return node(type, "https://api.example.com/tickets",
				"{ \"header\": { \"" + header + "\": " + value + " } }");
	}

	/** @param request the JSON text of the field {@code request} */
	private static String nodeWithAScriptAsTheUrl(String type, String request) {
		String script = script("{ \"base\": \"{#global.base}\" }", "return base + '/tickets/:id';");
		return node(type, "URL", request).replace("\"URL\"", script);
	}

	/** The JSON text of a script in a field of a node. */
	private static String script(String inputs, String code) {
		return "{ \"$oc_script\": { \"inputs\": " + inputs + ", \"code\": \"" + code + "\" } }";
	}

	/** The JSON text of an expression in a request. */
	private static String expression(String text) {
		return "{ \"$oc_expr\": \"" + text + "\" }";
	}

	/** A text that stands for a credential, so that no test holds one. */
	private static String randomText() {
		return "Key-" + UUID.randomUUID();
	}

	/** The errors of a workflow with 1 node, whose alias is {@value #ALIAS}. */
	private static List<Found> errorsOfNode(String node) {
		return errorsOf(WorkflowFixture.withNode(ALIAS, node));
	}

	private static List<Found> errorsOf(ObjectNode workflow) {
		return WorkflowRules.examine(WorkflowBody.parse(workflow.toString().getBytes(UTF_8)).orElseThrow())
			.errors()
			.stream()
			.map(error -> new Found(error.alias(), error.path(), error.code().code()))
			.toList();
	}

	/** An error with the text of its code, as a response gives it. */
	private record Found(String alias, String path, String code) {

	}

}
