package io.opencelium.core.invoker.check;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.Mockito.mock;

/**
 * The check names each error of the structure of an invoker file with its line number, its element path and its error
 * code: an unknown element or attribute, a missing mandatory element or attribute, an element that occurs more times
 * than the format permits, a text in an element without a text, a value outside its type, its format or its fixed list,
 * and 2 equal names, IDs or statuses on 1 level. The names of indexed fields are not compared: only fields without an
 * index must have different names. Each test changes 1 part of the example file, so that the file has exactly the
 * errors of that part.
 * <p>
 * The element path has the XPath form. An element that the format permits more than 1 time at its place has its
 * position among the elements with its name, from 1, also when it is the only one: {@code /invoker/config/item[1]}.
 * An element that the format permits 1 time, and an unknown element, have no position. {@code @name} marks an
 * attribute, and an error in the text of an element has the path of the element. A missing element or attribute has
 * the path that it would have.
 * <p>
 * The line of an error is the line where the start tag of its element ends: for an attribute the element of the
 * attribute, and for a missing element its parent. An unknown element gives 1 error, and its attributes and its content
 * give none. A file without the attribute {@code formatVersion} gets only that error. The errors are in the order of
 * the file, and the check result has 100 errors or less: the first 100.
 * <p>
 * The optional element {@code authentication} holds 1 or more authentication steps. A step is an operation whose name
 * is optional; an operation of the element {@code operations} keeps its mandatory name. An item has the optional
 * attributes {@code encode}, with the fixed list {@code base64}, and {@code lifetime}.
 * <p>
 * Only an operation of the element {@code operations} has the optional element {@code pagination}, 0 or 1 time. Its
 * attribute {@code kind}, the paging kind, is mandatory and has the fixed list {@code offset}, {@code page},
 * {@code cursor} and {@code link}, in that case. Its attribute {@code items} is mandatory.
 */
class InvokerStructureTest {

	private static final String OPERATION_1 = "/invoker/operations/operation[1]";

	private static final String OPERATION_2 = "/invoker/operations/operation[2]";

	private static final String RESPONSE_1 = OPERATION_1 + "/responses/response[1]";

	private static final String REQUEST_2 = "      <request method=\"POST\" url=\"{url}/tickets\">";

	private static final String ITEM_2 = "    <item name=\"apiKey\" access=\"protected\" required=\"true\"/>";

	private static final String OPERATION_2_TAG = "    <operation id=\"createTicket\" name=\"Create a ticket\">";

	/** The body of the request of the second operation, on the line 30; the body of the response has more spaces. */
	private static final String REQUEST_2_BODY = "\n        <body contentType=\"application/json\">";

	private static final String AUTHENTICATION = "/invoker/authentication";

	private static final String STEP_1_TAG = "    <operation id=\"method-A\">";

	private static final String STEP_2_TAG = "    <operation id=\"method-B\">";

	/** A pagination of the paging kind {@code page}, with its target, the query parameter {@code page}. */
	private static final String PAGE_PAGINATION = "<pagination kind=\"page\" param=\"page\" items=\"body.$\"/>";

	private static final String PAGINATION_2 = OPERATION_2 + "/pagination";

	private static final String OPERATIONS_TAG = "  <operations test=\"getTicket\">";

	/** The check of a file reads no setting; the read of the limit is a part of the endpoint. */
	private final InvokerCheckService check = new InvokerCheckService(mock(SettingReader.class),
			new InvokerFileParser());

	@ParameterizedTest(name = "{0}")
	@MethodSource("unknownElements")
	void checkGivesUnknownElementWithItsLineAndPathWhenTheFormatHasNoSuchElementAtItsPlace(String form, String part,
			String changed, int line, String path) {
		assertThat(errorsOf(example(part, changed))).containsExactly(new Found(line, path, "unknown-element"));
	}

	static Stream<Arguments> unknownElements() {
		return Stream.of(
				arguments("an unknown child of the invoker", "  <name>Example Desk</name>",
						"  <name>Example Desk</name><summary>A desk</summary>", 2, "/invoker/summary"),
				arguments("an unknown child of the second operation", OPERATION_2_TAG,
						OPERATION_2_TAG + "<summary>New</summary>", 28, OPERATION_2 + "/summary"),
				arguments("an item in the operations", "  <operations test=\"getTicket\">",
						"  <operations test=\"getTicket\"><item name=\"region\" access=\"private\"/>", 7,
						"/invoker/operations/item"),
				arguments("a parameter in a field of a response",
						"            <field name=\"id\" type=\"integer\" format=\"int64\"/>",
						"            <field name=\"id\" type=\"integer\" format=\"int64\"><param name=\"id\" in=\"query\"/></field>",
						20, RESPONSE_1 + "/body/field[1]/param"),
				arguments("an unknown element with an attribute and a child element", "  <name>Example Desk</name>",
						"  <name>Example Desk</name><summary lang=\"en\"><b>A desk</b></summary>", 2,
						"/invoker/summary"));
	}

	@Test
	void checkGivesOnlyUnknownElementWhenTheRootElementIsNotInvoker() {
		String file = InvokerFiles.example().replace("<invoker formatVersion=\"1\">", "<desk formatVersion=\"1\">")
			.replace("</invoker>", "</desk>");

		assertThat(errorsOf(file)).containsExactly(new Found(1, "/desk", "unknown-element"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("unknownAttributes")
	void checkGivesUnknownAttributeWithItsLineAndPathWhenTheElementHasNoSuchAttribute(String form, String part,
			String changed, int line, String path) {
		assertThat(errorsOf(example(part, changed))).containsExactly(new Found(line, path, "unknown-attribute"));
	}

	/** The format has no namespace, so the attribute {@code xmlns} is an unknown attribute. */
	static Stream<Arguments> unknownAttributes() {
		return Stream.of(
				arguments("an attribute of the invoker", "<invoker formatVersion=\"1\">",
						"<invoker formatVersion=\"1\" version=\"2\">", 1, "/invoker/@version"),
				arguments("a namespace of the invoker", "<invoker formatVersion=\"1\">",
						"<invoker formatVersion=\"1\" xmlns=\"urn:example:invoker\">", 1, "/invoker/@xmlns"),
				arguments("an attribute of the second item", ITEM_2,
						"    <item name=\"apiKey\" access=\"protected\" required=\"true\" color=\"red\"/>", 5,
						"/invoker/config/item[2]/@color"),
				arguments("an attribute of the items of a field", "<items type=\"string\"/>",
						"<items type=\"string\" color=\"red\"/>", 21, RESPONSE_1 + "/body/field[2]/items/@color"),
				arguments("an attribute of the second error condition", "<errorIf contains=\"Invalid session\"/>",
						"<errorIf contains=\"Invalid session\" regex=\"true\"/>", 24,
						RESPONSE_1 + "/errorIf[2]/@regex"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("missingElements")
	void checkGivesMissingElementWithTheLineOfItsParentWhenAMandatoryElementIsMissing(String form, String file,
			int line, String path) {
		assertThat(errorsOf(file)).containsExactly(new Found(line, path, "missing-element"));
	}

	/**
	 * The example file without the lines of the element, from its start tag to its end tag. The file without the
	 * config names no item of the config, so that it has no other error.
	 */
	static Stream<Arguments> missingElements() {
		String withoutConfig = """
				<invoker formatVersion="1">
				  <name>Plain Desk</name>
				  <operations>
				    <operation id="listTickets" name="List the tickets">
				      <request method="GET" url="https://desk.example.com/tickets"/>
				      <responses>
				        <response status="200"/>
				      </responses>
				    </operation>
				  </operations>
				</invoker>
				""";
		return Stream.of(
				arguments("the name of the invoker", exampleWithoutLines(2, 2), 1, "/invoker/name"),
				arguments("the config of the invoker", withoutConfig, 1, "/invoker/config"),
				arguments("the operations of the invoker", exampleWithoutLines(7, 39), 1, "/invoker/operations"),
				arguments("the request of the second operation", exampleWithoutLines(29, 34), 28,
						OPERATION_2 + "/request"),
				arguments("the responses of the second operation", exampleWithoutLines(35, 37), 28,
						OPERATION_2 + "/responses"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("missingAttributes")
	void checkGivesMissingAttributeWithItsLineAndPathWhenAMandatoryAttributeIsMissing(String form, String part,
			String changed, int line, String path) {
		assertThat(errorsOf(example(part, changed))).containsExactly(new Found(line, path, "missing-attribute"));
	}

	static Stream<Arguments> missingAttributes() {
		return Stream.of(
				arguments("the access of the second item", ITEM_2, "    <item name=\"apiKey\" required=\"true\"/>", 5,
						"/invoker/config/item[2]/@access"),
				arguments("the ID of the second operation", OPERATION_2_TAG, "    <operation name=\"Create a ticket\">",
						28, OPERATION_2 + "/@id"),
				arguments("the name of the second operation", OPERATION_2_TAG, "    <operation id=\"createTicket\">", 28,
						OPERATION_2 + "/@name"),
				arguments("the method of the second request", REQUEST_2, "      <request url=\"{url}/tickets\">", 29,
						OPERATION_2 + "/request/@method"),
				arguments("the URL of the second request", REQUEST_2, "      <request method=\"POST\">", 29,
						OPERATION_2 + "/request/@url"),
				arguments("the place of a parameter", REQUEST_2,
						REQUEST_2 + "<params><param name=\"draft\" type=\"boolean\"/></params>", 29,
						OPERATION_2 + "/request/params/param[1]/@in"),
				arguments("the name of a header", "          <header name=\"X-Api-Key\">{apiKey}</header>",
						"          <header>{apiKey}</header>", 14, OPERATION_1 + "/request/headers/header[1]/@name"),
				arguments("the media type of a body", REQUEST_2_BODY, "\n        <body>", 30,
						OPERATION_2 + "/request/body/@contentType"),
				arguments("the status of a response", "        <response status=\"201\"/>", "        <response/>", 36,
						OPERATION_2 + "/responses/response[1]/@status"));
	}

	/** The legacy invoker format has no attribute {@code formatVersion}; its conversion is outside the check. */
	@Test
	void checkGivesOnlyMissingAttributeAtTheFormatVersionWhenTheRootHasNoFormatVersion() {
		String file = example("<invoker formatVersion=\"1\">", "<invoker>");

		assertThat(errorsOf(file)).containsExactly(new Found(1, "/invoker/@formatVersion", "missing-attribute"));
	}

	@Test
	void checkStopsAfterTheMissingFormatVersionWhenTheFileHasOtherErrorsToo() {
		String file = example("<invoker formatVersion=\"1\">", "<invoker color=\"blue\">")
			.replace("  <name>Example Desk</name>\n", "")
			.replace("method=\"GET\"", "method=\"FETCH\"");

		assertThat(errorsOf(file)).containsExactly(new Found(1, "/invoker/@formatVersion", "missing-attribute"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("repeatedElements")
	void checkGivesRepeatedElementWithTheLineOfTheSecondWhenAnElementOccursMoreTimesThanPermitted(String form,
			String part, String changed, int line, String path) {
		assertThat(errorsOf(example(part, changed))).containsExactly(new Found(line, path, "repeated-element"));
	}

	static Stream<Arguments> repeatedElements() {
		String endOfRequest2 = "          <field name=\"priority\" type=\"integer\">3</field>\n"
				+ "        </body>\n      </request>";
		return Stream.of(
				arguments("a second name of the invoker", "  <name>Example Desk</name>",
						"  <name>Example Desk</name><name>Other Desk</name>", 2, "/invoker/name"),
				arguments("a second config of the invoker", "  </config>", "  </config><config/>", 6,
						"/invoker/config"),
				arguments("a second request of an operation", endOfRequest2,
						endOfRequest2 + "<request method=\"GET\" url=\"{url}/tickets\"/>", 34, OPERATION_2 + "/request"),
				arguments("a second body of a response", "          </body>",
						"          </body><body contentType=\"text/plain\"/>", 22, RESPONSE_1 + "/body"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("unexpectedTexts")
	void checkGivesUnexpectedTextWithItsLineAndPathWhenAnElementWithoutATextHasOne(String form, String part,
			String changed, int line, String path) {
		assertThat(errorsOf(example(part, changed))).containsExactly(new Found(line, path, "unexpected-text"));
	}

	/** A text of spaces and line breaks between the child elements is not a text of the element. */
	static Stream<Arguments> unexpectedTexts() {
		return Stream.of(
				arguments("a text in an error condition", "<errorIf contains=\"Invalid session\"/>",
						"<errorIf contains=\"Invalid session\">yes</errorIf>", 24, RESPONSE_1 + "/errorIf[2]"),
				arguments("a text in the config", "  <config>", "  <config>urls", 3, "/invoker/config"),
				arguments("a text in a request", REQUEST_2, REQUEST_2 + "POST", 29, OPERATION_2 + "/request"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidValues")
	void checkGivesInvalidValueWithItsLineAndPathWhenAValueIsOutsideItsTypeFormatOrFixedList(String form, String part,
			String changed, int line, String path) {
		assertThat(errorsOf(example(part, changed))).containsExactly(new Found(line, path, "invalid-value"));
	}

	static Stream<Arguments> invalidValues() {
		String subject = "<field name=\"subject\" type=\"string\" required=\"true\"/>";
		return Stream.of(
				arguments("a format version other than 1", "<invoker formatVersion=\"1\">",
						"<invoker formatVersion=\"2\">", 1, "/invoker/@formatVersion"),
				arguments("an access outside its fixed list", ITEM_2,
						"    <item name=\"apiKey\" access=\"hidden\" required=\"true\"/>", 5,
						"/invoker/config/item[2]/@access"),
				arguments("a required flag that is no boolean",
						"    <item name=\"url\" access=\"public\" required=\"true\">",
						"    <item name=\"url\" access=\"public\" required=\"yes\">", 4,
						"/invoker/config/item[1]/@required"),
				arguments("a method outside its fixed list", "method=\"POST\"", "method=\"FETCH\"", 29,
						OPERATION_2 + "/request/@method"),
				arguments("a place outside its fixed list", REQUEST_2,
						REQUEST_2 + "<params><param name=\"draft\" in=\"cookie\"/></params>", 29,
						OPERATION_2 + "/request/params/param[1]/@in"),
				arguments("a style outside its fixed list", REQUEST_2,
						REQUEST_2 + "<params><param name=\"ids\" in=\"query\" type=\"array\" style=\"tabDelimited\">"
								+ "<items type=\"integer\"/></param></params>",
						29, OPERATION_2 + "/request/params/param[1]/@style"),
				arguments("a type outside its fixed list", subject,
						"<field name=\"subject\" type=\"text\" required=\"true\"/>", 31,
						OPERATION_2 + "/request/body/field[1]/@type"),
				arguments("a format of another type", subject,
						"<field name=\"subject\" type=\"string\" format=\"int64\" required=\"true\"/>", 31,
						OPERATION_2 + "/request/body/field[1]/@format"),
				arguments("the format password, which the format leaves out", subject,
						"<field name=\"subject\" type=\"string\" format=\"password\" required=\"true\"/>", 31,
						OPERATION_2 + "/request/body/field[1]/@format"),
				arguments("a body type outside its fixed list", REQUEST_2_BODY,
						"\n        <body contentType=\"application/json\" type=\"string\">", 30,
						OPERATION_2 + "/request/body/@type"),
				arguments("a graphql flag that is no boolean", REQUEST_2_BODY,
						"\n        <body contentType=\"application/json\" graphql=\"yes\">", 30,
						OPERATION_2 + "/request/body/@graphql"),
				arguments("an exists flag that is no boolean", "exists=\"true\"", "exists=\"maybe\"", 23,
						RESPONSE_1 + "/errorIf[1]/@exists"),
				arguments("a default value that is no integer", "format=\"int64\">1</param>",
						"format=\"int64\">one</param>", 11, OPERATION_1 + "/request/params/param[1]"),
				arguments("a default value outside the range of int64", "format=\"int64\">1</param>",
						"format=\"int64\">9223372036854775808</param>", 11, OPERATION_1 + "/request/params/param[1]"),
				arguments("a default value that is no whole number", "<field name=\"priority\" type=\"integer\">3</field>",
						"<field name=\"priority\" type=\"integer\">3.5</field>", 32,
						OPERATION_2 + "/request/body/field[2]"));
	}

	/** The name has 1 to 100 characters and no control character; a character reference gives 1 character. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidNames")
	void checkGivesInvalidValueAtTheNameWhenTheNameIsEmptyLongerThan100CharactersOrHasAControlCharacter(String form,
			String name) {
		String file = example("<name>Example Desk</name>", "<name>" + name + "</name>");

		assertThat(errorsOf(file)).containsExactly(new Found(2, "/invoker/name", "invalid-value"));
	}

	static Stream<Arguments> invalidNames() {
		return Stream.of(
				arguments("an empty name", ""),
				arguments("101 characters", "x".repeat(101)),
				arguments("a tab", "Example&#9;Desk"),
				arguments("a line break", "Example&#10;Desk"),
				arguments("the control character DEL", "Example&#127;Desk"),
				arguments("the control character NEL", "Example&#133;Desk"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("duplicateValues")
	void checkGivesDuplicateValueAtTheSecondElementWhenTwoElementsOnOneLevelHaveTheSameNameIdOrStatus(String form,
			String part, String changed, int line, String path) {
		assertThat(errorsOf(example(part, changed))).containsExactly(new Found(line, path, "duplicate-value"));
	}

	/** A header name is not case-sensitive, so 2 header names that differ only in case are equal. */
	static Stream<Arguments> duplicateValues() {
		String priority = "<field name=\"priority\" type=\"integer\">3</field>";
		return Stream.of(
				arguments("2 items with 1 name", ITEM_2, ITEM_2 + "<item name=\"apiKey\" access=\"private\"/>", 5,
						"/invoker/config/item[3]/@name"),
				arguments("2 operations with 1 ID", OPERATION_2_TAG,
						"    <operation id=\"getTicket\" name=\"Create a ticket\">", 28, OPERATION_2 + "/@id"),
				arguments("2 responses with 1 status", "        <response status=\"201\"/>",
						"        <response status=\"201\"/><response status=\"201\"/>", 36,
						OPERATION_2 + "/responses/response[2]/@status"),
				arguments("2 parameters with 1 name", REQUEST_2,
						REQUEST_2 + "<params><param name=\"draft\" in=\"query\"/><param name=\"draft\" in=\"query\"/></params>",
						29, OPERATION_2 + "/request/params/param[2]/@name"),
				arguments("2 headers whose names differ only in case",
						"          <header name=\"X-Api-Key\">{apiKey}</header>",
						"          <header name=\"X-Api-Key\">{apiKey}</header><header name=\"x-api-key\"/>", 14,
						OPERATION_1 + "/request/headers/header[2]/@name"),
				arguments("2 fields with 1 name in 1 body", priority,
						priority + "<field name=\"priority\" type=\"string\"/>", 32,
						OPERATION_2 + "/request/body/field[3]/@name"));
	}

	/**
	 * The indexed fields of an XML array are repeated elements, so they can have 1 name: the names of indexed fields
	 * are not compared. The array is on the line 33, and its 2 indexed fields on the lines 34 and 35.
	 */
	@Test
	void checkGivesNoErrorWhenTwoIndexedFieldsOfAnXmlArrayHaveTheSameName() {
		String file = InvokerCheckRun
			.withRequestBody(xmlBodyWithFiles("<field name=\"p:file\" index=\"1\" type=\"string\"/>"));

		assertThat(errorsOf(file)).isEmpty();
	}

	/**
	 * Only the fields without an index must have different names, so a field without an index can have the name of an
	 * indexed field. In an array, it is no indexed field, which is the only error.
	 */
	@Test
	void checkGivesNoDuplicateValueButMissingIndexWhenAnIndexedFieldAndAFieldWithoutAnIndexOfAnArrayHaveOneName() {
		String file = InvokerCheckRun.withRequestBody(xmlBodyWithFiles("<field name=\"p:file\" type=\"string\"/>"));

		assertThat(errorsOf(file)).containsExactly(
				new Found(35, OPERATION_2 + "/request/body/field[1]/field[2]/field[2]", "missing-index"));
	}

	/** Both errors are on the line of the root element. */
	@Test
	void checkGivesBothErrorsWhenTheRootHasAnUnknownAttributeAndNoName() {
		String file = example("<invoker formatVersion=\"1\">", "<invoker formatVersion=\"1\" color=\"blue\">")
			.replace("  <name>Example Desk</name>\n", "");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(new Found(1, "/invoker/@color", "unknown-attribute"),
				new Found(1, "/invoker/name", "missing-element"));
	}

	@Test
	void checkGivesBothErrorsWhenEachOfTwoOperationsHasOneError() {
		String file = example("method=\"GET\"", "method=\"FETCH\"").replace(OPERATION_2_TAG,
				"    <operation id=\"createTicket\" name=\"Create a ticket\" color=\"blue\">");

		assertThat(errorsOf(file)).containsExactly(
				new Found(9, OPERATION_1 + "/request/@method", "invalid-value"),
				new Found(28, OPERATION_2 + "/@color", "unknown-attribute"));
	}

	/** Each unknown element is on its own line, from the line 2. */
	@ParameterizedTest(name = "{0} errors")
	@ValueSource(ints = { 100, 101, 150 })
	void checkGivesTheFirst100ErrorsInTheOrderOfTheFileWhenTheFileHas100OrMore(int count) {
		String file = example("<invoker formatVersion=\"1\">",
				"<invoker formatVersion=\"1\">" + "\n  <extra/>".repeat(count));

		List<Found> expected = IntStream.rangeClosed(2, 101)
			.mapToObj(line -> new Found(line, "/invoker/extra", "unknown-element"))
			.toList();
		assertThat(errorsOf(file)).containsExactlyElementsOf(expected);
	}

	/** The structure accepts a step without a name, an item with a lifetime and a private item with a text. */
	@Test
	void checkGivesNoErrorWhenTheFileHasAuthenticationStepsWithoutAName() {
		assertThat(errorsOf(InvokerFiles.authenticationExample())).isEmpty();
	}

	/** Only the name of an authentication step is optional: an operation of the operations still needs its name. */
	@Test
	void checkGivesMissingAttributeAtTheNameWhenAnOperationHasNoNameInAFileWithAuthenticationSteps() {
		String file = authenticationExample("    <operation id=\"getUsers\" name=\"Get users\">",
				"    <operation id=\"getUsers\">");

		assertThat(errorsOf(file))
			.containsExactly(new Found(30, "/invoker/operations/operation[1]/@name", "missing-attribute"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("authenticationStructureErrors")
	void checkGivesTheErrorWithItsLineAndPathWhenTheAuthenticationOrAnItemBreaksTheStructure(String form,
			String part, String changed, Found error) {
		assertThat(errorsOf(authenticationExample(part, changed))).containsExactly(error);
	}

	static Stream<Arguments> authenticationStructureErrors() {
		String steps = InvokerFiles.authenticationExample()
			.substring(InvokerFiles.authenticationExample().indexOf("  <authentication>"),
					InvokerFiles.authenticationExample().indexOf("  <operations"));
		return Stream.of(
				arguments("an unknown attribute of the second step", STEP_2_TAG,
						"    <operation id=\"method-B\" color=\"blue\">",
						new Found(21, AUTHENTICATION + "/operation[2]/@color", "unknown-attribute")),
				arguments("an unknown child of the first step", STEP_1_TAG, STEP_1_TAG + "<summary>Login</summary>",
						new Found(12, AUTHENTICATION + "/operation[1]/summary", "unknown-element")),
				arguments("2 steps with 1 ID", STEP_2_TAG, "    <operation id=\"method-A\">",
						new Found(21, AUTHENTICATION + "/operation[2]/@id", "duplicate-value")),
				arguments("an authentication without a step", steps, "  <authentication/>\n",
						new Found(11, AUTHENTICATION + "/operation", "missing-element")),
				arguments("a second authentication", "  </authentication>",
						"  </authentication><authentication><operation id=\"method-C\">"
								+ "<request method=\"GET\" url=\"{url}/ping\"/><responses/></operation></authentication>",
						new Found(28, AUTHENTICATION, "repeated-element")),
				arguments("an encode outside its fixed list",
						"    <item name=\"sessionID\" access=\"private\">",
						"    <item name=\"sessionID\" access=\"private\" encode=\"base32\">",
						new Found(7, "/invoker/config/item[4]/@encode", "invalid-value")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("paginationsOutsideAnOperation")
	void checkGivesUnknownElementAtThePaginationWhenThePaginationIsOutsideAnOperationOfTheOperations(String form,
			String file, Found error) {
		assertThat(errorsOf(file)).containsExactly(error);
	}

	static Stream<Arguments> paginationsOutsideAnOperation() {
		return Stream.of(
				arguments("a pagination in the first authentication step",
						authenticationExample(STEP_1_TAG, STEP_1_TAG + PAGE_PAGINATION),
						new Found(12, AUTHENTICATION + "/operation[1]/pagination", "unknown-element")),
				arguments("a pagination in a request", example(REQUEST_2, REQUEST_2 + PAGE_PAGINATION),
						new Found(29, OPERATION_2 + "/request/pagination", "unknown-element")),
				arguments("a pagination in the operations",
						example(OPERATIONS_TAG, OPERATIONS_TAG + PAGE_PAGINATION),
						new Found(7, "/invoker/operations/pagination", "unknown-element")),
				arguments("a pagination in a response", example("        <response status=\"201\"/>",
						"        <response status=\"201\">" + PAGE_PAGINATION + "</response>"),
						new Found(36, OPERATION_2 + "/responses/response[1]/pagination", "unknown-element")));
	}

	/**
	 * The pagination of the operation {@code getUsers} on the line 30 is at its place, so only the pagination of the
	 * step {@code method-A} on the line 12 is an error. A pagination of the paging kind {@code link} needs no target.
	 */
	@Test
	void checkGivesUnknownElementOnlyAtTheStepPaginationWhenAStepAndAnOperationOfTheOperationsHaveAPagination() {
		String linkPagination = "<pagination kind=\"link\" next=\"header.$.link.next\" items=\"body.$\"/>";
		String getUsersTag = "    <operation id=\"getUsers\" name=\"Get users\">";
		String file = InvokerCheckRun.changed(authenticationExample(STEP_1_TAG, STEP_1_TAG + linkPagination),
				getUsersTag, getUsersTag + linkPagination);

		assertThat(errorsOf(file))
			.containsExactly(new Found(12, AUTHENTICATION + "/operation[1]/pagination", "unknown-element"));
	}

	/** The second pagination is on the line 30, after the first on the line 29. */
	@Test
	void checkGivesRepeatedElementAtTheSecondPaginationWhenAnOperationHasTwoPaginations() {
		String file = example(OPERATION_2_TAG,
				OPERATION_2_TAG + "\n      " + PAGE_PAGINATION + "\n      " + PAGE_PAGINATION);

		assertThat(errorsOf(file)).containsExactly(new Found(30, PAGINATION_2, "repeated-element"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "scroll", "OFFSET", "Page", "" })
	void checkGivesInvalidValueAtTheKindWhenTheKindIsNotAPagingKind(String kind) {
		String file = example(OPERATION_2_TAG,
				OPERATION_2_TAG + PAGE_PAGINATION.replace("kind=\"page\"", "kind=\"" + kind + "\""));

		assertThat(errorsOf(file)).containsExactly(new Found(28, PAGINATION_2 + "/@kind", "invalid-value"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("paginationsWithoutKindOrItems")
	void checkGivesMissingAttributeAtTheKindOrTheItemsWhenThePaginationHasNoKindOrNoItems(String form,
			String pagination, List<Found> expected) {
		String file = example(OPERATION_2_TAG, OPERATION_2_TAG + pagination);

		assertThat(errorsOf(file)).containsExactlyInAnyOrderElementsOf(expected);
	}

	/** The name {@code type} is not the name of the paging kind, so it is an unknown attribute. */
	static Stream<Arguments> paginationsWithoutKindOrItems() {
		Found kind = new Found(28, PAGINATION_2 + "/@kind", "missing-attribute");
		Found items = new Found(28, PAGINATION_2 + "/@items", "missing-attribute");
		return Stream.of(
				arguments("no kind", PAGE_PAGINATION.replace("kind=\"page\" ", ""), List.of(kind)),
				arguments("no items", PAGE_PAGINATION.replace(" items=\"body.$\"", ""), List.of(items)),
				arguments("no kind and no items", "<pagination param=\"page\"/>", List.of(kind, items)),
				arguments("the paging kind in the attribute type", PAGE_PAGINATION.replace("kind=", "type="),
						List.of(kind, new Found(28, PAGINATION_2 + "/@type", "unknown-attribute"))));
	}

	private List<Found> errorsOf(String file) {
		return check.check(file.getBytes(StandardCharsets.UTF_8)).errors().stream()
			.map(error -> new Found(error.line(), error.path(), error.code().code()))
			.toList();
	}

	/** The example file with 1 part changed; the part occurs 1 time in the example file. */
	private static String example(String part, String changed) {
		String example = InvokerFiles.example();
		assertThat(example).as("the example").containsOnlyOnce(part);
		return example.replace(part, changed);
	}

	/** The example file of the authentication with 1 part changed; the part occurs 1 time in that file. */
	private static String authenticationExample(String part, String changed) {
		String example = InvokerFiles.authenticationExample();
		assertThat(example).as("the example of the authentication").containsOnlyOnce(part);
		return example.replace(part, changed);
	}

	/**
	 * An XML body for the body of the second request, from the line 30: the root element with its namespace, and on
	 * the line 33 an array field {@code p:files} with items, whose first indexed field {@code p:file} with the index 0
	 * is on the line 34 and the second field on the line 35.
	 *
	 * @param secondField the second field of the array
	 */
	private static String xmlBodyWithFiles(String secondField) {
		return """
				        <body contentType="application/xml">
				          <field name="p:receipt" type="object">
				            <field name="@xmlns:p" type="string">urn:example:desk</field>
				            <field name="p:files" type="array">
				              <field name="p:file" index="0" type="string"/>
				              %s
				              <items type="string"/>
				            </field>
				          </field>
				        </body>""".formatted(secondField);
	}

	/** The example file without the lines from the first to the last, counted from 1. */
	private static String exampleWithoutLines(int firstLine, int lastLine) {
		List<String> lines = new ArrayList<>(InvokerFiles.example().lines().toList());
		lines.subList(firstLine - 1, lastLine).clear();
		return String.join("\n", lines) + "\n";
	}

	/**
	 * An error of the check result with its error code as the check result gives it.
	 *
	 * @param line the line number of the error
	 * @param path the element path of the error
	 * @param code the error code
	 */
	private record Found(int line, String path, String code) {

	}

}
