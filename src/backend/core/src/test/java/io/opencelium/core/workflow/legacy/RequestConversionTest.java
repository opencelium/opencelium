package io.opencelium.core.workflow.legacy;

import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.workflow.shared.CheckResponse;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBinding;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.httpRequest;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withEndpoint;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFieldBindings;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withHeader;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static io.opencelium.core.workflow.legacy.ConvertedTemplate.EACH_CODE_CORRECT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class RequestConversionTest {

	private static final String MARKER = "Marker4711";

	private static final String ALIAS = "tickets_read_1";

	private static final String REQUEST = "/draft/nodes/" + ALIAS + "/request";

	private static final String TITLE = REQUEST + "/body/title";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Test
	void convertKeepsTheNamesAndTheValuesOfTheRequestWhenTheFileHasAMethodAndAnHttpRequest() {
		ObjectNode method = withFields(withHeader(
				withEndpoint(method("0", "tickets.read"), "{url}/tickets?state=open&limit=50"), """
						{ "Accept": "application/json", "Authorization": "Basic {token}", "X-Retry": 3 }"""), """
				{ "title": "New", "team": "{team}", "count": 5, "share": 1.5, "open": true, "note": null,
				  "tags": [ "a", { "id": 7, "more": [] } ] }""");
		ObjectNode request = withFields(
				withHeader(withEndpoint(httpRequest("1", "notify"), "https://api.example.com/messages?channel=ops"), """
						{ "X-Kind": "alert" }"""), """
				{ "text": "Done by {token}" }""");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method, request));

		assertThat(converted.node(ALIAS)).containsEntry("method", "GET").containsEntry("url", "{url}/tickets");
		assertThat(converted.requestOf(ALIAS)).isEqualTo(WorkflowRequests.fieldsOf("""
				{ "query": { "state": "open", "limit": "50" },
				  "header": { "Accept": "application/json", "Authorization": "Basic {token}", "X-Retry": 3 },
				  "body": { "title": "New", "team": "{team}", "count": 5, "share": 1.5, "open": true, "note": null,
				            "tags": [ "a", { "id": 7, "more": [] } ] } }
				"""));
		assertThat(converted.node("notify_1")).containsEntry("url", "https://api.example.com/messages");
		assertThat(converted.requestOf("notify_1")).isEqualTo(WorkflowRequests.fieldsOf("""
				{ "query": { "channel": "ops" }, "header": { "X-Kind": "alert" },
				  "body": { "text": "Done by {token}" } }
				"""));
		assertThat(converted.stopScripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("queries")
	void convertMovesTheDecodedQueryOfTheUrlIntoTheQueryOfTheRequestWhenTheUrlHasOne(String rule, String oldQuery,
			String query) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(withEndpoint(method("0", "tickets.read"), "{url}/tickets?" + oldQuery)));

		assertThat(converted.node(ALIAS)).containsEntry("url", "{url}/tickets");
		assertThat(converted.requestOf(ALIAS)).containsEntry("query", WorkflowRequests.fieldsOf(query));
		assertThat(converted.stopScripts()).isEmpty();
	}

	static Stream<Arguments> queries() {
		return Stream.of(
				arguments("a name that occurs 2 times", "tag=b&state=open&tag=a",
						"{ \"tag\": [ \"b\", \"a\" ], \"state\": \"open\" }"),
				arguments("a name that is equal only after the decoding", "tag=a&t%61g=b&tag=c",
						"{ \"tag\": [ \"a\", \"b\", \"c\" ] }"),
				arguments("an encoded name and an encoded value", "filter%2Ename=web%20server",
						"{ \"filter.name\": \"web server\" }"),
				arguments("an encoded separator", "q=a%26b%3Dc", "{ \"q\": \"a&b=c\" }"),
				arguments("a plus sign", "q=a+b", "{ \"q\": \"a+b\" }"),
				arguments("an incorrect sequence", "q=100%25%ZZ", "{ \"q\": \"100%25%ZZ\" }"),
				arguments("a parameter without a value", "verbose", "{ \"verbose\": \"\" }"),
				arguments("a colon", "at=12:30", "{ \"at\": \"12:30\" }"),
				arguments("a placeholder", "key={apiKey}", "{ \"key\": \"{apiKey}\" }"),
				arguments("an encoded brace that starts no placeholder", "note=a%7Bb", "{ \"note\": \"a{b\" }"),
				arguments("an encoded start of a reference", "note=%7B%23draft%7D", "{ \"note\": \"{##draft}\" }"));
	}

	/// The old engine sends the braces as a text. As a placeholder, they would send a value of the connector.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "%7Btoken%7D", "see%20%7btoken%7d", "%7Btoken}", "%5C{a}%7Btoken%7D" })
	void convertGivesAStopScriptInPlaceOfTheParameterWhenAnEncodedBraceStartsAPlaceholder(String value) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(withEndpoint(method("0", "tickets.read"), "{url}/tickets?state=open&note=" + value)));

		assertThat(converted.stopScripts()).containsOnlyKeys(REQUEST + "/query/note");
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, REQUEST + "/query/note", "stop-script"));
		assertThat(ConvertedTemplate.objectOf(converted.requestOf(ALIAS).get("query"))).containsEntry("state", "open");
		assertThat(converted.eachText()).doesNotContain("token");
	}

	/// The old engine fills a name of a query too, but a name in a workflow is sent as it is.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{%#FFCFB5.(response).body.$.next%}=5", "#FFCFB5.(response).body.$.next", "${next}=5",
			"{{global.filter.name}}=5", "{token}=5" })
	void convertPutsAStopScriptBeforeTheNodeAndRemovesTheParameterWhenItsNameHasAReferenceOrAPlaceholder(
			String parameter) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(withEndpoint(method("0", "tickets.read"), "{url}/tickets?" + parameter + "&state=open")));

		assertThat(converted.order()).extracting(ConvertedTemplate::aliasOf).containsExactly("script_1", ALIAS);
		assertThat(converted.requestOf(ALIAS)).containsEntry("query", Map.of("state", "open"));
		assertThat(converted.warningTuples())
			.containsExactly(tuple("script_1", "/draft/nodes/script_1", "stop-script"));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			@{cursor}   | @{cursor}
			@{cursor}=5 | @{cursor}
			p@{page}=5  | p@{page}
			""")
	void convertRemovesTheParameterWithAWarningWhenItsNameHasAPagingValue(String parameter, String name) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(withEndpoint(method("0", "tickets.read"), "{url}/tickets?" + parameter + "&state=open")));

		assertThat(converted.requestOf(ALIAS)).containsEntry("query", Map.of("state", "open"));
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, REQUEST + "/query/" + name, "part-removed"));
		assertThat(converted.stopScripts()).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{url}/tickets/id:4711                              | {url}/tickets/id\\:4711
			{url}/teams:1/tickets:2?at=12:30                   | {url}/teams\\:1/tickets\\:2
			https://api.example.com:8443/v1/tickets:search     | https://api.example.com:8443/v1/tickets\\:search
			{url}/notes/{#draft}                               | {url}/notes/{##draft}
			""")
	void convertEscapesTheTextsOfThePathWhenTheyHaveAMeaningInAWorkflow(String endpoint, String url) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(withEndpoint(method("0", "tickets.read"), endpoint)));

		assertThat(converted.node(ALIAS)).containsEntry("url", url);
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// A run replaces no reference in a name, so an escape would change the name.
	@Test
	void convertEscapesTheStartOfAReferenceOnlyInTheValuesWhenTheHeaderAndTheBodyHaveOne() {
		ObjectNode method = withFields(withHeader(method("0", "tickets.read"), """
				{ "X-Note": "{#draft} or {#final}" }"""), """
				{ "{#draft}": "a", "params": { "texts": [ "see {#draft}" ] }, "time": "12:30" }""");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.requestOf(ALIAS))
			.containsEntry("header", WorkflowRequests.fieldsOf("{ \"X-Note\": \"{##draft} or {##final}\" }"))
			.containsEntry("body", WorkflowRequests.fieldsOf("""
					{ "{#draft}": "a", "params": { "texts": [ "see {##draft}" ] }, "time": "12:30" }"""));
		assertThat(converted.stopScripts()).isEmpty();
	}

	@Test
	void convertRemovesTheParameterTheHeaderAndTheFieldWithAWarningWhenTheyHaveAPagingValue() {
		ObjectNode method = withFields(withHeader(
				withEndpoint(method("0", "tickets.read"),
						"{url}/tickets?offset=@{offset}&state=open&limit=@{limit}"),
				"""
						{ "Accept": "application/json", "X-Cursor": "@{cursor}", "Range": "items=@{offset}-" }"""), """
				{ "title": "New", "page": "@{page}", "params": { "start": "@{offset}", "sort": "id" } }""");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.requestOf(ALIAS)).isEqualTo(WorkflowRequests.fieldsOf("""
				{ "query": { "state": "open" }, "header": { "Accept": "application/json" },
				  "body": { "title": "New", "params": { "sort": "id" } } }
				"""));
		assertThat(converted.warningTuples()).containsExactlyInAnyOrder(
				tuple(ALIAS, REQUEST + "/query/offset", "part-removed"),
				tuple(ALIAS, REQUEST + "/query/limit", "part-removed"),
				tuple(ALIAS, REQUEST + "/header/X-Cursor", "part-removed"),
				tuple(ALIAS, REQUEST + "/header/Range", "part-removed"),
				tuple(ALIAS, REQUEST + "/body/page", "part-removed"),
				tuple(ALIAS, REQUEST + "/body/params/start", "part-removed"));
		assertThat(converted.warnings()).extracting(CheckResponse.Entry::message)
			.allSatisfy(message -> assertThat(message).isNotBlank().doesNotContain("@{"));
		assertThat(converted.stopScripts()).isEmpty();
	}

	@Test
	void convertRemovesTheFullParameterWith1WarningWhen1OfItsValuesIsAPagingValue() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(
				withEndpoint(method("0", "tickets.read"), "{url}/tickets?tag=a&tag=@{page}&state=open")));

		assertThat(converted.requestOf(ALIAS)).containsEntry("query", Map.of("state", "open"));
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, REQUEST + "/query/tag", "part-removed"));
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// An element of a list is no field: a list without 1 of its elements has another meaning.
	@Test
	void convertRemovesTheFieldOfTheListOrTheFieldInTheListWhenAListHasAPagingValue() {
		ObjectNode method = withFields(method("0", "tickets.read"), """
				{ "title": "New", "ids": [ 5, "@{offset}" ], "items": [ { "start": "@{offset}", "count": 5 } ] }""");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.requestOf(ALIAS)).containsEntry("body",
				WorkflowRequests.fieldsOf("{ \"title\": \"New\", \"items\": [ { \"count\": 5 } ] }"));
		assertThat(converted.warningTuples()).containsExactlyInAnyOrder(
				tuple(ALIAS, REQUEST + "/body/ids", "part-removed"),
				tuple(ALIAS, REQUEST + "/body/items/0/start", "part-removed"));
		assertThat(converted.stopScripts()).isEmpty();
	}

	@Test
	void convertGivesTheScriptAndNoPartRemovedWhenTheTargetOfAFieldBindingHasAPagingValue() {
		ObjectNode method = withFields(method("1", "tickets.read").put("color", "#9EC798"),
				"{ \"limit\": 50, \"page\": \"@{page}\" }");
		ObjectNode file = withSteps(method("0", "tickets.make").put("color", "#FFCFB5"), method);

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(file,
				fieldBinding("#9EC798", "body.$.page", "RESULT_VAR = VAR_0.trim();")), EACH_CODE_CORRECT);

		assertThat(converted.scripts()).containsOnlyKeys(REQUEST + "/body/page");
		assertThat(converted.scripts().get(REQUEST + "/body/page")).containsEntry("code",
				"var RESULT_VAR = null;\nRESULT_VAR = VAR_0.trim();\nreturn RESULT_VAR;");
		assertThat(converted.warnings()).isEmpty();
		assertThat(ConvertedTemplate.objectOf(converted.requestOf(ALIAS).get("body"))).containsEntry("limit", 50);
	}

	@Test
	void convertGivesAStopScriptAndNoPartRemovedWhenAListHasAPagingValueAndTheTargetOfAFieldBinding() {
		ObjectNode method = withFields(method("1", "tickets.read").put("color", "#9EC798"),
				"{ \"limit\": 50, \"ids\": [ 5, \"@{page}\" ] }");
		ObjectNode file = withSteps(method("0", "tickets.make").put("color", "#FFCFB5"), method);

		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(file, fieldBinding("#9EC798", "body.$.ids[0]", "RESULT_VAR = VAR_0.trim();")));

		assertThat(converted.stopScripts()).containsOnlyKeys(REQUEST + "/body/ids");
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, REQUEST + "/body/ids", "stop-script"));
		assertThat(ConvertedTemplate.objectOf(converted.requestOf(ALIAS).get("body"))).containsEntry("limit", 50);
	}

	/// A save refuses a node without an HTTP method, so the stop script takes the place of this node.
	@Test
	void convertGivesTheWarningOfTheStopScriptWhenTheReplacedNodeHadMoreThan100RemovedParts() {
		ObjectNode method = withFields(method("1", "tickets.read"), pagingFields(120));
		((ObjectNode) method.get("request")).putNull("method");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method("0", "tickets.make"), method));

		assertThat(converted.warningTuples())
			.containsExactly(tuple("script_1", "/draft/nodes/script_1", "stop-script"));
	}

	@Test
	void convertWarnsOf100RemovedPartsAndADraftNamesItsOpenPlaceWhenTheFileHasMoreThan100RemovedParts() {
		ObjectNode method = withFields(method("1", "tickets.make"), "{ \"title\": \"#00AA11.(response).body.$.title\" }");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(withFields(method("0", "tickets.read"), pagingFields(120)), method));

		assertThat(converted.removedParts()).extracting(CheckResponse.Entry::code)
			.as("the warnings of the converter")
			.hasSize(100)
			.containsOnly("part-removed");
		assertThat(converted.openPlaces()).extracting(CheckResponse.Entry::path)
			.as("the open places of the draft")
			.containsExactly("/draft/nodes/tickets_make_1/request/body/title");
	}

	/// The path of each of these fields has 450 names: kept for each field, the paths would fill the memory.
	@Test
	void convertGives100WarningsWhenVeryManyFieldsFarBelowTheBodyHaveAPagingValue() {
		String marker = "\"" + MARKER + "\"";
		String file = withSteps(withFields(method("0", "tickets.read"), "{ \"a\": " + marker + " }")).toString()
			.replace(marker, "{\"a\":".repeat(450) + pagingFields(400_000) + "}".repeat(450));

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.removedParts()).hasSize(100);
	}

	/// No rule removes a part of the path, and without it the request goes to another URL.
	@Test
	void convertGivesAStopScriptInPlaceOfTheUrlWhenItsPathHasAPagingValue() {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(withEndpoint(method("0", "tickets.read"), "{url}/tickets/pages/@{page}?state=open")));

		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/tickets_read_1/url");
		assertThat(converted.requestOf(ALIAS)).containsEntry("query", WorkflowRequests.fieldsOf("{ \"state\": \"open\" }"));
	}

	@Test
	void convertKeepsTheEmptyBodyWhenTheOldBodyHasNoFieldInItsFields() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(withFields(method("0", "tickets.read"), "{}")));

		assertThat(converted.requestOf(ALIAS)).containsEntry("body", Map.of());
		assertThat(converted.warnings()).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "{ \"type\": \"object\", \"format\": \"json\", \"data\": \"raw\", \"fields\": null }",
			"{ \"type\": \"object\", \"format\": \"json\", \"data\": \"raw\" }",
			"{ \"type\": null, \"format\": null, \"data\": null, \"fields\": null }" })
	void convertGivesNoBodyAndNoWarningWhenTheOldRequestHasNoBodyOrNoFields(String body) {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(withBody("{ \"Accept\": \"a/b\" }", body)));

		assertThat(converted.requestOf(ALIAS)).doesNotContainKey("body")
			.containsEntry("header", Map.of("Accept", "a/b"));
		assertThat(converted.warnings()).isEmpty();
		assertThat(converted.stopScripts()).isEmpty();
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			json                  | { "Accept": "a/b" }
			json                  | { "Content-Type": "" }
			json                  | { "Content-Type": "application/json; charset=utf-8" }
			json                  | { "content-type": "application/vnd.desk+json" }
			x-www-form-urlencoded | { "Content-Type": "application/x-www-form-urlencoded" }
			x-www-form-urlencoded | { "content-type": "application/x-www-form-urlencoded; charset=utf-8" }
			""")
	void convertKeepsTheHeaderAndTheBodyWhenTheHeaderAndTheFormatGiveTheSameFormat(String format, String header) {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(withBody(header, """
				{ "type": "object", "format": "%s", "data": "raw", "fields": { "title": "New", "count": 5 } }
				""".formatted(format))));

		assertThat(converted.requestOf(ALIAS)).containsEntry("header", WorkflowRequests.fieldsOf(header))
			.containsEntry("body", Map.of("title", "New", "count", 5));
		assertThat(converted.stopScripts()).isEmpty();
		assertThat(converted.warnings()).isEmpty();
	}

	@Test
	void convertKeepsTheFieldsWhenTheDataOfTheBodyIsGraphql() {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(withBody("{ \"Accept\": \"a/b\" }", """
				{ "type": "object", "format": "json", "data": "graphql",
				  "fields": { "query": "query { tickets { id } }", "variables": { "limit": 5 } } }""")));

		assertThat(converted.requestOf(ALIAS)).containsEntry("body", WorkflowRequests.fieldsOf("""
				{ "query": "query { tickets { id } }", "variables": { "limit": 5 } }"""));
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// The old engine can send each of these bodies in a format that the engine does not use here.
	@ParameterizedTest(name = "{0}: {1}, {2}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			``                                | "type": "object", "format": "x-www-form-urlencoded" | { "a": "Marker4711" }
			application/json                  | "type": "object", "format": "x-www-form-urlencoded" | { "a": "Marker4711" }
			application/x-www-form-urlencoded | "type": "object", "format": "json"                  | { "a": "Marker4711" }
			application/xml                   | "type": "object", "format": "json"                  | { "a": "Marker4711" }
			``                                | "type": "object", "format": "text"                  | { "a": "Marker4711" }
			``                                | "type": "object", "format": null                    | { "a": "Marker4711" }
			``                                | "type": "object"                                    | { "a": "Marker4711" }
			``                                | "type": "array", "format": "json"                   | { "a": "Marker4711" }
			``                                | "type": "object", "format": "json"                  | [ "Marker4711" ]
			``                                | "type": "object", "format": "json"                  | "Marker4711"
			""")
	void convertGives1StopScriptWithoutTheOldTextInPlaceOfTheBodyWhenTheBodyHasAFormWithoutARule(String contentType,
			String attributes, String fields) {
		String header = contentType.isEmpty() ? "{ \"Accept\": \"a/b\" }"
				: "{ \"Content-Type\": \"" + contentType + "\" }";

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(withBody(header, "{ " + attributes + ", \"fields\": " + fields + " }")));

		assertThat(converted.stopScripts()).containsOnlyKeys(REQUEST + "/body");
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, REQUEST + "/body", "stop-script"));
		assertThat(converted.requestOf(ALIAS)).containsEntry("header", WorkflowRequests.fieldsOf(header));
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	@Test
	void convertGivesAStopScriptWithoutTheOldTextInPlaceOfTheBodyWhenItsFormatIsXml() {
		ObjectNode method = withFields(withHeader(method("0", "tickets.read"), """
				{ "Accept": "application/xml" }"""), "{ \"ticket\": { \"title\": \"" + MARKER + "\" } }");
		((ObjectNode) method.at("/request/body")).put("format", "xml");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.stopScripts()).containsOnlyKeys(REQUEST + "/body");
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, REQUEST + "/body", "stop-script"));
		assertThat(converted.eachText()).doesNotContain(MARKER);
		assertThat(converted.requestOf(ALIAS))
			.containsEntry("header", WorkflowRequests.fieldsOf("{ \"Accept\": \"application/xml\" }"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "#00AA11.(response).body.$.id", "{%#00AA11.(request).body.$.title%}",
			"#00AA11.(response).body.$.amp:ap", "#FFCFB5.(response).body.$.result[i].id",
			"#FFCFB5.(response).fail.message" })
	void convertGivesAStopScriptWithTheReferenceAsACommentWhenTheFullValueIsAReferenceWithoutARule(String reference) {
		ObjectNode method = withFields(method("1", "tickets.read"),
				"{ \"title\": \"" + reference + "\", \"count\": 5, \"id\": \"#FFCFB5.(response).body.$.id\" }");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "tickets.make").put("color", "#FFCFB5"), method));

		assertThat(converted.stopScripts()).containsOnlyKeys(TITLE);
		assertThat(converted.stopScripts().get(TITLE)).contains("// " + reference);
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, TITLE, "stop-script"));
		assertThat(converted.fieldsOfTheBody(ALIAS)).containsEntry("count", 5)
			.containsEntry("id", "{#tickets_make_1.rs.body.$.id}");
	}

	/// The text around a reference can be a credential.
	@Test
	void convertGivesAStopScriptWithoutTheOtherTextWhenAValueHasAnUnknownColorAndAText() {
		ObjectNode method = withFields(method("1", "tickets.read"), "{ \"title\": \"" + MARKER
				+ " {%#00AA11.(response).body.$.id%}\", \"id\": \"#FFCFB5.(response).body.$.id\" }");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "tickets.make").put("color", "#FFCFB5"), method));

		assertThat(converted.stopScripts()).containsOnlyKeys(TITLE);
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	@Test
	void convertGivesAStopScriptWithoutTheOtherTextWhenATextFollowsTheMarkOfAPart() {
		ObjectNode method = withFields(method("1", "tickets.read"),
				"{ \"title\": \"#FFCFB5.(response).body.$.names[0]~" + MARKER + "\" }");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "tickets.make").put("color", "#FFCFB5"), method));

		assertThat(converted.stopScripts()).containsOnlyKeys(TITLE);
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	private static String pagingFields(int count) {
		return IntStream.range(0, count)
			.mapToObj(i -> "\"f" + i + "\":\"@{}\"")
			.collect(Collectors.joining(",", "{", "}"));
	}

	private static ObjectNode withBody(String header, String body) {
		ObjectNode method = withHeader(method("0", "tickets.read"), header);
		((ObjectNode) method.get("request")).set("body", JSON.readTree(body));
		return method;
	}

}
