package io.opencelium.core.invoker;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

import io.opencelium.core.invoker.InvokerCheckRun.Found;

import static io.opencelium.core.invoker.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.InvokerCheckRun.errorsOf;
import static io.opencelium.core.invoker.InvokerCheckRun.example;
import static io.opencelium.core.invoker.InvokerCheckRun.invokerOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check names each incorrect placeholder and each incorrect URL with its line number, its element path and its
 * error code:
 * <ul>
 * <li>A placeholder {@code {name}} can occur in the URL of a request, the value of a header of a request or of a
 * response, and the default value of a parameter or of a field, also of a child field and of a field in
 * {@code items}. It names an item of the config, which can come after it in the file. In each other part a brace is
 * plain text.</li>
 * <li>An opening brace without a closing brace, and a placeholder whose item name breaks the item name rule, are an
 * incorrect placeholder. <code>\{</code> and {@code \:} give the brace and the colon. The reader goes from left to
 * right, so in {@code \\{url}} the first backslash is plain text and the second one escapes the brace. A backslash
 * before another character and a closing brace without an opening brace are plain text.</li>
 * <li>1 value gives 1 error of a code, also when 2 of its placeholders name no item: the error names the value and not
 * the placeholder, because it holds no part of the file. A value with an incorrect placeholder gives only that
 * error.</li>
 * <li>The default value of an integer, a number or a boolean can be 1 placeholder, and the JSON form keeps the text of
 * the placeholder. The spaces, tabs and line breaks around it do not count, as for a number. A placeholder with other
 * characters, for example {@code 12{count}}, is no value of the type, and an incorrect placeholder is an incorrect
 * placeholder also there.</li>
 * <li>The URL of a request has no query string, so it has no {@code ?}.</li>
 * </ul>
 * The rules examine only a file whose structure is correct. The errors are in the order of the file, and the check
 * result has 100 errors or less: the first 100.
 */
class PlaceholderAndUrlRulesTest {

	private static final String OPERATION_1 = "/invoker/operations/operation[1]";

	private static final String OPERATION_2 = "/invoker/operations/operation[2]";

	private static final String RESPONSE_1 = OPERATION_1 + "/responses/response[1]";

	private static final String URL_2 = OPERATION_2 + "/request/@url";

	private static final String HEADER_1 = OPERATION_1 + "/request/headers/header[1]";

	/** The request of the second operation, on the line 29. */
	private static final String REQUEST_2 = "      <request method=\"POST\" url=\"{url}/tickets\">";

	/** The header of the first request, on the line 14. */
	private static final String HEADER = "          <header name=\"X-Api-Key\">{apiKey}</header>";

	private static final String ITEM_2 = "    <item name=\"apiKey\" access=\"protected\" required=\"true\"/>";

	/** The body of the second request, on the line 30; the body of the response has more spaces. */
	private static final String REQUEST_2_BODY = "\n        <body contentType=\"application/json\">";

	/** The first field of the body of the second request, on the line 31. */
	private static final String SUBJECT = "<field name=\"subject\" type=\"string\" required=\"true\"/>";

	/** The second field of the body of the second request, on the line 32. */
	private static final String PRIORITY = "<field name=\"priority\" type=\"integer\">3</field>";

	/** The default value of the path parameter of the first request, on the line 11. */
	private static final String PATH_PARAMETER_DEFAULT = "format=\"int64\">1</param>";

	/** A public item {@code count}, after the second item on the line 5. */
	private static final String WITH_ITEM_COUNT = ITEM_2 + "<item name=\"count\" access=\"public\">3</item>";

	@ParameterizedTest(name = "{0}")
	@MethodSource("unknownItems")
	void checkGivesUnknownItemWithItsLineAndPathWhenAPlaceholderNamesNoItem(String form, String part, String changed,
			int line, String path) {
		assertThat(errorsOf(example(part, changed))).containsExactly(new Found(line, path, "unknown-item"));
	}

	static Stream<Arguments> unknownItems() {
		return Stream.of(
				arguments("the URL of a request", REQUEST_2, request2("{host}/tickets"), 29, URL_2),
				arguments("a header value of a request", HEADER, header("{token}"), 14, HEADER_1),
				arguments("a header value of a response", "        <response status=\"201\"/>",
						"        <response status=\"201\"><headers><header name=\"X-Trace\">{trace}</header></headers>"
								+ "</response>",
						36, OPERATION_2 + "/responses/response[1]/headers/header[1]"),
				arguments("the default value of a parameter", REQUEST_2,
						REQUEST_2 + "<params><param name=\"draft\" in=\"query\">{draft}</param></params>", 29,
						OPERATION_2 + "/request/params/param[1]"),
				arguments("the integer default value of a path parameter", PATH_PARAMETER_DEFAULT,
						"format=\"int64\">{count}</param>", 11, OPERATION_1 + "/request/params/param[1]"),
				arguments("the default value of a field", SUBJECT,
						"<field name=\"subject\" type=\"string\" required=\"true\">{subject}</field>", 31,
						OPERATION_2 + "/request/body/field[1]"),
				arguments("the integer default value of a field", PRIORITY,
						"<field name=\"priority\" type=\"integer\">{count}</field>", 32,
						OPERATION_2 + "/request/body/field[2]"),
				arguments("the default value of a child field", PRIORITY,
						PRIORITY + "<field name=\"author\" type=\"object\"><field name=\"id\" type=\"string\">{author}"
								+ "</field></field>",
						32, OPERATION_2 + "/request/body/field[3]/field[1]"),
				arguments("the default value of a field in items", "<items type=\"string\"/>",
						"<items type=\"object\"><field name=\"name\" type=\"string\">{label}</field></items>", 21,
						RESPONSE_1 + "/body/field[2]/items/field[1]"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectPlaceholders")
	void checkGivesInvalidPlaceholderWithItsLineAndPathWhenAPlaceholderIsIncorrect(String form, String part,
			String changed, int line, String path) {
		assertThat(errorsOf(example(part, changed))).containsExactly(new Found(line, path, "invalid-placeholder"));
	}

	static Stream<Arguments> incorrectPlaceholders() {
		return Stream.of(
				arguments("an empty item name", HEADER, header("{}"), 14, HEADER_1),
				arguments("a space in the item name", HEADER, header("{api Key}"), 14, HEADER_1),
				arguments("a tab in the item name", HEADER, header("{api\tKey}"), 14, HEADER_1),
				arguments("an item name that starts with #", HEADER, header("{#apiKey}"), 14, HEADER_1),
				arguments("an opening brace in the item name", HEADER, header("{api{Key}"), 14, HEADER_1),
				arguments("an opening brace without a closing brace", HEADER, header("{apiKey"), 14, HEADER_1),
				arguments("an opening brace at the end", HEADER, header("{apiKey}{"), 14, HEADER_1),
				arguments("an incorrect placeholder before a placeholder that names no item", HEADER,
						header("{api Key}{token}"), 14, HEADER_1),
				arguments("an opening brace without a closing brace in a URL", REQUEST_2, request2("{url/tickets"), 29,
						URL_2),
				arguments("an item name that starts with # in the integer default value of a field", PRIORITY,
						"<field name=\"priority\" type=\"integer\">{#token}</field>", 32,
						OPERATION_2 + "/request/body/field[2]"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{url}/tickets?state=open", "{url}/tickets?", "https://desk.example.com/tickets?state=open" })
	void checkGivesQueryInUrlAtTheUrlWhenTheUrlHasAQueryString(String url) {
		assertThat(errorsOf(example(REQUEST_2, request2(url)))).containsExactly(new Found(29, URL_2, "query-in-url"));
	}

	@Test
	void checkGivesBothErrorsAtTheUrlWhenTheUrlHasAPlaceholderThatNamesNoItemAndAQueryString() {
		String file = example(REQUEST_2, request2("{host}/tickets?state=open"));

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(new Found(29, URL_2, "unknown-item"),
				new Found(29, URL_2, "query-in-url"));
	}

	@Test
	void checkGivesBothErrorsInTheOrderOfTheFileWhenAHeaderNamesNoItemAndAUrlHasAQueryString() {
		String file = changed(example(HEADER, header("{token}")), REQUEST_2, request2("{url}/tickets?state=open"));

		assertThat(errorsOf(file)).containsExactly(new Found(14, HEADER_1, "unknown-item"),
				new Found(29, URL_2, "query-in-url"));
	}

	/** {@code \{token}} is no placeholder, so only the URL names an item that the config does not have. */
	@Test
	void checkGivesOnlyTheErrorOfTheUrlWhenTheHeaderHasAnEscapedBraceAndTheUrlAnEscapedColon() {
		String file = changed(example(HEADER, header("\\{token}")), REQUEST_2, request2("{host}/tickets\\:search"));

		assertThat(errorsOf(file)).containsExactly(new Found(29, URL_2, "unknown-item"));
	}

	/**
	 * In {@code \\{token}} the first backslash is plain text and the second one escapes the brace, so the header holds
	 * no placeholder and only the URL names an item that the config does not have.
	 */
	@Test
	void checkGivesOnlyTheErrorOfTheUrlWhenTheHeaderHasTwoBackslashesBeforeABrace() {
		String file = changed(example(HEADER, header("\\\\{token}")), REQUEST_2, request2("{host}/tickets"));

		assertThat(errorsOf(file)).containsExactly(new Found(29, URL_2, "unknown-item"));
	}

	@Test
	void checkGivesOnlyUnknownItemWhenTheRestOfTheValueIsABackslashBeforeALetterAndAClosingBraceWithoutAnOpeningBrace() {
		String file = example(HEADER, header("DOMAIN\\desk a}b \\d+ {token}"));

		assertThat(errorsOf(file)).containsExactly(new Found(14, HEADER_1, "unknown-item"));
	}

	@Test
	void checkGivesOneUnknownItemWhenOneValueHasTwoPlaceholdersThatNameNoItem() {
		String file = example(HEADER, header("{first}{second}"));

		assertThat(errorsOf(file)).containsExactly(new Found(14, HEADER_1, "unknown-item"));
	}

	/**
	 * The name of the invoker, the name and the description of an operation, the value of an item and the text of an
	 * error condition hold no placeholder, so only the URL has an error.
	 */
	@Test
	void checkGivesOnlyTheErrorOfTheUrlWhenTheOtherBracesAreInPartsThatHoldNoPlaceholder() {
		String file = example("<name>Example Desk</name>", "<name>Example {desk} Desk</name>");
		file = changed(file, ">https://desk.example.com</item>", ">https://desk.example.com/{tenant}</item>");
		file = changed(file, "    <operation id=\"createTicket\" name=\"Create a ticket\">",
				"    <operation id=\"createTicket\" name=\"Create a {ticket}\"><description>Makes a {ticket}</description>");
		file = changed(file, "<errorIf contains=\"Invalid session\"/>", "<errorIf contains=\"Invalid {session}\"/>");
		file = changed(file, REQUEST_2, request2("{host}/tickets"));

		assertThat(errorsOf(file)).containsExactly(new Found(29, URL_2, "unknown-item"));
	}

	/**
	 * The field {@code query} of a GraphQL body holds the query text, which has no placeholder, so its braces are plain
	 * text. The other fields of the body can hold placeholders.
	 */
	@Test
	void checkGivesNoErrorAtTheQueryFieldWhenTheBodyIsAGraphqlBody() {
		String file = changed(example(REQUEST_2_BODY, REQUEST_2_BODY.replace(">", " graphql=\"true\">")), SUBJECT,
				"<field name=\"query\" type=\"string\">query { tickets(filter: {state}) { id } }</field>");
		file = changed(file, PRIORITY, "<field name=\"priority\" type=\"string\">{draft}</field>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(32, OPERATION_2 + "/request/body/field[2]", "unknown-item"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("typedPlaceholders")
	void checkGivesThePlaceholderAsAStringInTheJsonFormWhenATypedDefaultValueIsOnePlaceholderOfAnItem(String form,
			String part, String changed, String pointer) {
		String file = changed(example(part, changed), ITEM_2, WITH_ITEM_COUNT);

		JsonNode value = invokerOf(file).at(pointer);

		assertThat(value.isString()).as("the default value is a JSON string").isTrue();
		assertThat(value.asString()).isEqualTo("{count}");
	}

	static Stream<Arguments> typedPlaceholders() {
		String fieldValue = "/operations/1/request/schema/fields/1/value";
		return Stream.of(
				arguments("an integer field", PRIORITY, "<field name=\"priority\" type=\"integer\">{count}</field>",
						fieldValue),
				arguments("a number field", PRIORITY, "<field name=\"priority\" type=\"number\">{count}</field>",
						fieldValue),
				arguments("a boolean field", PRIORITY, "<field name=\"priority\" type=\"boolean\">{count}</field>",
						fieldValue),
				arguments("an integer field with spaces around the placeholder", PRIORITY,
						"<field name=\"priority\" type=\"integer\"> {count} </field>", fieldValue),
				arguments("an integer field with the placeholder on its own line", PRIORITY,
						"<field name=\"priority\" type=\"integer\">\n            {count}\n          </field>",
						fieldValue),
				arguments("an int64 path parameter", PATH_PARAMETER_DEFAULT, "format=\"int64\">{count}</param>",
						"/operations/0/request/params/0/value"));
	}

	/**
	 * The default value of the path parameter is the placeholder alone, a correct default value, so only the field has
	 * an error.
	 */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "12{count}", "{count}{count}" })
	void checkGivesInvalidValueWhenAnIntegerDefaultValueHasAPlaceholderAndOtherCharacters(String value) {
		String file = changed(changed(example(PRIORITY, "<field name=\"priority\" type=\"integer\">" + value + "</field>"),
				PATH_PARAMETER_DEFAULT, "format=\"int64\">{count}</param>"), ITEM_2, WITH_ITEM_COUNT);

		assertThat(errorsOf(file))
			.containsExactly(new Found(32, OPERATION_2 + "/request/body/field[2]", "invalid-value"));
	}

	/** The rules examine the model, and only a file with a correct structure has a model. */
	@Test
	void checkGivesOnlyTheStructureErrorWhenTheFileHasAStructureErrorAndAPlaceholderThatNamesNoItem() {
		String file = changed(
				example("    <operation id=\"createTicket\" name=\"Create a ticket\">",
						"    <operation id=\"createTicket\" name=\"Create a ticket\" color=\"blue\">"),
				REQUEST_2, request2("{host}/tickets"));

		assertThat(errorsOf(file)).containsExactly(new Found(28, OPERATION_2 + "/@color", "unknown-attribute"));
	}

	/**
	 * The config comes after the operations: the header names an item of the config, the URL names none, and the
	 * second item has a default value.
	 */
	@Test
	void checkGivesTheErrorsInTheOrderOfTheFileWhenTheConfigComesAfterTheOperations() {
		String file = """
				<invoker formatVersion="1">
				  <name>Late Config Desk</name>
				  <operations>
				    <operation id="getTicket" name="Get a ticket">
				      <request method="GET" url="{host}/tickets">
				        <headers>
				          <header name="X-Api-Key">{apiKey}</header>
				        </headers>
				      </request>
				      <responses>
				        <response status="200"/>
				      </responses>
				    </operation>
				  </operations>
				  <config>
				    <item name="url" access="public">https://desk.example.com</item>
				    <item name="apiKey" access="protected">default</item>
				  </config>
				</invoker>
				""";

		assertThat(errorsOf(file)).containsExactly(new Found(5, OPERATION_1 + "/request/@url", "unknown-item"),
				new Found(17, "/invoker/config/item[2]", "item-value-not-allowed"));
	}

	/** Each header is on its own line, from the line 30. */
	@ParameterizedTest(name = "{0} errors")
	@ValueSource(ints = { 100, 101, 150 })
	void checkGivesTheFirst100ErrorsInTheOrderOfTheFileWhenTheFileHas100OrMorePlaceholdersThatNameNoItem(int count) {
		StringBuilder headers = new StringBuilder("<headers>");
		for (int i = 1; i <= count; i++) {
			headers.append("\n<header name=\"X-Header-").append(i).append("\">{missing}</header>");
		}
		String file = example(REQUEST_2, REQUEST_2 + headers.append("\n</headers>"));

		List<Found> expected = IntStream.rangeClosed(1, 100)
			.mapToObj(i -> new Found(29 + i, OPERATION_2 + "/request/headers/header[" + i + "]", "unknown-item"))
			.toList();
		assertThat(errorsOf(file)).containsExactlyElementsOf(expected);
	}

	/** The request of the second operation with another URL. */
	private static String request2(String url) {
		return "      <request method=\"POST\" url=\"" + url + "\">";
	}

	/** The header of the first request with another value. */
	private static String header(String value) {
		return "          <header name=\"X-Api-Key\">" + value + "</header>";
	}

}
