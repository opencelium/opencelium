package io.opencelium.core.invoker.rules;

import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;
import io.opencelium.execution.testsupport.fixture.HashCodes;

import static io.opencelium.core.invoker.check.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static io.opencelium.core.invoker.check.InvokerCheckRun.example;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check names each incorrect parameter of a request with its line number, its element path and its error code:
 * <ul>
 * <li>A path parameter is always required, so it has no {@code required="false"}.</li>
 * <li>The name of a path parameter has 1 to 100 characters. It starts with an ASCII letter and has only ASCII letters,
 * digits and {@code _}: no {@code -}, because a {@code :name} in a URL ends at the hyphen. The name of a query
 * parameter has no such rule. A path parameter with an incorrect name needs no {@code :name} in the URL, and a
 * {@code :name} that spells it names no path parameter.</li>
 * <li>Each path parameter with a correct name occurs as {@code :name} in the path of the URL of its request, and each
 * {@code :name} names a path parameter of the same request. The names are compared case-sensitively, and a query
 * parameter with the name does not count. Each path parameter that the URL does not name has its own error. A URL has
 * 1 such error, also when several of its {@code :name}s name no path parameter.</li>
 * <li>The path of the URL starts at the first {@code /} that is outside a placeholder and not a part of {@code //}, and
 * it ends at the first {@code ?} or at the end. So a colon of the scheme, of a user, of a port or after a placeholder
 * before the path is no {@code :name}, also when the placeholder holds a {@code /}.</li>
 * <li>A {@code :name} is a colon, an ASCII letter, and then the longest run of ASCII letters, digits and {@code _}. A
 * colon before another character, an escaped colon {@code \:} and a colon in a placeholder are plain text.</li>
 * <li>When the URL of a request has an incorrect placeholder, the path parameters of the request are not compared with
 * the URL. A placeholder that names no item does not stop the comparison.</li>
 * <li>An array parameter has {@code items}. Only an array parameter has the attributes {@code style} and
 * {@code explode}. The style of an array fits its place: {@code matrix}, {@code label} or {@code simple} for a path
 * parameter, and {@code form}, {@code spaceDelimited} or {@code pipeDelimited} for a query parameter.
 * {@code deepObject} fits no array.</li>
 * </ul>
 * Each test changes parts of the example file, so that the file has exactly the errors of those parts. An error in an
 * attribute has the path of the attribute, and an error of the parameter as a whole has the path of the parameter. The
 * errors are in the order of the file. Many path parameters whose names have 1 hash code do not make the check slow.
 */
class ParameterRulesTest {

	private static final String OPERATION_1 = "/invoker/operations/operation[1]";

	private static final String OPERATION_2 = "/invoker/operations/operation[2]";

	private static final String URL_1 = OPERATION_1 + "/request/@url";

	private static final String URL_2 = OPERATION_2 + "/request/@url";

	private static final String PARAM_1 = OPERATION_1 + "/request/params/param[1]";

	private static final String PARAM_2 = OPERATION_1 + "/request/params/param[2]";

	private static final String PARAM_3 = OPERATION_1 + "/request/params/param[3]";

	/** The request of the first operation, on the line 9; its URL names the path parameter {@code ticketId}. */
	private static final String REQUEST_1 = "      <request method=\"GET\" url=\"{url}/tickets/:ticketId\">";

	/** The request of the second operation, on the line 29; it has no parameter. */
	private static final String REQUEST_2 = "      <request method=\"POST\" url=\"{url}/tickets\">";

	/** The path parameter of the first request, on the line 11. */
	private static final String TICKET_ID = "          <param name=\"ticketId\" in=\"path\" type=\"integer\" "
			+ "format=\"int64\">1</param>";

	/** The path parameter of the first request with {@code required="false"}. */
	private static final String TICKET_ID_NOT_REQUIRED = TICKET_ID.replace("format=\"int64\">",
			"format=\"int64\" required=\"false\">");

	/** A correct path parameter {@code ticketId} without a type and a default value. */
	private static final String TICKET_ID_PARAM = "<param name=\"ticketId\" in=\"path\"/>";

	private static final String ITEM_2 = "    <item name=\"apiKey\" access=\"protected\" required=\"true\"/>";

	@Test
	void checkGivesPathParameterNotRequiredAtTheRequiredFlagWhenAPathParameterHasTheFlagFalse() {
		String file = example(TICKET_ID, TICKET_ID_NOT_REQUIRED);

		assertThat(errorsOf(file))
			.containsExactly(new Found(11, PARAM_1 + "/@required", "path-parameter-not-required"));
	}

	/**
	 * The flag {@code true}, no flag, and the flag {@code false} of a query parameter are correct, so only the third
	 * path parameter has an error.
	 */
	@Test
	void checkGivesPathParameterNotRequiredOnlyAtTheFalseFlagWhenTheOtherParametersAreRequiredOrHaveNoFlag() {
		String file = changed(
				params1("<param name=\"ticketId\" in=\"path\" required=\"true\"/>",
						"<param name=\"noteId\" in=\"path\"/>",
						"<param name=\"lineId\" in=\"path\" required=\"false\"/>",
						"<param name=\"page\" in=\"query\" required=\"false\"/>"),
				REQUEST_1, request1("{url}/tickets/:ticketId/notes/:noteId/lines/:lineId"));

		assertThat(errorsOf(file))
			.containsExactly(new Found(11, PARAM_3 + "/@required", "path-parameter-not-required"));
	}

	/**
	 * The second path parameter is not in the URL. An incorrect name has only its own error, so the parameter has no
	 * error for the URL.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectPathParameterNames")
	void checkGivesOnlyInvalidPathParameterNameAtTheNameWhenTheNameOfAPathParameterBreaksTheRule(String form,
			String name) {
		String file = withoutTestOperation(
				example(TICKET_ID, TICKET_ID + "<param name=\"" + name + "\" in=\"path\"/>"));

		assertThat(errorsOf(file)).containsExactly(new Found(11, PARAM_2 + "/@name", "invalid-path-parameter-name"));
	}

	static Stream<Arguments> incorrectPathParameterNames() {
		return Stream.of(
				arguments("an empty name", ""),
				arguments("101 characters", "a".repeat(101)),
				arguments("a digit at the start", "2ndTicket"),
				arguments("an underscore at the start", "_ticket"),
				arguments("a hyphen at the start", "-ticket"),
				arguments("a hyphen", "ticket-id"),
				arguments("a dot", "ticket.id"),
				arguments("a space", "ticket id"),
				arguments("a letter outside ASCII", "tickétId"));
	}

	/**
	 * The URL names the path parameter with the incorrect name. An incorrect name is no name of a path parameter, so
	 * the {@code :name} that the URL reads names no path parameter: with a hyphen the URL reads {@code :ticket}, and
	 * with 101 letters it reads the whole name. The parameter with the correct name is in the URL.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectNamesInTheUrl")
	void checkGivesUnknownPathParameterAndInvalidPathParameterNameWhenTheUrlSpellsAnIncorrectName(String form,
			String name) {
		String file = changed(params1(TICKET_ID_PARAM, "<param name=\"" + name + "\" in=\"path\"/>"), REQUEST_1,
				request1("{url}/tickets/:ticketId/:" + name));

		assertThat(errorsOf(file)).containsExactly(new Found(9, URL_1, "unknown-path-parameter"),
				new Found(11, PARAM_2 + "/@name", "invalid-path-parameter-name"));
	}

	static Stream<Arguments> incorrectNamesInTheUrl() {
		return Stream.of(
				arguments("a hyphen", "ticket-id"),
				arguments("101 letters", "a".repeat(101)));
	}

	/**
	 * The first path parameter has a correct name and the URL names it, and the query parameter {@code page-size} has a
	 * hyphen, so only the third parameter has an error.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("correctPathParameterNames")
	void checkGivesInvalidPathParameterNameOnlyAtTheIncorrectNameWhenTheOtherNamesAreCorrectOrOfAQueryParameter(
			String form, String name) {
		String file = changed(
				params1("<param name=\"" + name + "\" in=\"path\"/>", "<param name=\"page-size\" in=\"query\"/>",
						"<param name=\"ticket-id\" in=\"path\"/>"),
				REQUEST_1, request1("{url}/tickets/:" + name));

		assertThat(errorsOf(file)).containsExactly(new Found(11, PARAM_3 + "/@name", "invalid-path-parameter-name"));
	}

	static Stream<Arguments> correctPathParameterNames() {
		return Stream.of(
				arguments("1 letter", "x"),
				arguments("100 characters", "a".repeat(100)),
				arguments("an underscore and a digit", "ticket_Id2"),
				arguments("upper case letters", "TICKET"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithoutTheName")
	void checkGivesPathParameterNotInUrlAtTheParameterWhenThePathOfTheUrlHasNoColonNameForIt(String form, String url) {
		String file = example(REQUEST_1, request1(url));

		assertThat(errorsOf(file)).containsExactly(new Found(11, PARAM_1, "path-parameter-not-in-url"));
	}

	static Stream<Arguments> urlsWithoutTheName() {
		return Stream.of(
				arguments("no :name", "{url}/tickets"),
				arguments("the name without a colon", "{url}/tickets/ticketId"),
				arguments("an escaped colon before the name", "{url}/tickets/\\:ticketId"),
				arguments("the name as the password of a user before the host",
						"http://desk:ticketId@desk.example.com/tickets"),
				arguments("the name between a placeholder and the path", "{url}:ticketId/tickets"));
	}

	/**
	 * The placeholder names an item, so the URL has no other error. A colon in a placeholder is no {@code :name}, and a
	 * {@code /} in a placeholder does not start the path, so the {@code :ticketId} after the placeholder is before the
	 * path.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("placeholdersAroundTheName")
	void checkGivesPathParameterNotInUrlAtTheParameterWhenTheNameIsInAPlaceholderOrBeforeThePath(String form,
			String item, String url) {
		String file = changed(example(ITEM_2, ITEM_2 + "<item name=\"" + item + "\" access=\"public\"/>"), REQUEST_1,
				request1(url));

		assertThat(errorsOf(file)).containsExactly(new Found(11, PARAM_1, "path-parameter-not-in-url"));
	}

	static Stream<Arguments> placeholdersAroundTheName() {
		return Stream.of(
				arguments("the name in a placeholder in the path", "ticket:ticketId",
						"{url}/tickets/{ticket:ticketId}"),
				arguments("the name after a placeholder with a slash, before the path", "a/b",
						"{a/b}:ticketId/tickets"));
	}

	/** Each path parameter is compared with the URL, so each one that the URL does not name has an error. */
	@Test
	void checkGivesPathParameterNotInUrlAtEachParameterInTheOrderOfTheFileWhenTheUrlNamesNeitherOfTwoParameters() {
		String file = withoutTestOperation(example(TICKET_ID, "          " + TICKET_ID_PARAM
				+ "\n          <param name=\"noteId\" in=\"path\"/>\n          <param name=\"lineId\" in=\"path\"/>"));

		assertThat(errorsOf(file)).containsExactly(new Found(12, PARAM_2, "path-parameter-not-in-url"),
				new Found(13, PARAM_3, "path-parameter-not-in-url"));
	}

	/** The path of the URL ends at the {@code ?}, so the {@code :ticketId} after it is not in the path. */
	@Test
	void checkGivesPathParameterNotInUrlAfterTheErrorOfTheUrlWhenTheNameIsInTheQueryString() {
		String file = example(REQUEST_1, request1("{url}/tickets?id=:ticketId"));

		assertThat(errorsOf(file)).containsExactly(new Found(9, URL_1, "query-in-url"),
				new Found(11, PARAM_1, "path-parameter-not-in-url"));
	}

	/** The URL of the first request names {@code ticketId}, but the parameter belongs to the second request. */
	@Test
	void checkGivesPathParameterNotInUrlAtTheParameterWhenOnlyTheUrlOfAnotherRequestHasTheName() {
		String file = example(REQUEST_2, REQUEST_2 + "<params>" + TICKET_ID_PARAM + "</params>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(29, OPERATION_2 + "/request/params/param[1]", "path-parameter-not-in-url"));
	}

	/** The second request has no parameter. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithUnknownNames")
	void checkGivesUnknownPathParameterAtTheUrlWhenAColonNameNamesNoPathParameterOfTheRequest(String form,
			String url) {
		String file = example(REQUEST_2, request2(url));

		assertThat(errorsOf(file)).containsExactly(new Found(29, URL_2, "unknown-path-parameter"));
	}

	static Stream<Arguments> urlsWithUnknownNames() {
		return Stream.of(
				arguments("the name of a path parameter of another request", "{url}/tickets/:ticketId"),
				arguments("2 names, 1 error", "{url}/tickets/:ticketId/notes/:noteId"),
				arguments("2 names with a hyphen between them, 1 error", "{url}/tickets/:from-:to"),
				arguments("an absolute URL with a port", "https://desk.example.com:8443/tickets/:ticketId"),
				arguments("a name before a dot", "{url}/tickets/:ticketId.json"),
				arguments("a name with an underscore and a digit", "{url}/tickets/:ticket_id2"),
				arguments("a name of 1 letter", "{url}/tickets/:t"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("requestsWithoutThePathParameter")
	void checkGivesUnknownPathParameterAtTheUrlWhenTheRequestHasNoPathParameterWithTheName(String form,
			String params) {
		String file = example(TICKET_ID, params);

		assertThat(errorsOf(file)).containsExactly(new Found(9, URL_1, "unknown-path-parameter"));
	}

	static Stream<Arguments> requestsWithoutThePathParameter() {
		return Stream.of(
				arguments("no parameter", ""),
				arguments("only a query parameter with the name",
						"          <param name=\"ticketId\" in=\"query\" type=\"integer\" format=\"int64\">1</param>"));
	}

	/**
	 * The hyphen ends the first name, so the URL names {@code from} and {@code to}: {@code to} names no path parameter,
	 * and the path parameter {@code from} is in the URL.
	 */
	@Test
	void checkGivesOnlyUnknownPathParameterAtTheUrlWhenAHyphenEndsANameOfAPathParameter() {
		String file = changed(params1("<param name=\"from\" in=\"path\"/>"), REQUEST_1,
				request1("{url}/tickets/:from-:to"));

		assertThat(errorsOf(file)).containsExactly(new Found(9, URL_1, "unknown-path-parameter"));
	}

	/**
	 * The name is the longest run of letters, digits and {@code _}, and the comparison is case-sensitive, so the URL
	 * names no path parameter and the path parameter {@code ticketId} is not in the URL.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("colonNamesThatDifferFromTheName")
	void checkGivesUnknownPathParameterAndPathParameterNotInUrlWhenTheColonNameDiffersFromTheName(String form,
			String url) {
		String file = example(REQUEST_1, request1(url));

		assertThat(errorsOf(file)).containsExactly(new Found(9, URL_1, "unknown-path-parameter"),
				new Found(11, PARAM_1, "path-parameter-not-in-url"));
	}

	static Stream<Arguments> colonNamesThatDifferFromTheName() {
		return Stream.of(
				arguments("a longer name", "{url}/tickets/:ticketId_v2"),
				arguments("the name in another case", "{url}/tickets/:ticketid"));
	}

	/**
	 * The URL of the first request names its path parameter in each form, so only the URL of the second request has an
	 * error.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsThatNameEachPathParameter")
	void checkGivesUnknownPathParameterOnlyAtTheOtherUrlWhenTheUrlNamesEachPathParameterOfItsRequest(String form,
			String url, String params) {
		String file = changed(params1(params), REQUEST_1, request1(url));
		file = changed(file, REQUEST_2, request2("{url}/tickets/:noteId"));

		assertThat(errorsOf(file)).containsExactly(new Found(29, URL_2, "unknown-path-parameter"));
	}

	static Stream<Arguments> urlsThatNameEachPathParameter() {
		return Stream.of(
				arguments("an absolute URL with a port", "https://desk.example.com:8443/tickets/:ticketId",
						TICKET_ID_PARAM),
				arguments("a user and a password before the host", "http://a:b@desk.example.com/tickets/:ticketId",
						TICKET_ID_PARAM),
				arguments("a colon after a placeholder before the path", "{url}:8443/tickets/:ticketId",
						TICKET_ID_PARAM),
				arguments("2 names with a hyphen between them", "{url}/tickets/:from-:to",
						"<param name=\"from\" in=\"path\"/><param name=\"to\" in=\"path\"/>"),
				arguments("a name before a dot", "{url}/tickets/:ticketId.json", TICKET_ID_PARAM),
				arguments("an escaped colon after the name", "{url}/tickets/:ticketId\\:close", TICKET_ID_PARAM),
				arguments("a colon before a character that is not an ASCII letter",
						"{url}/tickets/:ticketId/:1/:_a/:éa/:", TICKET_ID_PARAM));
	}

	/**
	 * The incorrect placeholder is the only error of the first URL, also with a path parameter that the URL does not
	 * name and a {@code :name} that names no path parameter. The second URL shows that the comparison runs.
	 */
	@Test
	void checkGivesOnlyInvalidPlaceholderAtTheUrlWhenTheUrlHasAnIncorrectPlaceholderAndAColonNameOfNoParameter() {
		String file = changed(example(REQUEST_1, request1("{url}/tickets/{api key}/:noteId")), REQUEST_2,
				request2("{url}/tickets/:noteId"));

		assertThat(errorsOf(file)).containsExactly(new Found(9, URL_1, "invalid-placeholder"),
				new Found(29, URL_2, "unknown-path-parameter"));
	}

	/**
	 * A step reference is the only error of the first URL: its end depends on the quotes of its path, so the colon in
	 * its quoted name and the {@code :name} after it are not compared with the path parameters. The second URL shows
	 * that the comparison runs.
	 */
	@Test
	void checkGivesOnlyStepReferenceNotAllowedAtTheUrlWhenTheUrlHasAStepReferenceAndAColonNameOfNoParameter() {
		String file = changed(example(REQUEST_1, request1("{url}/tickets/{#login.body.$['}:x']}/:noteId")), REQUEST_2,
				request2("{url}/tickets/:noteId"));

		assertThat(errorsOf(file)).containsExactly(new Found(9, URL_1, "step-reference-not-allowed"),
				new Found(29, URL_2, "unknown-path-parameter"));
	}

	@Test
	void checkGivesTheErrorsOfThePathParametersWhenTheUrlHasAPlaceholderThatNamesNoItem() {
		String file = example(REQUEST_1, request1("{host}/tickets/:noteId"));

		List<Found> errors = errorsOf(file);

		assertThat(errors).containsExactlyInAnyOrder(new Found(9, URL_1, "unknown-item"),
				new Found(9, URL_1, "unknown-path-parameter"), new Found(11, PARAM_1, "path-parameter-not-in-url"));
		assertThat(errors).last().isEqualTo(new Found(11, PARAM_1, "path-parameter-not-in-url"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("arraysWithoutItems")
	void checkGivesMissingItemsAtTheParameterWhenAnArrayParameterHasNoItems(String form, String params, String path) {
		assertThat(errorsOf(params1(params))).containsExactly(new Found(11, path, "missing-items"));
	}

	static Stream<Arguments> arraysWithoutItems() {
		return Stream.of(
				arguments("a path parameter", "<param name=\"ticketId\" in=\"path\" type=\"array\"/>", PARAM_1),
				arguments("a query parameter", TICKET_ID_PARAM + "<param name=\"ids\" in=\"query\" type=\"array\"/>",
						PARAM_2),
				arguments("a query parameter with a style and explode",
						TICKET_ID_PARAM
								+ "<param name=\"ids\" in=\"query\" type=\"array\" style=\"form\" explode=\"true\"/>",
						PARAM_2));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("arrayOptionsOfOtherTypes")
	void checkGivesArrayOptionNotAllowedAtTheAttributeWhenAParameterThatIsNoArrayHasStyleOrExplode(String form,
			String params, String path) {
		assertThat(errorsOf(params1(params))).containsExactly(new Found(11, path, "array-option-not-allowed"));
	}

	static Stream<Arguments> arrayOptionsOfOtherTypes() {
		return Stream.of(
				arguments("a style of a string query parameter",
						TICKET_ID_PARAM + "<param name=\"state\" in=\"query\" type=\"string\" style=\"form\"/>",
						PARAM_2 + "/@style"),
				arguments("a style of a query parameter without a type",
						TICKET_ID_PARAM + "<param name=\"state\" in=\"query\" style=\"pipeDelimited\"/>",
						PARAM_2 + "/@style"),
				arguments("a style of an integer path parameter",
						"<param name=\"ticketId\" in=\"path\" type=\"integer\" style=\"simple\"/>",
						PARAM_1 + "/@style"),
				arguments("a style of an object query parameter",
						TICKET_ID_PARAM + "<param name=\"filter\" in=\"query\" type=\"object\" style=\"deepObject\"/>",
						PARAM_2 + "/@style"),
				arguments("a style that fits no array, of a string query parameter",
						TICKET_ID_PARAM + "<param name=\"state\" in=\"query\" type=\"string\" style=\"deepObject\"/>",
						PARAM_2 + "/@style"),
				arguments("explode true of a boolean query parameter",
						TICKET_ID_PARAM + "<param name=\"open\" in=\"query\" type=\"boolean\" explode=\"true\"/>",
						PARAM_2 + "/@explode"),
				arguments("explode false of an integer path parameter",
						"<param name=\"ticketId\" in=\"path\" type=\"integer\" explode=\"false\"/>",
						PARAM_1 + "/@explode"),
				arguments("explode of a query parameter without a type",
						TICKET_ID_PARAM + "<param name=\"state\" in=\"query\" explode=\"true\"/>",
						PARAM_2 + "/@explode"));
	}

	/** The error of the style comes first, also when the file gives {@code explode} before {@code style}. */
	@Test
	void checkGivesArrayOptionNotAllowedAtTheStyleAndThenAtExplodeWhenAParameterThatIsNoArrayHasBoth() {
		String file = params1(TICKET_ID_PARAM,
				"<param name=\"state\" in=\"query\" type=\"string\" explode=\"true\" style=\"form\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(11, PARAM_2 + "/@style", "array-option-not-allowed"),
				new Found(11, PARAM_2 + "/@explode", "array-option-not-allowed"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "form", "spaceDelimited", "pipeDelimited", "deepObject" })
	void checkGivesInvalidStyleAtTheStyleWhenAPathArrayParameterHasAStyleThatDoesNotFitAPath(String style) {
		String file = params1(
				"<param name=\"ticketId\" in=\"path\" type=\"array\" style=\"" + style + "\"><items type=\"integer\"/>"
						+ "</param>");

		assertThat(errorsOf(file)).containsExactly(new Found(11, PARAM_1 + "/@style", "invalid-style"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "matrix", "label", "simple", "deepObject" })
	void checkGivesInvalidStyleAtTheStyleWhenAQueryArrayParameterHasAStyleThatDoesNotFitAQuery(String style) {
		String file = params1(TICKET_ID_PARAM,
				"<param name=\"ids\" in=\"query\" type=\"array\" style=\"" + style + "\"><items type=\"integer\"/>"
						+ "</param>");

		assertThat(errorsOf(file)).containsExactly(new Found(11, PARAM_2 + "/@style", "invalid-style"));
	}

	/** The 3 cases give each of the 6 styles that fit an array once, so only the third parameter has an error. */
	@ParameterizedTest(name = "path {0}, query {1}")
	@CsvSource({ "matrix, form", "label, spaceDelimited", "simple, pipeDelimited" })
	void checkGivesInvalidStyleOnlyAtTheDeepObjectStyleWhenTheOtherArrayParametersHaveAStyleThatFitsTheirPlace(
			String pathStyle, String queryStyle) {
		String file = params1(
				"<param name=\"ticketId\" in=\"path\" type=\"array\" style=\"" + pathStyle + "\" explode=\"true\">"
						+ "<items type=\"integer\"/></param>",
				"<param name=\"ids\" in=\"query\" type=\"array\" style=\"" + queryStyle + "\" explode=\"false\">"
						+ "<items type=\"integer\"/></param>",
				"<param name=\"tags\" in=\"query\" type=\"array\" style=\"deepObject\"><items type=\"string\"/>"
						+ "</param>");

		assertThat(errorsOf(file)).containsExactly(new Found(11, PARAM_3 + "/@style", "invalid-style"));
	}

	/** The path parameter of the first request is before the parameter of the second request in the file. */
	@Test
	void checkGivesBothErrorsInTheOrderOfTheFileWhenTwoRequestsHaveAnIncorrectParameter() {
		String file = changed(example(TICKET_ID, TICKET_ID_NOT_REQUIRED), REQUEST_2,
				REQUEST_2 + "<params><param name=\"ids\" in=\"query\" type=\"array\"/></params>");

		assertThat(errorsOf(file)).containsExactly(
				new Found(11, PARAM_1 + "/@required", "path-parameter-not-required"),
				new Found(29, OPERATION_2 + "/request/params/param[1]", "missing-items"));
	}

	/** The time includes the read of the file, which has about 10 MB. */
	@Test
	void checkEndsInAShortTimeWhenManyPathParametersHaveOneHashCode() {
		List<String> names = HashCodes.textsWithOneHashCode(131_072).toList();
		String file = changed(
				params1(names.stream().map(name -> "<param name=\"" + name + "\" in=\"path\"/>").toArray(String[]::new)),
				REQUEST_1, request1("{url}/:" + String.join("/:", names)));

		List<Found> errors = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> errorsOf(file));

		assertThat(errors).isEmpty();
	}

	/**
	 * The example file without a test operation, with the parameters in place of the path parameter of the first
	 * request, on the line 11.
	 */
	private static String params1(String... params) {
		return withoutTestOperation(example(TICKET_ID, "          " + String.join("", params)));
	}

	/**
	 * The file without the attribute {@code test}, so that no request is the request of the test operation: a required
	 * parameter without a default value is then correct, and each error comes from the rules of the parameters.
	 */
	private static String withoutTestOperation(String file) {
		return changed(file, "  <operations test=\"getTicket\">", "  <operations>");
	}

	/** The request of the first operation with another URL. */
	private static String request1(String url) {
		return "      <request method=\"GET\" url=\"" + url + "\">";
	}

	/** The request of the second operation with another URL. */
	private static String request2(String url) {
		return "      <request method=\"POST\" url=\"" + url + "\">";
	}

}
