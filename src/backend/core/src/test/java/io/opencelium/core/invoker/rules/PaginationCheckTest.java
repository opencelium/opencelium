package io.opencelium.core.invoker.rules;

import java.util.stream.Stream;

import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import tools.jackson.databind.JsonNode;

import static io.opencelium.core.invoker.check.InvokerCheckRun.invokerOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * An operation of the element {@code operations} can have 1 pagination: how the external API gives a long list in
 * pages. The check of a file with a valid pagination gives the file as valid, and the JSON form holds the pagination of
 * each operation as an object, with a field for each attribute of the file.
 * <p>
 * Each test puts the pagination into an operation that has its target: a query parameter for {@code param}, a header
 * for {@code header}, and a field of the body for {@code field}. A pagination of the paging kind {@code link} has no
 * target. The file has no test operation, so that no rule of the test operation applies.
 */
class PaginationCheckTest {

	/** A GET request without a parameter, for a pagination without a target. */
	private static final String PLAIN_REQUEST = "<request method=\"GET\" url=\"{url}/things\"/>";

	@ParameterizedTest(name = "{0}")
	@MethodSource("paginations")
	void checkGivesTheFileAsValidWithThePaginationInTheJsonFormWhenTheOperationHasAValidPagination(String form,
			String request, String pagination, String jsonForm) throws JSONException {
		JsonNode object = invokerOf(file(operation("listThings", request, pagination))).at("/operations/0/pagination");

		assertThat(object.isObject()).as("the pagination %s is an object", object).isTrue();
		JSONAssert.assertEquals(jsonForm, object.toString(), JSONCompareMode.STRICT);
	}

	/** The examples of the 4 paging kinds, each in an operation that has its target. */
	static Stream<Arguments> paginations() {
		return Stream.of(
				arguments("offset with a query parameter, items and total",
						"""
								<request method="GET" url="{url}/rest/api/3/search">
								  <params>
								    <param name="startAt" in="query" type="integer">0</param>
								    <param name="maxResults" in="query" type="integer">50</param>
								  </params>
								</request>""",
						"<pagination kind=\"offset\" param=\"startAt\" items=\"body.$.issues\" total=\"body.$.total\"/>",
						"""
								{ "kind": "offset", "param": "startAt", "items": "body.$.issues", "total": "body.$.total" }
								"""),
				arguments("page with a query parameter",
						"""
								<request method="GET" url="{url}/things">
								  <params><param name="page" in="query" type="integer">1</param></params>
								</request>""",
						"<pagination kind=\"page\" param=\"page\" items=\"body.$\"/>",
						"""
								{ "kind": "page", "param": "page", "items": "body.$" }
								"""),
				arguments("cursor with a query parameter without a default value",
						"""
								<request method="GET" url="{url}/users.list">
								  <params><param name="cursor" in="query" type="string"/></params>
								</request>""",
						"<pagination kind=\"cursor\" param=\"cursor\" next=\"body.$.response_metadata.next_cursor\""
								+ " items=\"body.$.members\"/>",
						"""
								{ "kind": "cursor", "param": "cursor", "next": "body.$.response_metadata.next_cursor",
								  "items": "body.$.members" }
								"""),
				arguments("cursor with a header",
						"""
								<request method="GET" url="{url}/docs">
								  <headers><header name="x-ms-continuation"/></headers>
								</request>""",
						"<pagination kind=\"cursor\" header=\"x-ms-continuation\" next=\"header.$.x-ms-continuation\""
								+ " items=\"body.$.Documents\"/>",
						"""
								{ "kind": "cursor", "header": "x-ms-continuation", "next": "header.$.x-ms-continuation",
								  "items": "body.$.Documents" }
								"""),
				arguments("cursor with a field of a GraphQL body, next and more",
						"""
								<request method="POST" url="{url}/graphql">
								  <body contentType="application/json" graphql="true">
								    <field name="query" type="string"/>
								    <field name="variables" type="object">
								      <field name="after" type="string"/>
								    </field>
								  </body>
								</request>""",
						"<pagination kind=\"cursor\" field=\"variables.after\""
								+ " next=\"body.$.data.viewer.repositories.pageInfo.endCursor\""
								+ " more=\"body.$.data.viewer.repositories.pageInfo.hasNextPage\""
								+ " items=\"body.$.data.viewer.repositories.nodes\"/>",
						"""
								{ "kind": "cursor", "field": "variables.after",
								  "next": "body.$.data.viewer.repositories.pageInfo.endCursor",
								  "more": "body.$.data.viewer.repositories.pageInfo.hasNextPage",
								  "items": "body.$.data.viewer.repositories.nodes" }
								"""),
				arguments("link with a quoted name in the body", PLAIN_REQUEST,
						"<pagination kind=\"link\" next=\"body.$['@odata.nextLink']\" items=\"body.$.value\"/>",
						"""
								{ "kind": "link", "next": "body.$['@odata.nextLink']", "items": "body.$.value" }
								"""),
				arguments("link with the Link header", PLAIN_REQUEST,
						"<pagination kind=\"link\" next=\"header.$.link.next\" items=\"body.$\"/>",
						"""
								{ "kind": "link", "next": "header.$.link.next", "items": "body.$" }
								"""));
	}

	@Test
	void checkGivesThePaginationOfEachOperationWhenTwoOperationsHaveAPaginationAndOneHasNone() throws JSONException {
		String pageRequest = """
				<request method="GET" url="{url}/projects">
				  <params><param name="page" in="query" type="integer">0</param></params>
				</request>""";
		String file = file(operation("listIssues", PLAIN_REQUEST,
				"<pagination kind=\"link\" next=\"header.$.link.next\" items=\"body.$\"/>")
				+ operation("listProjects", pageRequest,
						"<pagination kind=\"page\" param=\"page\" items=\"body.$.values\" more=\"body.$.hasMore\"/>")
				+ operation("getStatus", PLAIN_REQUEST, ""));

		JsonNode operations = invokerOf(file).path("operations");

		JSONAssert.assertEquals("""
				{ "kind": "link", "next": "header.$.link.next", "items": "body.$" }
				""", operations.at("/0/pagination").toString(), JSONCompareMode.STRICT);
		JSONAssert.assertEquals("""
				{ "kind": "page", "param": "page", "items": "body.$.values", "more": "body.$.hasMore" }
				""", operations.at("/1/pagination").toString(), JSONCompareMode.STRICT);
		assertThat(operations.path(2).has("pagination")).as("the operation without a pagination has one").isFalse();
	}

	/** @return an operation with the request, the pagination and 1 response without a body */
	private static String operation(String id, String request, String pagination) {
		return """
				<operation id="%s" name="%s">
				%s
				%s
				<responses><response status="200"/></responses>
				</operation>
				""".formatted(id, id, request, pagination);
	}

	/** @return a file with the item {@code url}, which starts the URL of each request, and the operations */
	private static String file(String operations) {
		return """
				<invoker formatVersion="1">
				  <name>Paging Desk</name>
				  <config>
				    <item name="url" access="public" required="true">https://desk.example.com</item>
				  </config>
				  <operations>
				%s
				  </operations>
				</invoker>
				""".formatted(operations);
	}

}
