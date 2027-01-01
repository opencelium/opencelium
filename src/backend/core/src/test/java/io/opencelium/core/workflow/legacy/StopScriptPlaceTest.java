package io.opencelium.core.workflow.legacy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.cmdbMethod;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBinding;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withEndpoint;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFieldBindings;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withHeader;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class StopScriptPlaceTest {

	private static final String ALIAS = "tickets_read_1";

	private static final String NODE = "/draft/nodes/" + ALIAS;

	private static final String BODY = NODE + "/request/body";

	private static final String STOP_SCRIPT = "stop-script";

	private static final String MARKER = "Marker4711";

	/// The color of the method of a field binding.
	private static final String TARGET = "#9EC798";

	/// No method of a file of this test has this color.
	private static final String REFERENCE = "#00AA11.(response).body.$.id";

	/// More digits than the database keeps.
	private static final String NUMBER_OF_35_DIGITS = "12345678901234567890123456789012345";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@ParameterizedTest(name = "{0}")
	@MethodSource("placesForAScript")
	void convertPutsTheStopScriptInPlaceOfOnlyThisValueWhenTheFieldAcceptsAScript(String place, String endpoint,
			String header, String fields, String pointer) {
		ObjectNode method = withFields(withHeader(withEndpoint(method("0", "tickets.read"), endpoint), header), fields);

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.stopScripts()).containsOnlyKeys(pointer);
		assertThat(converted.order()).extracting(ConvertedTemplate::aliasOf).containsExactly(ALIAS);
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, pointer, STOP_SCRIPT));
		Map<String, Object> request = converted.requestOf(ALIAS);
		assertThat(ConvertedTemplate.objectOf(request.get("query"))).containsEntry("state", "open");
		assertThat(ConvertedTemplate.objectOf(request.get("header"))).containsEntry("X-Kind", "a");
		assertThat(ConvertedTemplate.objectOf(request.get("body"))).containsEntry("title", "New");
	}

	static Stream<Arguments> placesForAScript() {
		String endpoint = "{url}/tickets?state=open";
		String header = "{ \"X-Kind\": \"a\" }";
		String fields = "{ \"title\": \"New\" }";
		return Stream.of(
				arguments("a URL with a reference", "{url}/tickets/{%" + REFERENCE + "%}?state=open", header, fields,
						NODE + "/url"),
				arguments("a URL without an address", "/tickets?state=open", header, fields, NODE + "/url"),
				arguments("a parameter of the query", "{url}/tickets?state=open&id=" + REFERENCE, header, fields,
						NODE + "/request/query/id"),
				arguments("a header with a reference", endpoint, "{ \"X-Kind\": \"a\", \"X-Id\": \"" + REFERENCE + "\" }",
						fields, NODE + "/request/header/X-Id"),
				arguments("a header with a number", endpoint,
						"{ \"X-Kind\": \"a\", \"X-Id\": " + NUMBER_OF_35_DIGITS + " }", fields,
						NODE + "/request/header/X-Id"),
				arguments("a field of the body", endpoint, header, "{ \"title\": \"New\", \"id\": " + NUMBER_OF_35_DIGITS
						+ " }", NODE + "/request/body/id"),
				arguments("an element of a list in the body", endpoint, header,
						"{ \"title\": \"New\", \"params\": { \"ids\": [ 5, " + NUMBER_OF_35_DIGITS + " ] } }",
						NODE + "/request/body/params/ids/1"));
	}

	/// The IF shows that the script stands in the list of the node and not before the full block.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			Authorization       | Basic abc
			Proxy-Authorization | Basic abc
			Cookie              | session=abc
			Authorization       | #00AA11.(response).body.$.token
			""")
	void convertPutsTheStopScriptDirectlyBeforeTheNodeAndRemovesTheHeaderWhenTheHeaderAcceptsNoScript(String header,
			String value) {
		ObjectNode method = withHeader(method("0_1", "tickets.read"),
				"{ \"X-Kind\": \"a\", \"" + header + "\": \"" + value + "\" }");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(condition("0"), method("0_0", "tickets.make"), method, method("0_2", "tickets.close")));

		assertThat(converted.order()).as("the order").hasSize(1);
		assertThat((List<?>) ConvertedTemplate.objectOf(converted.order().getFirst()).get("then"))
			.extracting(ConvertedTemplate::aliasOf)
			.containsExactly("tickets_make_1", "script_1", ALIAS, "tickets_close_1");
		assertThat(converted.requestOf(ALIAS)).containsEntry("header", Map.of("X-Kind", "a"));
		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/if_1/condition", "/draft/nodes/script_1");
		assertThat(converted.warningTuples()).containsExactlyInAnyOrder(
				tuple("if_1", "/draft/nodes/if_1/condition", STOP_SCRIPT),
				tuple("script_1", "/draft/nodes/script_1", STOP_SCRIPT));
	}

	/// A save refuses a node without an HTTP method, also after a script before it. The connector of the node then has
	/// no other node, and a template file with such a place is incorrect.
	@Test
	void convertPutsTheStopScriptInPlaceOfTheNodeWhenItsRequestHasNoHttpMethod() {
		ObjectNode withoutAnHttpMethod = cmdbMethod("1", "objects.make");
		((ObjectNode) withoutAnHttpMethod.get("request")).putNull("method");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "tickets.read"), withoutAnHttpMethod, method("2", "tickets.close")));

		assertThat(converted.aliasesOf("operation")).containsExactlyInAnyOrder(ALIAS, "tickets_close_1");
		List<String> aliases = converted.order().stream().map(ConvertedTemplate::aliasOf).toList();
		assertThat(aliases).startsWith(ALIAS).endsWith("tickets_close_1");
		assertThat(aliases.subList(1, aliases.size() - 1)).as("the nodes in place of the method").isNotEmpty()
			.allSatisfy(alias -> assertThat(converted.stopScripts()).containsKey("/draft/nodes/" + alias));
		assertThat(converted.connectors()).isEqualTo(Map.of("connector_1", Map.of("invoker", "Service Desk")));
	}

	/// The script of the binding is no copy. `stop` stands for the stop script in the expected body.
	@ParameterizedTest(name = "{0}")
	@MethodSource("targetsOfAFieldBinding")
	void convertPutsTheStopScriptWithTheOldScriptInPlaceOfOnlyTheTargetWhenAFieldBindingHasAScript(String target,
			String fields, String field, String pointer, String body) {
		String script = "RESULT_VAR = VAR_0.trim();";

		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(withATarget(fields), fieldBinding(TARGET, field, script)));

		assertThat(converted.stopScripts()).containsOnlyKeys(BODY + pointer);
		assertThat(converted.stopScripts().get(BODY + pointer)).contains("// " + script);
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, BODY + pointer, STOP_SCRIPT));
		assertThat(withStopForAScript(converted.requestOf(ALIAS).get("body"))).isEqualTo(WorkflowRequests.fieldsOf(body));
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	static Stream<Arguments> targetsOfAFieldBinding() {
		String ids = "{ \"limit\": 50, \"ids\": \"#FFCFB5.(response).body.$." + MARKER + "[*].id\" }";
		String withoutIds = "{ \"limit\": 50, \"ids\": \"stop\" }";
		return Stream.of(
				arguments("a field with a typed value", "{ \"limit\": 50, \"title\": \"" + MARKER + "\" }", "body.$.title",
						"/title", "{ \"limit\": 50, \"title\": \"stop\" }"),
				arguments("a field with null", "{ \"limit\": 50, \"title\": null }", "body.$.title", "/title",
						"{ \"limit\": 50, \"title\": \"stop\" }"),
				arguments("a field of an object",
						"{ \"title\": \"a\", \"params\": { \"title\": \"" + MARKER + "\", \"sort\": \"id\" } }",
						"body.$.params.title", "/params/title",
						"{ \"title\": \"a\", \"params\": { \"title\": \"stop\", \"sort\": \"id\" } }"),
				arguments("a name in quotes", "{ \"limit\": 50, \"@scope.name\": \"" + MARKER + "\" }",
						"body.$.['@scope.name']", "/@scope.name", "{ \"limit\": 50, \"@scope.name\": \"stop\" }"),
				arguments("a name with a colon", "{ \"Name\": \"a\", \"ns:Name\": \"" + MARKER + "\" }", "body.$.ns:Name",
						"/ns:Name", "{ \"Name\": \"a\", \"ns:Name\": \"stop\" }"),
				arguments("a field of an element of a list",
						"{ \"items\": [ { \"id\": \"" + MARKER + "\", \"count\": 5 }, { \"id\": \"b\" } ] }",
						"body.$.items[0].id", "/items/0/id",
						"{ \"items\": [ { \"id\": \"stop\", \"count\": 5 }, { \"id\": \"b\" } ] }"),
				arguments("a field of each element of a list",
						"{ \"limit\": 50, \"items\": [ { \"id\": \"" + MARKER + "\", \"count\": 5 } ] }",
						"body.$.items[].id", "/items", "{ \"limit\": 50, \"items\": \"stop\" }"),
				arguments("a list with [] that the body shows as a text", ids, "body.$.ids[]", "/ids", withoutIds),
				arguments("a list with [*] that the body shows as a text", ids, "body.$.ids[*]", "/ids", withoutIds));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"expertCode\": \"RESULT_VAR = VAR_0;\", \"language\": \"js\" }",
			"{ \"expertCode\": null, \"expertVar\": null }", "null" })
	void convertPutsTheStopScriptInPlaceOfTheTargetWhenAFieldBindingOnlyCopiesAValue(String enhancement) {
		ObjectNode binding = fieldBinding(TARGET, "body.$.title");
		binding.set("enhancement", JSON.readTree(enhancement));

		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(withATarget("{ \"title\": \"New\", \"limit\": 50 }"), binding));

		assertThat(converted.stopScripts()).containsOnlyKeys(BODY + "/title");
		assertThat(ConvertedTemplate.objectOf(converted.requestOf(ALIAS).get("body"))).containsEntry("limit", 50);
	}

	@Test
	void convertPutsOnly1StopScriptInPlaceOfTheTargetWhen2FieldBindingsHaveTheSameTarget() {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(withATarget("{ \"title\": \"New\", \"limit\": 50 }"),
					fieldBinding(TARGET, "body.$.title"),
					fieldBinding(TARGET, "body.$.title", "RESULT_VAR = VAR_0.trim();")));

		assertThat(converted.stopScripts()).containsOnlyKeys(BODY + "/title");
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, BODY + "/title", STOP_SCRIPT));
		assertThat(ConvertedTemplate.objectOf(converted.requestOf(ALIAS).get("body"))).containsEntry("limit", 50);
	}

	@Test
	void convertPutsOnly1StopScriptInPlaceOfTheFullBodyWhenTheTargetIsInAnXmlBody() {
		ObjectNode file = withATarget("{ \"ticket\": { \"title\": \"" + MARKER + "\" } }");
		((ObjectNode) file.at("/connection/fromConnector/methods/1/request/body")).put("format", "xml");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withFieldBindings(file, fieldBinding(TARGET, "body.$.ticket.title")));

		assertThat(converted.stopScripts()).containsOnlyKeys(BODY);
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, BODY, STOP_SCRIPT));
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	/// A body of the type `array` shows the fields of 1 element.
	@ParameterizedTest(name = "{0}, {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			array  | body.$.[*].title | { "title": "New" }
			array  | body.$.[i].title | { "title": "New" }
			array  | body.$.[].title  | { "title": "New" }
			array  | body.$.[0].title | { "title": "New" }
			object | body.$.[*].title | [ { "title": "New" } ]
			object | body.$.[0].title | [ { "title": "New" } ]
			""")
	void convertPutsOnly1StopScriptInPlaceOfTheFullBodyWhenTheTargetIsInAListAsTheBody(String type, String field,
			String fields) {
		ObjectNode file = withATarget(fields);
		((ObjectNode) file.at("/connection/fromConnector/methods/1/request/body")).put("type", type);

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(file, fieldBinding(TARGET, field)));

		assertThat(converted.stopScripts()).containsOnlyKeys(BODY);
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, BODY, STOP_SCRIPT));
	}

	private static ObjectNode withATarget(String fields) {
		return withSteps(method("0", "tickets.make").put("color", "#FFCFB5"),
				withFields(method("1", "tickets.read").put("color", TARGET), fields));
	}

	private static Object withStopForAScript(Object value) {
		return switch (value) {
			case Map<?, ?> script when script.containsKey("$oc_script") -> "stop";
			case Map<?, ?> object -> {
				Map<Object, Object> copy = new LinkedHashMap<>();
				object.forEach((key, child) -> copy.put(key, withStopForAScript(child)));
				yield copy;
			}
			case List<?> list -> list.stream().map(StopScriptPlaceTest::withStopForAScript).toList();
			case null, default -> value;
		};
	}

}
