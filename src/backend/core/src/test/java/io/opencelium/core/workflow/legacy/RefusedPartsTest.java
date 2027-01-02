package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.assertj.core.groups.Tuple;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeScriptEngine;
import io.opencelium.core.testsupport.fixture.StopScripts;
import io.opencelium.core.workflow.rules.TemplateFileRules;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.fieldBinding;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.httpRequest;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loop;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loopOverFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loopOverParts;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withEndpoint;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFieldBindings;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withFields;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withHeader;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withVariables;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withXmlResponse;
import static io.opencelium.core.workflow.legacy.ConvertedScript.bindingFrom;
import static io.opencelium.core.workflow.legacy.ConvertedScript.bindingWith;
import static io.opencelium.core.workflow.legacy.ConvertedTemplate.EACH_CODE_CORRECT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class RefusedPartsTest {

	private static final String MARKER = "Marker4711";

	private static final String ALIAS = "tickets_read_1";

	private static final String NODE = "/draft/nodes/" + ALIAS;

	private static final String BODY = NODE + "/request/body";

	private static final String STOP_SCRIPT = "stop-script";

	private static final String OBJECT = "{%#FFCFB5.(response).body.$.fields%}";

	private static final String TEXT = "{%#FFCFB5.(response).body.$.names%}";

	/// More digits than the database keeps.
	private static final String NUMBER_OF_35_DIGITS = "12345678901234567890123456789012345";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@AutoClose
	private static final QuickJsScriptEngine QUICK_JS = new QuickJsScriptEngine();

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("headersWithATypedCredential")
	void convertKeepsNoPartOfTheCredentialAndPutsAStopScriptBeforeTheNodeWhenAHeaderHasATypedOne(String header,
			String value) {
		ObjectNode method = withHeader(method("0", "tickets.read"),
				"{ \"X-Kind\": \"a\", \"" + header + "\": " + value + " }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.eachText()).doesNotContain(MARKER);
		assertThat(converted.order()).extracting(ConvertedTemplate::aliasOf).containsExactly("script_1", ALIAS);
		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/script_1");
		assertThat(converted.requestOf(ALIAS)).containsEntry("header", Map.of("X-Kind", "a"));
	}

	static Stream<Arguments> headersWithATypedCredential() {
		String typed = "\"Basic " + MARKER + "\"";
		return Stream.of(arguments("Authorization", typed), arguments("authorization", typed),
				arguments(" Authorization ", typed), arguments("Proxy-Authorization", typed),
				arguments("Cookie", "\"session=" + MARKER + "\""),
				arguments("Authorization", "[ \"{token}\", " + typed + " ]"),
				arguments("Authorization", "{ \"value\": " + typed + " }"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedParts")
	void convertGivesAnOpenPlaceWithItsCauseAndItsRepairWhenASaveRefusesAPart(String part, String cause,
			ObjectNode file, String alias, String path) {
		ConvertedTemplate converted = ConvertedTemplate.of(file, Optional.of(QUICK_JS));

		assertThat(converted.openPlacesInAResponse()).singleElement().satisfies(warning -> {
			assertThat(warning).isEqualTo(StopScripts.warning(alias, path, cause));
			assertThat(StopScripts.lastLineOf(converted.stopScripts().get(path))).isEqualTo(StopScripts.lastLine(cause));
		});
	}

	static Stream<Arguments> refusedParts() {
		return Stream.of(
				arguments("a typed credential in a header", "credential",
						withSteps(withHeader(method("0", "tickets.read"),
								"{ \"Authorization\": \"Basic " + MARKER + "\" }")),
						"script_1", "/draft/nodes/script_1"),
				arguments("a placeholder in the header Authorization of a request without a connector", "credential",
						withSteps(withHeader(httpRequest("0", "notify"), "{ \"Authorization\": \"{token}\" }")), "script_1",
						"/draft/nodes/script_1"),
				arguments("a password in the URL", "refused",
						withSteps(withEndpoint(method("0", "tickets.read"), "https://anna:" + MARKER + "@desk.example.com")),
						ALIAS, NODE + "/url"),
				arguments("a number with too many digits", "refused",
						withSteps(withFields(method("0", "tickets.read"), "{ \"id\": " + NUMBER_OF_35_DIGITS + " }")),
						ALIAS, BODY + "/id"),
				arguments("a key of an object", "refused",
						withSteps(withFields(method("0", "tickets.read"), "{ \"params\": { \"$oc_note\": 5 } }")), ALIAS,
						BODY + "/params"),
				arguments("the path of a reference", "refused",
						withSteps(method("0", "tickets.make").put("color", "#FFCFB5"),
								withFields(method("1", "tickets.read"),
										"{ \"id\": \"#FFCFB5.(response).body.$." + "a".repeat(495) + "\" }")),
						ALIAS, BODY + "/id"),
				arguments("the path of the list of a LOOP", "refused",
						withSteps(method("0", "tickets.make").put("color", "#FFCFB5"),
								loop("1").put("expression", "for #FFCFB5.(response).body.$." + "a".repeat(495))),
						"loop_1", "/draft/nodes/loop_1/items"),
				arguments("a condition with a number with too many digits", "refused",
						ConvertedCondition.fileWith("<count> = '" + NUMBER_OF_35_DIGITS + "'"), "if_1",
						"/draft/nodes/if_1/condition"),
				arguments("a condition with a pattern that RE2 does not know", "refused",
						ConvertedCondition.fileWith("<state> RegExp '(?=o)open'"), "if_1", "/draft/nodes/if_1/condition"),
				arguments("code with more than 50 inputs", "code",
						ConvertedScript.fileWith(bindingFrom(references(51), "RESULT_VAR = VAR_0 + 1;")), "objects_make_1",
						ConvertedScript.TITLE),
				arguments("code with more than 50,000 characters", "code",
						ConvertedScript.fileWith(bindingWith("RESULT_VAR = '" + "x".repeat(50_000) + "';")),
						"objects_make_1", ConvertedScript.TITLE),
				arguments("code with a syntax error", "code", ConvertedScript.fileWith(bindingWith("RESULT_VAR = ;")),
						"objects_make_1", ConvertedScript.TITLE));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("headersWithATypedCredential")
	void convertGivesTheCauseCredentialBeforeTheNodeWhenAHeaderHasATypedOne(String header, String value) {
		ObjectNode method = withHeader(method("0", "tickets.read"), "{ \"" + header + "\": " + value + " }");

		assertThat(ConvertedTemplate.of(withSteps(method)).causes())
			.isEqualTo(Map.of("/draft/nodes/script_1", "credential"));
	}

	/// The header is no typed credential, and it accepts no stop script.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			unknown-source | #00AA11.(response).body.$.token            |
			xml-response   | #E6A8D7.(response).body.$.token            | // #E6A8D7: users_read_1
			xml-response   | Bearer {%#E6A8D7.(response).body.$.token%} | // #E6A8D7: users_read_1
			""")
	void convertGivesTheCauseAndTheNodeOfTheReferenceWhenTheHeaderAuthorizationHasOnlyAReferenceWithoutARule(
			String cause, String old, @Nullable String nodeLine) {
		ObjectNode method = withHeader(method("1", "tickets.read"), "{ \"Authorization\": \"" + old + "\" }");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(withXmlResponse(method("0", "users.read").put("color", "#E6A8D7")), method));

		assertThat(converted.causes()).isEqualTo(Map.of("/draft/nodes/script_1", cause));
		assertThat(commentBefore(ALIAS, converted)).containsExactlyInAnyOrderElementsOf(Stream
			.of("// Missing in tickets_read_1: /request/header/Authorization", nodeLine)
			.filter(Objects::nonNull)
			.toList());
	}

	/// The name of the other header cannot stay, and 1 stop script before the node is for the 2 headers.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"Authorization\": \"Basic abc\", \"" + MARKER + "\": \"a\" }",
			"{ \"" + MARKER + "\": \"a\", \"Authorization\": \"Basic abc\" }" })
	void convertGivesTheCauseCredentialBeforeTheNodeWhenASaveAlsoRefusesAnotherHeader(String header) {
		String file = withSteps(withHeader(method("0", "tickets.read"), header)).toString()
			.replace(MARKER, "X\\u0000");

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.requestOf(ALIAS)).containsEntry("header", Map.of());
		assertThat(converted.causes()).isEqualTo(Map.of("/draft/nodes/script_1", "credential"));
	}

	/// A name of the query cannot hold a reference, so the stop script before the node is there before the first
	/// examination.
	@Test
	void convertGivesTheCauseCredentialBeforeTheNodeWhenANameOfTheQueryAlsoHasAReference() {
		ObjectNode method = withHeader(
				withEndpoint(method("1", "tickets.read"), "{url}/tickets?{%#FFCFB5.(response).body.$.id%}=5"),
				"{ \"Authorization\": \"Basic abc\" }");

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "tickets.make").put("color", "#FFCFB5"), method));

		assertThat(converted.causes()).isEqualTo(Map.of("/draft/nodes/script_1", "credential"));
		assertThat(commentBefore(ALIAS, converted)).containsExactlyInAnyOrder(
				"// Missing in tickets_read_1: /request/query/{%#FFCFB5.(response).body.$.id%}",
				"// Missing in tickets_read_1: /request/header/Authorization", "// #FFCFB5: tickets_make_1");
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			Authorization       | "Basic Marker4711"
			authorization       | "Basic Marker4711"
			Proxy-Authorization | "Basic Marker4711"
			Cookie              | "session=Marker4711"
			Authorization       | [ "{token}", "Basic Marker4711" ]
			Authorization       | [ "Basic Marker4711", "Bearer Marker4711" ]
			Authorization       | { "value": "Basic Marker4711" }
			""")
	void convertNamesTheMissingHeaderAndItsNodeButNotTheValueWhenAHeaderHasATypedCredential(String header,
			String value) {
		ObjectNode method = withHeader(method("0", "tickets.read"),
				"{ \"X-Kind\": \"a\", \"" + header + "\": " + value + " }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.stopScripts()).isEqualTo(Map.of("/draft/nodes/script_1",
				"// Missing in tickets_read_1: /request/header/" + header + "\n" + StopScripts.lastLine("credential")));
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	@Test
	void convertNamesInEachStopScriptTheNodeAfterItWhen2NodesHaveATypedCredential() {
		ObjectNode later = withHeader(method("1", "tickets.read"), "{ \"Cookie\": \"session=abc\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(
				withSteps(withHeader(method("0", "tickets.read"), "{ \"Authorization\": \"Basic abc\" }"), later));

		List<String> aliases = converted.order().stream().map(ConvertedTemplate::aliasOf).toList();
		assertThat(aliases).hasSize(4).element(1).isEqualTo("tickets_read_1");
		assertThat(aliases.getLast()).isEqualTo("tickets_read_2");
		assertThat(commentBefore("tickets_read_1", converted))
			.containsExactly("// Missing in tickets_read_1: /request/header/Authorization");
		assertThat(commentBefore("tickets_read_2", converted))
			.containsExactly("// Missing in tickets_read_2: /request/header/Cookie");
	}

	/// A save refuses the name with U+0000 only in the second examination, and then the stop script is there already.
	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = '|', textBlock = """
			Authorization | Cookie
			Cookie        | Authorization
			Authorization | X-Team\\u0000
			X-Team\\u0000 | Authorization
			""")
	void convertGives1LineForEachMissingHeaderInThe1StopScriptWhenANodeHas2OfThem(String first, String second) {
		String file = withSteps(
				withHeader(method("0", "tickets.read"), "{ \"first\": \"Basic abc\", \"second\": \"Basic abc\" }"))
			.toString()
			.replace("first", first)
			.replace("second", second);

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.order()).extracting(ConvertedTemplate::aliasOf).containsExactly("script_1", ALIAS);
		assertThat(commentBefore(ALIAS, converted)).containsExactlyInAnyOrder(
				"// Missing in tickets_read_1: /request/header/" + first.replace("\\u0000", "?"),
				"// Missing in tickets_read_1: /request/header/" + second.replace("\\u0000", "?"));
	}

	@Test
	void convertWritesTheNameOfTheMissingHeaderAsInThePathOfAWarningWhenTheNameHasASlashAndATilde() {
		String file = withSteps(withHeader(method("0", "tickets.read"), "{ \"" + MARKER + "\": \"a\" }")).toString()
			.replace(MARKER, "X/Team~\\u0000");

		assertThat(commentBefore(ALIAS, ConvertedTemplate.of(file)))
			.containsExactly("// Missing in tickets_read_1: /request/header/X~1Team~0?");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"<text>\"", "[ \"<text>\", \"a\" ]", "{ \"$oc_script\": { \"code\": \"<text>\" } }" })
	void convertNamesAllHeadersAsTheMissingFieldAndTheNodeButNotTheirValueWhenTheyAreNoObjectOfTexts(
			String header) {
		ObjectNode method = withHeader(method("1", "tickets.read"),
				header.replace("<text>", MARKER + " {%#FFCFB5.(response).body.$.id%}"));

		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "tickets.make").put("color", "#FFCFB5"), method));

		assertThat(commentBefore(ALIAS, converted)).containsExactlyInAnyOrder(
				"// Missing in tickets_read_1: /request/header", "// #FFCFB5: tickets_make_1");
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	/// The query has each name 2 times, which is 1 parameter.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{%#00AA11.(response).body.$.id%} | {%#00AA11.(response).body.$.id%}
			a%2Fb~${next}                    | a~1b~0${next}
			{token}                          | {token}
			""")
	void convertNamesTheMissingParameterButNotItsValueWhenItsNameHasAReferenceOrAPlaceholder(String name,
			String inThePath) {
		ObjectNode method = withEndpoint(method("0", "tickets.read"),
				"{url}/tickets?" + name + "=" + MARKER + "&" + name + "=5");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(commentBefore(ALIAS, converted))
			.containsExactly("// Missing in tickets_read_1: /request/query/" + inThePath);
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedValuesWithAReference")
	void convertNamesTheNodeWhenASaveRefusesAValueWithAReferenceThatHasARule(String part, ObjectNode method,
			String pointer) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "tickets.make").put("color", "#FFCFB5"), method));

		assertThat(converted.stopScripts()).containsOnlyKeys(pointer);
		assertThat(StopScripts.commentOf(converted.stopScripts().get(pointer))).contains("// #FFCFB5: tickets_make_1");
		assertThat(converted.causes()).isEqualTo(Map.of(pointer, "refused"));
		assertThat(converted.eachText()).doesNotContain(MARKER);
	}

	static Stream<Arguments> refusedValuesWithAReference() {
		return Stream.of(
				arguments("the path of a reference",
						withFields(method("1", "tickets.read"),
								"{ \"id\": \"#FFCFB5.(response).body.$." + "a".repeat(495) + "\" }"),
						BODY + "/id"),
				arguments("a key beside the reference",
						withFields(method("1", "tickets.read"), """
								{ "params": { "id": "#FFCFB5.(response).body.$.id", "$oc_note": "Marker4711" } }"""),
						BODY + "/params"),
				arguments("the key of the reference",
						withFields(method("1", "tickets.read"), """
								{ "params": { "$oc_note": "Marker4711 {%#FFCFB5.(response).body.$.id%}" } }"""),
						BODY + "/params"),
				arguments("a password in the URL",
						withEndpoint(method("1", "tickets.read"),
								"https://anna:" + MARKER + "@desk.example.com/{%#FFCFB5.(response).body.$.id%}"),
						NODE + "/url"));
	}

	/// Only an operation node has a connector, so a placeholder is typed text here.
	@Test
	void convertPutsAStopScriptBeforeTheNodeWhenAnHttpRequestHasAPlaceholderInTheHeaderAuthorization() {
		ObjectNode request = withHeader(httpRequest("0", "notify"),
				"{ \"X-Kind\": \"a\", \"Authorization\": \"{token}\" }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(request));

		assertThat(converted.order()).extracting(ConvertedTemplate::aliasOf).containsExactly("script_1", "notify_1");
		assertThat(converted.requestOf("notify_1")).containsEntry("header", Map.of("X-Kind", "a"));
		assertThat(commentBefore("notify_1", converted))
			.containsExactly("// Missing in notify_1: /request/header/Authorization");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://anna:" + MARKER + "@desk.example.com/tickets",
			"https://" + MARKER + "@desk.example.com/tickets?state=open" })
	void convertKeepsNoPartOfTheCredentialAndGivesAStopScriptWhenTheUrlHasATypedOne(String endpoint) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(withEndpoint(method("0", "tickets.read"), endpoint),
					withEndpoint(httpRequest("1", "notify"), endpoint)));

		assertThat(converted.eachText()).doesNotContain(MARKER);
		assertThat(converted.stopScripts()).containsOnlyKeys(NODE + "/url", "/draft/nodes/notify_1/url");
	}

	/// The file holds the value as raw JSON, because a Java text with half of a surrogate pair does not keep it in
	/// UTF-8.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { NUMBER_OF_35_DIGITS, "1e99999", "\"a\\ud800b\"" })
	void convertGivesAStopScriptInPlaceOfTheValueWhenTheDatabaseCannotKeepIt(String value) {
		String file = withSteps(withFields(method("0", "tickets.read"), "{ \"title\": \"New\", \"id\": \"" + MARKER
				+ "\" }")).toString().replace("\"" + MARKER + "\"", value);

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.stopScripts()).containsOnlyKeys(BODY + "/id");
		assertThat(bodyOf(converted)).containsEntry("title", "New");
	}

	/// A script in place of the value does not change the key, so the error returns.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "a\\u0000b", "$oc_note" })
	void convertGives1StopScriptInPlaceOfTheValueAroundTheKeyWhenASaveRefusesTheKey(String key) {
		String file = withSteps(withFields(method("0", "tickets.read"),
				"{ \"title\": \"New\", \"params\": { \"sort\": \"id\", \"" + MARKER + "\": 5 } }")).toString()
			.replace(MARKER, key);

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.stopScripts()).containsOnlyKeys(BODY + "/params");
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, BODY + "/params", STOP_SCRIPT));
		assertThat(bodyOf(converted)).containsEntry("title", "New");
	}

	@Test
	void convertGives1StopScriptInPlaceOfTheFullBodyWhenASaveRefusesAKeyAtItsFirstLevel() {
		String file = withSteps(withFields(method("0", "tickets.read"), "{ \"title\": \"New\", \"" + MARKER + "\": 5 }"))
			.toString()
			.replace(MARKER, "a\\u0000b");

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.stopScripts()).containsOnlyKeys(BODY);
		assertThat(converted.warningTuples()).containsExactly(tuple(ALIAS, BODY, STOP_SCRIPT));
	}

	/// The value around the name is the full header, which accepts no script.
	@Test
	void convertPutsAStopScriptBeforeTheNodeWhenASaveRefusesTheNameOfAHeader() {
		String file = withSteps(withHeader(method("0", "tickets.read"), "{ \"" + MARKER + "\": \"a\" }")).toString()
			.replace(MARKER, "X\\u0000");

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.order()).extracting(ConvertedTemplate::aliasOf).containsExactly("script_1", ALIAS);
		assertThat(converted.stopScripts()).containsOnlyKeys("/draft/nodes/script_1");
		assertThat(converted.requestOf(ALIAS)).containsEntry("body", Map.of("limit", 50));
		assertThat(converted.causes()).isEqualTo(Map.of("/draft/nodes/script_1", "refused"));
	}

	/// The levels above the limit are in the body, and a stop script adds 2 levels of its own.
	@Test
	void convertGivesAStopScriptInTheBodyWhenItHasMoreLevelsThanADraft() {
		String levels = "{ \"a\": ".repeat(150) + "5" + " }".repeat(150);
		ObjectNode method = withFields(method("0", "tickets.read"),
				"{ \"title\": \"New\", \"params\": " + levels + " }");

		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

		assertThat(converted.stopScripts()).hasSize(1)
			.allSatisfy((pointer, _) -> assertThat(pointer).startsWith(BODY + "/params"));
		assertThat(bodyOf(converted)).containsEntry("title", "New");
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			header | body   | { "limit": 50 }
			body   | header | { "Accept": "application/json" }
			""")
	void convertGivesAStopScriptWithoutTheOldTextAndKeepsTheOtherPartWhenAPartOfTheRequestIsNoObject(String part,
			String otherPart, String otherValue) {
		for (String value : List.of("\"" + MARKER + "\"", "[ \"" + MARKER + "\" ]", "4711")) {
			ObjectNode method = method("0", "tickets.read");
			((ObjectNode) method.get("request")).set(part, JSON.readTree(value));

			ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method));

			assertThat(converted.stopScripts()).as("the stop scripts for %s", value).isNotEmpty();
			assertThat(converted.requestOf(ALIAS)).as("the request for %s", value)
				.containsEntry(otherPart, WorkflowRequests.fieldsOf(otherValue));
			assertThat(converted.eachText()).as("the result for %s", value).doesNotContain("4711");
		}
	}

	@Test
	void convertGivesAFileWithoutAnErrorWhenAPartOfARequestHasAnotherJsonType() {
		List<String> withAnError = new ArrayList<>();
		for (String place : List.of("", "/method", "/endpoint", "/header", "/header/Accept", "/body", "/body/type",
				"/body/format", "/body/data", "/body/fields", "/body/fields/limit")) {
			for (String value : List.of("null", "true", "5", "\"text\"", "[]", "{}", "[ [ 5 ], null, \"text\" ]",
					"{ \"name\": { \"text\": [] } }")) {
				ObjectNode method = method("0", "tickets.read");
				int lastStep = ("/request" + place).lastIndexOf('/');
				((ObjectNode) method.at(("/request" + place).substring(0, lastStep)))
					.set(("/request" + place).substring(lastStep + 1), JSON.readTree(value));
				if (!errorsOf(withSteps(method)).isEmpty()) {
					withAnError.add(place + " = " + value);
				}
			}
		}

		assertThat(withAnError).as("the parts of the request with another value").isEmpty();
	}

	/// RE2 knows no `(?=`, and a number of an expression has 34 digits or less.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "<state> RegExp \"<other>\"", "<state> Matches <other>", "<state> Like \"<other>_\"",
			"<state> DenyList \"new,*<other>\"", "<state> RegExp '(?=o)open'", "<state> RegExp '[a-'",
			"<state> = 'open' || <state> RegExp '(?=o)open'", "<count> = '" + NUMBER_OF_35_DIGITS + "'" })
	void convertGivesAStopScriptWithTheOldTextWhenASaveRefusesTheConvertedCondition(String old) {
		ConvertedCondition.assertIsAStopScriptWithTheOldText(old);
	}

	/// The converter gives an expression or a script for each of them, and only the save finds its fault.
	@ParameterizedTest(name = "{0}")
	@MethodSource("expressionsThatOnlyASaveRefuses")
	void convertNamesTheNodeBelowTheOldTextWhenASaveRefusesTheConvertedExpression(String rule, ObjectNode step,
			String field, String old) {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "tickets.make").put("color", "#FFCFB5"), step));

		assertThat(converted.stopScripts()).isEqualTo(Map.of("/draft/nodes/" + field,
				"// " + old + "\n// #FFCFB5: tickets_make_1\n" + StopScripts.lastLine("refused")));
	}

	static Stream<Arguments> expressionsThatOnlyASaveRefuses() {
		String parts = "{%#FFCFB5.(response).body.$." + "a".repeat(495) + "%} SplitString ';'";
		return Stream.of(
				aCondition("a pattern that RE2 does not know",
						ConvertedCondition.oldText("<state> RegExp '(?=o)open'")),
				aCondition("a number with too many digits",
						ConvertedCondition.oldText("<count> = '" + NUMBER_OF_35_DIGITS + "'")),
				arguments("a long path of the text of a LOOP", loop("1").put("expression", parts), "loop_1/items",
						parts));
	}

	private static Arguments aCondition(String rule, String old) {
		return arguments(rule, condition("1", old), "if_1/condition", old);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("conditionsAboveALimit")
	void convertGivesAStopScriptWithTheOldTextWhenTheConditionIsAboveALimitOfAnExpression(String limit, String below,
			String above) {
		assertThat(ConvertedCondition.expressionOf(below)).as("the expression below the limit").isNotBlank();
		ConvertedCondition.assertIsAStopScriptWithTheOldText(above);
	}

	static Stream<Arguments> conditionsAboveALimit() {
		String inParentheses = "<state> = 'open'";
		return Stream.of(
				arguments("10,000 characters", "<note> = '" + "x".repeat(9_900) + "'",
						"<note> = '" + "x".repeat(10_001) + "'"),
				arguments("1,000 characters of a pattern", "<note> RegExp '" + "x".repeat(1_000) + "'",
						"<note> RegExp '" + "x".repeat(1_001) + "'"),
				arguments("50 levels", "(".repeat(50) + inParentheses + ")".repeat(50),
						"(".repeat(51) + inParentheses + ")".repeat(51)),
				arguments("500 characters of a path", "{%#FFCFB5.(response).body.$." + "a".repeat(450) + "%} NotNull",
						"{%#FFCFB5.(response).body.$." + "a".repeat(495) + "%} NotNull"));
	}

	/// The strict mode refuses `with`. The code after `}` closes the function of the script.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "RESULT_VAR = ;", "var text = VAR_1.trim();\nRESULT_VAR = text +",
			"if (VAR_0) {\n  RESULT_VAR = 5;", "let RESULT_VAR = VAR_0;", "with (VAR_0) { RESULT_VAR = VAR_1; }",
			"RESULT_VAR = VAR_0;\n}\nfunction other() {" })
	@Timeout(60)
	void convertGivesAStopScriptWithTheOldCodeWhenTheScriptEngineRefusesTheConvertedCode(String old) {
		ConvertedScript.assertIsAStopScriptWithTheOldCode(bindingWith(old), Optional.of(QUICK_JS));
	}

	@Test
	@Timeout(60)
	void convertNamesTheVariablesAndTheNodeBelowTheOldCodeWhenTheScriptEngineRefusesTheConvertedCode() {
		String code = ConvertedScript.stopScriptOf(
				ConvertedTemplate.of(ConvertedScript.fileWith(bindingWith("RESULT_VAR = ;")), Optional.of(QUICK_JS)));

		assertThat(StopScripts.commentOf(code)).startsWith("// RESULT_VAR = ;")
			.containsExactlyInAnyOrder("// RESULT_VAR = ;", "// VAR_0 = #FFCFB5.(response).body.$.id",
					"// VAR_1 = #FFCFB5.(response).body.$.name", "// #FFCFB5: tickets_read_1");
	}

	@Test
	@Timeout(60)
	void convertGivesAStopScriptWithTheOldCallOfRefWhenTheScriptEngineRefusesTheConvertedCode() {
		ConvertedScript.assertIsAStopScriptWithTheOldCode(
				bindingWith("RESULT_VAR = ref(\"#FFCFB5.(response).body.$.team\") +;"), Optional.of(QUICK_JS));
	}

	/// The file holds each character as a JSON escape, because a Java text with half of a surrogate pair does not
	/// keep it in UTF-8.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\\u0000", "\\ud800" })
	@Timeout(60)
	void convertGivesAStopScriptWhenTheOldCodeHasACharacterThatAScriptCannotHave(String escape) {
		String file = ConvertedScript.fileWith(bindingWith("RESULT_VAR = '" + MARKER + "';"))
			.toString()
			.replace(MARKER, "open" + escape + "closed");

		ConvertedTemplate converted = ConvertedTemplate.of(file, Optional.of(QUICK_JS));

		assertThat(ConvertedScript.stopScriptOf(converted)).contains("// RESULT_VAR = 'open?closed';\n");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("scriptsAboveALimit")
	void convertGivesAStopScriptWithTheOldCodeWhenTheScriptIsAboveALimitOfASave(String limit, ObjectNode below,
			ObjectNode above) {
		assertThat(ConvertedScript.of(below, EACH_CODE_CORRECT)).as("the script below the limit")
			.containsOnlyKeys("inputs", "code");
		ConvertedScript.assertIsAStopScriptWithTheOldCode(above, EACH_CODE_CORRECT);
	}

	static Stream<Arguments> scriptsAboveALimit() {
		String code = "RESULT_VAR = VAR_0 + 1;";
		String variable = "//var VAR_0 = #FFCFB5.(response).body.$.";
		return Stream.of(
				arguments("50 inputs", bindingFrom(references(50), code), bindingFrom(references(51), code)),
				arguments("500 characters of a path in an input",
						withVariables(bindingWith(code), variable + "a".repeat(450) + ";"),
						withVariables(bindingWith(code), variable + "a".repeat(495) + ";")),
				arguments("500 characters of a path in each of 2 inputs",
						withVariables(bindingWith(code), linesOf2Variables("a".repeat(450))),
						withVariables(bindingWith(code), linesOf2Variables("a".repeat(495)))));
	}

	private static String linesOf2Variables(String field) {
		return "//var VAR_0 = #FFCFB5.(response).body.$." + field + ";\n//var VAR_1 = #FFCFB5.(response).body.$." + field
				+ ";";
	}

	/// The comment of a stop script is cut, because the stop script has the same limit. The lines for the variables and
	/// the node stay.
	@Test
	void convertGivesAStopScriptWithTheStartOfTheOldCodeWhenTheCodeHasMoreThan50000Characters() {
		String start = "RESULT_VAR = '";

		Map<String, Object> below = ConvertedScript.of(bindingWith(start + "x".repeat(49_900) + "';"),
				EACH_CODE_CORRECT);
		String stopScript = ConvertedScript.stopScriptOf(ConvertedTemplate
			.of(ConvertedScript.fileWith(bindingWith(start + "x".repeat(50_000) + "';")), EACH_CODE_CORRECT));

		assertThat((String) below.get("code")).as("the code below the limit").hasSizeGreaterThan(49_900);
		assertThat(stopScript).startsWith("// RESULT_VAR = 'xxx").hasSizeLessThanOrEqualTo(50_000);
		assertThat(StopScripts.commentOf(stopScript)).contains("// VAR_0 = #FFCFB5.(response).body.$.id",
				"// VAR_1 = #FFCFB5.(response).body.$.name", "// #FFCFB5: tickets_read_1");
	}

	/// A busy computer can need too much time for the check of correct code. Core then examines no code after it.
	@Test
	void convertGivesAStopScriptForEachRefusedCodeWhenTheCheckOfAnEarlierCodeIsAboveALimit() {
		Optional<ScriptEngine> busy = Optional.of(FakeScriptEngine.thatGives(code -> switch (code) {
			case "var RESULT_VAR = null;\nRESULT_VAR = 'slow';\nreturn RESULT_VAR;" -> new ScriptCheck.AboveLimit();
			case "var RESULT_VAR = null;\nRESULT_VAR = ;\nreturn RESULT_VAR;" ->
				new ScriptCheck.Incorrect("unexpected token in expression: ';'", 2);
			default -> new ScriptCheck.Correct();
		}));
		ObjectNode file = withSteps(method("0", "tickets.make").put("color", "#FFCFB5"),
				withFields(method("1", "tickets.read").put("color", "#9EC798"),
						"{ \"title\": \"New\", \"kind\": \"a\", \"note\": \"b\" }"));

		ConvertedTemplate converted = ConvertedTemplate.of(withFieldBindings(file,
				fieldBinding("#9EC798", "body.$.title", "RESULT_VAR = 'slow';"),
				fieldBinding("#9EC798", "body.$.kind", "RESULT_VAR = ;"),
				fieldBinding("#9EC798", "body.$.note", "RESULT_VAR = VAR_0 + 1;")), busy);

		assertThat(converted.warningTuples()).containsExactlyInAnyOrder(tuple(ALIAS, BODY + "/title", STOP_SCRIPT),
				tuple(ALIAS, BODY + "/kind", STOP_SCRIPT));
		assertIsTheCommentOf("RESULT_VAR = 'slow';", (String) converted.scripts().get(BODY + "/title").get("code"));
		assertIsTheCommentOf("RESULT_VAR = ;", (String) converted.scripts().get(BODY + "/kind").get("code"));
		assertThat(converted.scripts().get(BODY + "/note")).containsEntry("code",
				"var RESULT_VAR = null;\nRESULT_VAR = VAR_0 + 1;\nreturn RESULT_VAR;");
	}

	/// A path of a workflow has 500 characters or less, with its start `body.$`. So only a save refuses the shorter
	/// name.
	@ParameterizedTest(name = "{0}, {1} characters")
	@MethodSource("loopsWithALongName")
	void convertGivesAStopScriptWithTheOldTextInTheItemsWhenThePathOfTheLoopIsTooLong(String rule, int length,
			String cause, String expression) {
		ConvertedTemplate converted = ConvertedTemplate.of(
				withSteps(method("0", "tickets.make").put("color", "#FFCFB5"), loopOverFields("1", "k", OBJECT),
						method("1_0", "tickets.find"), loopOverParts("2", "s", TEXT, ";"), method("2_0", "tickets.find"),
						loop("3").put("expression", expression), method("3_0", "tickets.find")));

		assertIsTheOnlyStopScriptInItems(converted, "loop_3", expression);
		assertThat(converted.causes()).isEqualTo(Map.of("/draft/nodes/loop_3/items", cause));
	}

	static Stream<Arguments> loopsWithALongName() {
		return Stream.concat(loopsWithANameOf(495, "refused"), loopsWithANameOf(600, "unknown-source"));
	}

	private static Stream<Arguments> loopsWithANameOf(int length, String cause) {
		String name = "a".repeat(length);
		return Stream.of(
				arguments("the fields of an object", length, cause, "forin {%#FFCFB5.(response).body.$." + name + "%}"),
				arguments("the parts of a text", length, cause,
						"{%#FFCFB5.(response).body.$." + name + "%} SplitString ';'"),
				arguments("the fields of a webhook value", length, cause, "forin ${" + name + ":object}"),
				arguments("the parts of a webhook value", length, cause, "${" + name + ":string} SplitString ';'"));
	}

	/// The expression of a LOOP with `forin` is no script, so the script engine does not examine it.
	@Test
	void convertGivesAStopScriptWithTheOldTextInTheItemsWhenTheScriptEngineRefusesTheirScript() {
		Optional<ScriptEngine> busy = Optional.of(FakeScriptEngine.thatGives(
				code -> code.contains("Not converted: ") ? new ScriptCheck.Correct() : new ScriptCheck.AboveLimit()));

		ConvertedTemplate converted = ConvertedTemplate.of(
				withSteps(method("0", "tickets.make").put("color", "#FFCFB5"), loopOverFields("1", "k", OBJECT),
						method("1_0", "tickets.find"), loopOverParts("2", "s", TEXT, ";"), method("2_0", "tickets.find")),
				busy);

		assertThat(converted.node("loop_1")).containsEntry("items", "entries({#tickets_make_1.rs.body.$.fields})");
		assertIsTheOnlyStopScriptInItems(converted, "loop_2", TEXT + " SplitString ';'");
	}

	@Test
	void convertGivesAStopScriptForEachPartWhenASaveRefusesMoreThan100Parts() {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(withFields(method("0", "tickets.read"), fieldsWithRefusedNumbers(250))));

		assertThat(converted.stopScripts()).hasSize(250)
			.containsKeys(BODY + "/n0", BODY + "/n100", BODY + "/n249");
		assertThat(bodyOf(converted)).containsEntry("title", "New");
		assertThat(converted.warnings()).hasSize(100);
	}

	/// A save refuses more than 500 scripts at the nodes, where no stop script can stand.
	@Test
	void convertLeavesTheErrorToTheRulesOfAnUploadWhenTheStopScriptsAreAboveTheLimitOfADraft() {
		ObjectNode file = withSteps(withFields(method("0", "tickets.read"), fieldsWithRefusedNumbers(501)));

		assertThat(errorsOf(file)).containsExactly(tuple("/draft/nodes", "script-outside-limits"));
	}

	/// The path of each error has more than 1,000,000 characters, so 1 examination gives only 1 error.
	@Test
	void convertRepairsTheFileWhenTheLastOf10ExaminationsFindsNoError() {
		ConvertedTemplate converted = ConvertedTemplate.of(withRefusedNumbersBelowLongKeys(9));

		assertThat(converted.stopScripts().size()).isEqualTo(9);
	}

	@Test
	void convertLeavesTheErrorToTheRulesOfAnUploadWhen10ExaminationsAreNotSufficient() {
		assertThat(errorsOf(withRefusedNumbersBelowLongKeys(11)).size()).as("the number of the errors").isPositive();
	}

	private static void assertIsTheCommentOf(String old, String code) {
		assertThat(StopScripts.commentOf(code)).startsWith("// " + old)
			.containsExactlyInAnyOrder("// " + old, "// VAR_0 = #FFCFB5.(response).body.$.result[0].id",
					"// #FFCFB5: tickets_make_1");
		assertThat(StopScripts.lastLineOf(code)).startsWith("throw new Error('Not converted: ");
	}

	private static List<String> commentBefore(String alias, ConvertedTemplate converted) {
		List<String> order = converted.order().stream().map(ConvertedTemplate::aliasOf).toList();
		assertThat(order.indexOf(alias)).as("the position of %s", alias).isPositive();
		String pointer = "/draft/nodes/" + order.get(order.indexOf(alias) - 1);
		assertThat(converted.stopScripts()).containsKey(pointer);
		return StopScripts.commentOf(converted.stopScripts().get(pointer));
	}

	private static void assertIsTheOnlyStopScriptInItems(ConvertedTemplate converted, String alias, String old) {
		String pointer = "/draft/nodes/" + alias + "/items";
		assertThat(converted.warningTuples()).containsExactly(tuple(alias, pointer, STOP_SCRIPT));
		assertThat(converted.scripts().get(pointer).get("code")).asString().contains("// " + old + "\n");
	}

	private static List<String> references(int count) {
		return IntStream.range(0, count).mapToObj(i -> "#FFCFB5.(response).body.$.f" + i).toList();
	}

	private static String fieldsWithRefusedNumbers(int count) {
		return IntStream.range(0, count)
			.mapToObj(i -> "\"n" + i + "\": " + NUMBER_OF_35_DIGITS)
			.collect(Collectors.joining(", ", "{ \"title\": \"New\", ", " }"));
	}

	private static ObjectNode withRefusedNumbersBelowLongKeys(int count) {
		String start = ("{ \"" + "k".repeat(49_000) + "\": ").repeat(21);
		return withSteps(withFields(method("0", "tickets.read"),
				start + fieldsWithRefusedNumbers(count) + " }".repeat(21)));
	}

	private static Map<String, Object> bodyOf(ConvertedTemplate converted) {
		return ConvertedTemplate.objectOf(converted.requestOf(ALIAS).get("body"));
	}

	private static List<Tuple> errorsOf(ObjectNode file) {
		OldTemplateResult result = OldTemplateConverter.convert(ConvertedTemplate.bodyOf(file), EACH_CODE_CORRECT);
		assertThat(result).isInstanceOf(OldTemplateResult.Converted.class);
		return TemplateFileRules
			.examine(((OldTemplateResult.Converted) result).body(), ConvertedTemplate.EACH_CODE_CORRECT)
			.errors()
			.stream()
			.map(error -> tuple(error.path(), error.code().code()))
			.toList();
	}

}
