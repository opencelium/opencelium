package io.opencelium.core.workflow.rules;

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
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fixture.WorkflowFixture;
import io.opencelium.core.workflow.shared.WorkflowBody;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rules of the request of a raw request and of a connector operation. The {@code :name} parts of the URL and the
 * names in {@code request.path} are the same, a query name holds no reference and occurs 1 time, a node has no
 * clear-text credential, and {@code request.header} has no {@code Content-Type}.
 * <p>
 * The URL has 1 error for all of its names that {@code request.path} does not have, and each name of
 * {@code request.path} that the URL does not have has its own error. An error of a query name is at the name in
 * {@code request.query}, and at the URL when only the query string of the URL has the fault.
 * <p>
 * A clear-text credential is a username or a password in the URL, or a value of a header {@code Authorization},
 * {@code Proxy-Authorization} or {@code Cookie}, each without a reference. In a connector operation, a placeholder
 * passes too, also one that names no item of the connector. A header name is not case-sensitive. Each element of a list
 * in such a header is a value of its own, and the header has 1 error.
 * <p>
 * A test of correct requests has 1 more node with an error, so that it shows that the examination names only that node.
 */
class RequestRulesTest {

	private static final String ALIAS = "node_1";

	private static final String NODE = "/draft/nodes/" + ALIAS;

	private static final String INCORRECT = "incorrect_1";

	private static final String MISMATCH = "url-parameter-mismatch";

	private static final String CLEAR_TEXT = "clear-text-credential";

	private static final String CONTENT_TYPE_HEADER = "content-type-header";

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
			request   | { "$oc_expr": "'Bearer ' + 'abc'" }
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
				nodeWithHeader("request", "Authorization", "{ \"$oc_expr\": \"'Bearer ' + {#global.token}\" }"));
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

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "Content-Type", "content-type", "CONTENT-TYPE", "Content-Type " })
	void examineGivesContentTypeHeaderWhenARequestHasTheHeader(String header) {
		Found error = new Found(ALIAS, NODE + "/request/header/" + header, CONTENT_TYPE_HEADER);

		assertThat(errorsOfNode(nodeWithHeader("request", header, "\"application/json\""))).containsExactly(error);
		assertThat(errorsOfNode(nodeWithHeader("operation", header, "\"{#global.mediaType}\"")))
			.containsExactly(error);
	}

	@Test
	void examineGivesOnlyTheErrorOfTheIncorrectNodeWhenTheNameOfAnotherHeaderHoldsContentType() {
		Map<String, String> nodes = new LinkedHashMap<>();
		nodes.put("other_header_1", nodeWithHeader("request", "X-Content-Type-Options", "\"nosniff\""));
		nodes.put(INCORRECT, nodeWithHeader("request", "Content-Type", "\"text/plain\""));

		assertThat(errorsOf(WorkflowFixture.withNodes(nodes))).containsExactly(new Found(INCORRECT,
				"/draft/nodes/" + INCORRECT + "/request/header/Content-Type", CONTENT_TYPE_HEADER));
	}

	@Test
	void examineGivesEachErrorWhen1RequestBreaksEachRule() {
		String node = node("request", "https://bob@api.example.com/tickets/:id?state=new", """
				{ "query": { "state": "open" }, "colour": "red",
				  "header": { "Content-Type": "text/plain", "Authorization": "Bearer abc", "Cookie": "a=b" } }
				""");

		assertThat(errorsOfNode(node)).containsExactlyInAnyOrder(new Found(ALIAS, NODE + "/url", CLEAR_TEXT),
				new Found(ALIAS, NODE + "/url", MISMATCH),
				new Found(ALIAS, NODE + "/request/query/state", "query-name-repeated"),
				new Found(ALIAS, NODE + "/request/header/Authorization", CLEAR_TEXT),
				new Found(ALIAS, NODE + "/request/header/Cookie", CLEAR_TEXT),
				new Found(ALIAS, NODE + "/request/header/Content-Type", CONTENT_TYPE_HEADER),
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
