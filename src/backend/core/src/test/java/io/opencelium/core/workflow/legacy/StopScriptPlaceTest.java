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
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.workflow.shared.CheckResponse;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.cmdbMethod;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBinding;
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

	/// A later read of the draft must give the same open place, so it comes from the draft and not from the converter.
	@Test
	void theDraftNamesTheOpenPlaceAndTheConverterOnlyTheRemovedPartWhenANodeHasBoth() {
		ObjectNode method = withFields(withEndpoint(method("0", "tickets.read"), "{url}/tickets?offset=@{offset}"),
				"{ \"title\": \"New\", \"id\": \"" + REFERENCE + "\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.removedParts()).extracting(CheckResponse.Entry::path, CheckResponse.Entry::code)
			.as("the warnings of the converter")
			.containsExactly(tuple(NODE + "/request/query/offset", "part-removed"));
		assertThat(converted.openPlaces()).extracting(CheckResponse.Entry::alias, CheckResponse.Entry::path)
			.as("the open places of the draft")
			.containsExactly(tuple(ALIAS, BODY + "/id"));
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

	/// The script of the binding is no copy. `script` stands for the converted script in the expected body.
	@ParameterizedTest(name = "{0}")
	@MethodSource("targetsOfAFieldBinding")
	void convertPutsTheConvertedScriptInPlaceOfOnlyTheTargetWhenAFieldBindingHasAScript(String target, String fields,
			String field, String pointer, String body) {
		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(withATarget(fields),
				fieldBinding(TARGET, field, "RESULT_VAR = VAR_0.trim();")), EACH_CODE_CORRECT);

		assertThat(converted.scripts()).isEqualTo(Map.of(BODY + pointer,
				Map.of("inputs", Map.of("VAR_0", "{#tickets_make_1.rs.body.$.result[0].id}"), "code",
						"var RESULT_VAR = null;\nRESULT_VAR = VAR_0.trim();\nreturn RESULT_VAR;")));
		assertThat(converted.warnings()).isEmpty();
		assertThat(withAWordForEachScript(converted.requestOf(ALIAS).get("body")))
			.isEqualTo(WorkflowRequests.fieldsOf(body));
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	static Stream<Arguments> targetsOfAFieldBinding() {
		String ids = "{ \"limit\": 50, \"ids\": \"#FFCFB5.(response).body.$." + MARKER + "[*].id\" }";
		String withAScriptAsTheIds = "{ \"limit\": 50, \"ids\": \"script\" }";
		return Stream.of(
				arguments("a field with a typed value", "{ \"limit\": 50, \"title\": \"" + MARKER + "\" }", "body.$.title",
						"/title", "{ \"limit\": 50, \"title\": \"script\" }"),
				arguments("a field with null", "{ \"limit\": 50, \"title\": null }", "body.$.title", "/title",
						"{ \"limit\": 50, \"title\": \"script\" }"),
				arguments("a field of an object",
						"{ \"title\": \"a\", \"params\": { \"title\": \"" + MARKER + "\", \"sort\": \"id\" } }",
						"body.$.params.title", "/params/title",
						"{ \"title\": \"a\", \"params\": { \"title\": \"script\", \"sort\": \"id\" } }"),
				arguments("a name in quotes", "{ \"limit\": 50, \"@scope.name\": \"" + MARKER + "\" }",
						"body.$.['@scope.name']", "/@scope.name", "{ \"limit\": 50, \"@scope.name\": \"script\" }"),
				arguments("a name with a colon", "{ \"Name\": \"a\", \"ns:Name\": \"" + MARKER + "\" }", "body.$.ns:Name",
						"/ns:Name", "{ \"Name\": \"a\", \"ns:Name\": \"script\" }"),
				arguments("a field of an element of a list",
						"{ \"items\": [ { \"id\": \"" + MARKER + "\", \"count\": 5 }, { \"id\": \"b\" } ] }",
						"body.$.items[0].id", "/items/0/id",
						"{ \"items\": [ { \"id\": \"script\", \"count\": 5 }, { \"id\": \"b\" } ] }"),
				arguments("a list with [] that the body shows as a text", ids, "body.$.ids[]", "/ids",
						withAScriptAsTheIds),
				arguments("a list with [*] that the body shows as a text", ids, "body.$.ids[*]", "/ids",
						withAScriptAsTheIds));
	}

	/// A stop script at the key has the same error, so the stop script goes 1 level up.
	@Test
	void convertPuts1StopScriptInPlaceOfTheValueAroundTheKeyWhenASaveRefusesTheKeyOfAConvertedScript() {
		ConvertedTemplate converted = ConvertedTemplate.of(
				withFieldBindings(withATarget("{ \"title\": \"New\", \"params\": { \"sort\": \"id\", \"$oc_note\": 5 } }"),
						fieldBinding(TARGET, "body.$.params.$oc_note", "RESULT_VAR = VAR_0.trim();")),
				EACH_CODE_CORRECT);

		assertThat(converted.stopScripts()).containsOnlyKeys(BODY + "/params");
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, BODY + "/params", STOP_SCRIPT));
		assertThat(ConvertedTemplate.objectOf(converted.requestOf(ALIAS).get("body"))).containsEntry("title", "New");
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

	private static Object withAWordForEachScript(Object value) {
		return switch (value) {
			case Map<?, ?> script when script.containsKey("$oc_script") -> "script";
			case Map<?, ?> object -> {
				Map<Object, Object> copy = new LinkedHashMap<>();
				object.forEach((key, child) -> copy.put(key, withAWordForEachScript(child)));
				yield copy;
			}
			case List<?> list -> list.stream().map(StopScriptPlaceTest::withAWordForEachScript).toList();
			case null, default -> value;
		};
	}

}
