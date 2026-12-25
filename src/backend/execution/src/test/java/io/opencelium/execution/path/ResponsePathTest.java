package io.opencelium.execution.path;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Response;
import io.opencelium.execution.path.ReadableResponse.Existence;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A path of the invoker format finds the values of a received response, and the error conditions of the responses of an
 * operation tell if the response is an error.
 * <p>
 * A path {@code body.$} reads the body only when the header {@code Content-Type}, whose name is not case-sensitive, is a
 * JSON media type: {@code application/json} or a {@code +json} subtype, not case-sensitive, with or without parameters.
 * The body must also be JSON with a nesting depth of 1000 levels or less; the outer object or array is the first level.
 * For an XML body, a text body, a body that is not JSON and a deeper body, the path finds no value. A path
 * {@code header.$} reads the headers with names that are not case-sensitive, and the values of 1 header are 1 text with
 * {@code ", "} between them. {@code header.$.cookies} gives the {@code name=value} part of each header
 * {@code Set-Cookie} with {@code "; "} between them, and {@code header.$.cookies.NAME} gives the value of 1 cookie.
 * {@code header.$.link.NAME} gives the URL of the link with the relation type {@code NAME} in the headers {@code Link},
 * as the server sent it, and {@code header.$.link} gives the text of these headers. An incorrect part of the header is
 * no link.
 * <p>
 * A JSON string gives its text, a number or a boolean its JSON text, and an object or an array its compact JSON text. A
 * JSON null is no value. A path that can name more than 1 place gives each value that it finds, without the nulls.
 * <p>
 * The response of the operation that applies to a status code is the one with the exact status code, else the one with
 * the range of its class, for example {@code 2XX}, else {@code default}. An error condition of it applies: with
 * {@code exists="true"} when the path finds a value, with {@code exists="false"} when it finds none, with {@code equals}
 * when a value at the path is the text in the same case, and with {@code contains} when a value at the path holds the
 * text, or without a path when the full body holds it, for each body kind. A path outside the dialect never applies.
 * <p>
 * When the body is not a JSON body, no condition with a path {@code body.$} applies, also not with
 * {@code exists="false"}: a body without a JSON media type, a body that does not parse, a body deeper than 1000 levels,
 * and an empty body. A condition with a path {@code header.$} and a {@code contains} without a path still apply to such
 * a response. With {@code exists="false"}, a path {@code body.$} of a JSON body without the value applies.
 * <p>
 * A path {@code body.$} reads a JSON body of 1 MB or less; a larger body is not a JSON body. A function of a path gives
 * its result as the value, and not its inputs. 1 evaluation of 1 path uses 128 MB of memory or less: at that limit it
 * stops, the path gives no result, and no condition on it applies, also not with {@code exists="false"}, as for a path
 * whose evaluation fails. With a deadline, an evaluation that does not end before it throws
 * {@link PathTimeLimitException}. The function {@code concat()} joins an object or an array with the text form of the
 * JVM, for example <code>{message=not found}</code>.
 */
class ResponsePathTest {

	/** The default threads of the evaluations, as the application makes them. */
	private static final EvaluationThreads EVALUATION_THREADS = new EvaluationThreads();

	private static final String CONTENT_TYPE = "Content-Type";

	private static final String JSON = "application/json";

	private static final ErrorCondition ERROR_EXISTS = new ErrorCondition("body.$.error", true, null, null);

	/** The largest nesting depth of a JSON body that a path reads. */
	private static final int MAX_DEPTH = 1000;

	/** The length of a long text in a body that a path still reads: 900,000 characters. */
	private static final int LONG_TEXT_LENGTH = 900_000;

	/** The largest JSON body that a path reads, in bytes: 1 MB. */
	private static final int MAX_JSON_BYTES = 1024 * 1024;

	/** More memory than the parse of a body of 1 MB and the last copy before the limit need together: 32 MB. */
	private static final long MEMORY_OF_THE_PARSE = 32L * 1024 * 1024;

	/** The longest time of 1 evaluation on a body with a long text at each level. */
	private static final Duration BOUNDED_EVALUATION = Duration.ofSeconds(10);

	@ParameterizedTest(name = "{0}")
	@MethodSource("jsonValues")
	void valuesGivesTheTextOfTheValueWhenABodyPathNamesAValueOfAJsonBody(String path, String body,
			List<String> expected) {
		assertEquals(expected, ResponsePath.values(InvokerPath.parse(path), json(body)));
	}

	static Stream<Arguments> jsonValues() {
		return Stream.of(arguments("body.$.error", "{\"error\": \"locked\"}", List.of("locked")),
				arguments("body.$.code", "{\"code\": 42}", List.of("42")),
				arguments("body.$.ratio", "{\"ratio\": 0.5}", List.of("0.5")),
				arguments("body.$.locked", "{\"locked\": true}", List.of("true")),
				arguments("body.$.detail", "{\"detail\": { \"code\": 7 }}", List.of("{\"code\":7}")),
				arguments("body.$.tags", "{\"tags\": [ 1, \"x\", false ]}", List.of("[1,\"x\",false]")),
				arguments("body.$.items[1].id", "{\"items\": [ {\"id\": \"a\"}, {\"id\": \"b\"} ]}", List.of("b")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{\"error\": null}", "{\"state\": \"open\"}", "{}", "[]" })
	void valuesGivesNoValueWhenTheValueAtTheBodyPathIsNullOrMissing(String body) {
		assertEquals(List.of(), ResponsePath.values(InvokerPath.parse("body.$.error"), json(body)));
	}

	/** The second item has a null ID, and the third a number. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("indefinitePaths")
	void valuesGivesEachValueFoundWithoutTheNullsWhenThePathCanNameMoreThanOnePlace(String path,
			List<String> expected) {
		String body = """
				{"items": [ {"id": "a", "state": "open"}, {"id": null, "state": "open"}, {"id": 3, "state": "closed"} ]}""";

		assertEquals(expected, ResponsePath.values(InvokerPath.parse(path), json(body)));
	}

	static Stream<Arguments> indefinitePaths() {
		return Stream.of(arguments("body.$.items[*].id", List.of("a", "3")),
				arguments("body.$..id", List.of("a", "3")),
				arguments("body.$.items[?(@.state == 'open')].id", List.of("a")),
				arguments("body.$.items[*].missing", List.of()));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("jsonContentTypes")
	void valuesReadsTheBodyWhenTheContentTypeIsAJsonMediaType(String headerName, String contentType) {
		ReceivedResponse response = new ReceivedResponse(200, Map.of(headerName, List.of(contentType)),
				"{\"error\": \"locked\"}");

		assertEquals(List.of("locked"), ResponsePath.values(InvokerPath.parse("body.$.error"), response));
	}

	static Stream<Arguments> jsonContentTypes() {
		return Stream.of(arguments(CONTENT_TYPE, JSON), arguments("content-type", "application/json; charset=utf-8"),
				arguments("CONTENT-TYPE", "Application/JSON"), arguments(CONTENT_TYPE, "application/problem+json"),
				arguments(CONTENT_TYPE, "application/vnd.desk.v2+json; charset=UTF-8"));
	}

	/** The body is JSON text, but the header {@code Content-Type} does not name a JSON media type. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("otherContentTypes")
	void valuesGivesNoValueForABodyPathWhenTheContentTypeIsNotAJsonMediaType(String description,
			Map<String, List<String>> headers) {
		ReceivedResponse response = new ReceivedResponse(200, headers, "{\"error\": \"locked\"}");

		assertEquals(List.of(), ResponsePath.values(InvokerPath.parse("body.$.error"), response));
	}

	static Stream<Arguments> otherContentTypes() {
		return Stream.of(arguments("XML", Map.of(CONTENT_TYPE, List.of("application/xml"))),
				arguments("text", Map.of(CONTENT_TYPE, List.of("text/plain; charset=utf-8"))),
				arguments("no header Content-Type", Map.of()));
	}

	/** An XML element has the name of the path, but the path reads no XML body. */
	@Test
	void valuesGivesNoValueForABodyPathWhenTheBodyIsXml() {
		ReceivedResponse response = new ReceivedResponse(200, Map.of(CONTENT_TYPE, List.of("application/xml")),
				"<status><error>locked</error></status>");

		assertEquals(List.of(), ResponsePath.values(InvokerPath.parse("body.$.error"), response));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "not JSON", "{\"error\": \"locked\"", "" })
	void valuesGivesNoValueForABodyPathWhenTheBodyWithAJsonContentTypeIsNotJson(String body) {
		assertEquals(List.of(), ResponsePath.values(InvokerPath.parse("body.$.error"), json(body)));
	}

	@Test
	void valuesReadsTheBodyWhenItsNestingDepthIs1000Levels() {
		assertEquals(List.of("locked"),
				ResponsePath.values(InvokerPath.parse("body.$.error"), json(errorAtTheDepth(MAX_DEPTH))));
	}

	/** A deeper body counts as no JSON body, and its read does not overflow the stack. */
	@ParameterizedTest(name = "{0} levels")
	@ValueSource(ints = { MAX_DEPTH + 1, 100_000 })
	void valuesGivesNoValueForABodyPathWhenTheNestingDepthIsMoreThan1000Levels(int levels) {
		assertEquals(List.of(), ResponsePath.values(InvokerPath.parse("body.$.error"), json(errorAtTheDepth(levels))));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "header.$['X-Request-Id']", "header.$['x-request-id']", "header.$['X-REQUEST-ID']" })
	void valuesGivesTheValueOfTheHeaderWhenAHeaderPathNamesItInAnotherCase(String path) {
		ReceivedResponse response = new ReceivedResponse(200, Map.of("X-Request-Id", List.of("req-7")), "");

		assertEquals(List.of("req-7"), ResponsePath.values(InvokerPath.parse(path), response));
	}

	@Test
	void valuesGivesTheValueOfTheHeaderWhenTheServerSentTheNameInLowerCaseAndThePathInAnotherCase() {
		ReceivedResponse response = new ReceivedResponse(200, Map.of("etag", List.of("\"v3\"")), "");

		assertEquals(List.of("\"v3\""), ResponsePath.values(InvokerPath.parse("header.$.ETag"), response));
	}

	@Test
	void valuesGivesTheValuesOfTheHeaderInOneTextWhenTheHeaderHasSeveralValues() {
		ReceivedResponse response = new ReceivedResponse(200,
				Map.of("Cache-Control", List.of("no-cache", "no-store")), "");

		assertEquals(List.of("no-cache, no-store"),
				ResponsePath.values(InvokerPath.parse("header.$['cache-control']"), response));
	}

	@Test
	void valuesGivesNoValueWhenTheResponseHasNoHeaderOfTheHeaderPath() {
		ReceivedResponse response = new ReceivedResponse(200, Map.of("X-Request-Id", List.of("req-7")), "");

		assertEquals(List.of(), ResponsePath.values(InvokerPath.parse("header.$['X-Trace']"), response));
	}

	/** The attributes of each cookie after its first {@code ;} are not part of the pairs. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "Set-Cookie", "set-cookie" })
	void valuesGivesTheNameValuePairsOfAllCookiesWhenThePathIsHeaderCookies(String headerName) {
		ReceivedResponse response = new ReceivedResponse(200,
				Map.of(headerName, List.of("session=abc123; Path=/; HttpOnly", "theme=dark")), "");

		assertEquals(List.of("session=abc123; theme=dark"),
				ResponsePath.values(InvokerPath.parse("header.$.cookies"), response));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("cookies")
	void valuesGivesTheValueOfOneCookieWhenThePathIsHeaderCookiesAndAName(String path, List<String> expected) {
		ReceivedResponse response = new ReceivedResponse(200,
				Map.of("Set-Cookie", List.of("session=abc123; Path=/; HttpOnly", "theme=dark")), "");

		assertEquals(expected, ResponsePath.values(InvokerPath.parse(path), response));
	}

	static Stream<Arguments> cookies() {
		return Stream.of(arguments("header.$.cookies.session", List.of("abc123")),
				arguments("header.$.cookies.theme", List.of("dark")),
				arguments("header.$.cookies.missing", List.of()));
	}

	/** The full header is a text, as each other header is, also for an error condition. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "Link", "link" })
	void valuesGivesTheTextOfAllLinkHeadersWhenThePathIsHeaderLink(String headerName) {
		ReceivedResponse response = withLinks(headerName, "</items?page=2>; rel=\"next\"", "</items?page=9>; rel=last");
		String text = "</items?page=2>; rel=\"next\", </items?page=9>; rel=last";
		ErrorCondition condition = new ErrorCondition("header.$.link", null, text, null);

		assertEquals(List.of(text), ResponsePath.values(InvokerPath.parse("header.$.link"), response));
		assertTrue(ResponsePath.errorConditionApplies(responses("200", condition), response));
	}

	/** A run keeps these values, and a later node reads them. */
	@Test
	void valueGivesTheLinkHeaderAsATextWhenARunReadsTheHeaders() {
		ReceivedResponse response = withLinks("Link", "</items?page=2>; rel=\"next\"");
		String text = "</items?page=2>; rel=\"next\"";
		PathLimits limits = new PathLimits(20, 5, 1000);

		assertAll(
				() -> assertEquals(new PathValue.Found(text),
						EVALUATION_THREADS.value(InvokerPath.parse("header.$.link"), response, limits)),
				() -> assertEquals(new PathValue.Found(Map.of("Link", text)),
						EVALUATION_THREADS.value(InvokerPath.parse("header.$"), response, limits)));
	}

	/** An error condition can compare the JSON text of all headers, and a filter compares the text of 1 header. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "header.$", "header.$[?(@.link == '</items?page=2>; rel=next')]" })
	void valuesGivesTheLinkHeaderAsATextWhenThePathReadsAllHeaders(String path) {
		ReceivedResponse response = withLinks("Link", "</items?page=2>; rel=next");

		assertEquals(List.of("{\"Link\":\"</items?page=2>; rel=next\"}"),
				ResponsePath.values(InvokerPath.parse(path), response));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("links")
	void valuesGivesTheUrlOfTheLinkWhenThePathIsHeaderLinkAndARelationType(String path, List<String> expected) {
		ReceivedResponse response = withLinks("Link",
				"<https://api.example.com/items?page=1>; rel=\"prev\", </items?page=3>; rel=\"next\"",
				"</items?page=9>; rel=last");

		assertEquals(expected, ResponsePath.values(InvokerPath.parse(path), response));
	}

	static Stream<Arguments> links() {
		return Stream.of(arguments("header.$.link.next", List.of("/items?page=3")),
				arguments("header.$.link.prev", List.of("https://api.example.com/items?page=1")),
				arguments("header.$.Link['last']", List.of("/items?page=9")),
				arguments("header.$.link.first", List.of()));
	}

	/** A quoted text without its closing quote ends at the end of the header, so the link is a correct one. */
	@Test
	void valuesGivesTheUrlOfTheLinkWhenTheQuotedRelationTypeHasNoClosingQuote() {
		ReceivedResponse response = withLinks("Link", "</items?page=1>; rel=\"prev\", </items?page=3>; rel=\"next");

		assertEquals(List.of("/items?page=3"),
				ResponsePath.values(InvokerPath.parse("header.$.link.next"), response));
	}

	/** The link before the incorrect part is correct. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "</items?page=3; rel=\"next\"", "/items?page=3; rel=\"next\"", "<",
			"</items?page=3>; rel=", "</items?page=3>; rel=\"" })
	void valuesGivesOnlyTheCorrectLinkWhenAnotherPartOfTheLinkHeaderIsIncorrect(String incorrect) {
		ReceivedResponse response = withLinks("Link", "</items?page=1>; rel=\"prev\", " + incorrect);

		assertAll(
				() -> assertEquals(List.of("/items?page=1"),
						ResponsePath.values(InvokerPath.parse("header.$.link.prev"), response)),
				() -> assertEquals(List.of(),
						ResponsePath.values(InvokerPath.parse("header.$.link.next"), response)));
	}

	@Test
	void errorConditionAppliesFindsOnlyAnExistingLinkWhenThePathOfAnExistsConditionIsALink() {
		List<Response> responses = responses("200", new ErrorCondition("header.$.link.next", true, null, null));

		assertAll(
				() -> assertTrue(ResponsePath.errorConditionApplies(responses,
						withLinks("Link", "</items?page=2>; rel=\"next\""))),
				() -> assertFalse(ResponsePath.errorConditionApplies(responses,
						withLinks("Link", "</items?page=1>; rel=\"prev\""))));
	}

	@Test
	void errorConditionAppliesGivesTrueWhenTheBodyPathOfAnExistsConditionFindsAValue() {
		assertTrue(ResponsePath.errorConditionApplies(responses("200", ERROR_EXISTS), json("{\"error\": \"locked\"}")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{\"error\": null}", "{\"state\": \"open\"}" })
	void errorConditionAppliesGivesFalseWhenTheBodyPathOfAnExistsConditionFindsNoValue(String body) {
		assertFalse(ResponsePath.errorConditionApplies(responses("200", ERROR_EXISTS), json(body)));
	}

	@ParameterizedTest(name = "{0} -> {1}")
	@MethodSource("absentSessions")
	void errorConditionAppliesGivesTrueOnlyWhenThePathFindsNoValueWhenExistsIsFalse(String body, boolean expected) {
		ErrorCondition noSession = new ErrorCondition("body.$.session", false, null, null);

		assertEquals(expected, ResponsePath.errorConditionApplies(responses("200", noSession), json(body)));
	}

	static Stream<Arguments> absentSessions() {
		return Stream.of(arguments("{\"state\": \"open\"}", true), arguments("{\"session\": null}", true),
				arguments("{\"session\": \"s-1\"}", false));
	}

	@ParameterizedTest(name = "{0} -> {1}")
	@MethodSource("equalStates")
	void errorConditionAppliesGivesTrueOnlyWhenAValueAtThePathIsTheTextInTheSameCaseWhenTheConditionIsEquals(
			String body, boolean expected) {
		ErrorCondition failed = new ErrorCondition("body.$.state", null, "failed", null);

		assertEquals(expected, ResponsePath.errorConditionApplies(responses("200", failed), json(body)));
	}

	static Stream<Arguments> equalStates() {
		return Stream.of(arguments("{\"state\": \"failed\"}", true), arguments("{\"state\": \"Failed\"}", false),
				arguments("{\"state\": \"failed twice\"}", false), arguments("{\"state\": null}", false),
				arguments("{\"other\": \"failed\"}", false));
	}

	@Test
	void errorConditionAppliesGivesTrueWhenANumberAtThePathHasTheTextOfAnEqualsCondition() {
		ErrorCondition code = new ErrorCondition("body.$.code", null, "42", null);

		assertTrue(ResponsePath.errorConditionApplies(responses("200", code), json("{\"code\": 42}")));
	}

	@Test
	void errorConditionAppliesGivesTrueWhenOneOfTheValuesOfAnIndefinitePathEqualsTheText() {
		ErrorCondition failed = new ErrorCondition("body.$.items[*].state", null, "failed", null);

		assertTrue(ResponsePath.errorConditionApplies(responses("200", failed),
				json("{\"items\": [ {\"state\": \"ok\"}, {\"state\": \"failed\"} ]}")));
	}

	@ParameterizedTest(name = "{0} -> {1}")
	@MethodSource("messages")
	void errorConditionAppliesGivesTrueOnlyWhenAValueAtThePathHoldsTheTextWhenTheConditionIsContainsWithAPath(
			String body, boolean expected) {
		ErrorCondition expired = new ErrorCondition("body.$.message", null, null, "expired");

		assertEquals(expected, ResponsePath.errorConditionApplies(responses("200", expired), json(body)));
	}

	static Stream<Arguments> messages() {
		return Stream.of(arguments("{\"message\": \"The token expired.\"}", true),
				arguments("{\"message\": \"fine\"}", false), arguments("{\"other\": \"expired\"}", false));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesWithTheText")
	void errorConditionAppliesGivesTrueWhenTheFullBodyHoldsTheTextOfAContainsWithoutAPath(String description,
			Map<String, List<String>> headers, String body) {
		ErrorCondition maintenance = new ErrorCondition(null, null, null, "maintenance");

		assertTrue(ResponsePath.errorConditionApplies(responses("200", maintenance),
				new ReceivedResponse(200, headers, body)));
	}

	static Stream<Arguments> bodiesWithTheText() {
		return Stream.of(
				arguments("JSON", Map.of(CONTENT_TYPE, List.of(JSON)), "{\"message\": \"The desk is in maintenance.\"}"),
				arguments("XML", Map.of(CONTENT_TYPE, List.of("application/xml")),
						"<status><message>The desk is in maintenance.</message></status>"),
				arguments("text", Map.of(CONTENT_TYPE, List.of("text/plain")), "The desk is in maintenance."),
				arguments("no header Content-Type", Map.of(), "The desk is in maintenance."));
	}

	@Test
	void errorConditionAppliesGivesFalseWhenTheFullBodyDoesNotHoldTheTextOfAContainsWithoutAPath() {
		ErrorCondition maintenance = new ErrorCondition(null, null, null, "maintenance");
		ReceivedResponse response = new ReceivedResponse(200, Map.of(CONTENT_TYPE, List.of("text/plain")),
				"The desk is open.");

		assertFalse(ResponsePath.errorConditionApplies(responses("200", maintenance), response));
	}

	/**
	 * The XML element and the JSON text of a text body have the name of the path, but a body path reads only JSON. A
	 * condition {@code exists="false"} on the body path of a body that is not JSON does not apply either, although the
	 * path finds no value.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatAreNotJson")
	void errorConditionAppliesGivesFalseForABodyPathWhenTheBodyIsNotAJsonBody(String description, String contentType,
			String body, ErrorCondition condition) {
		ReceivedResponse response = new ReceivedResponse(200, Map.of(CONTENT_TYPE, List.of(contentType)), body);

		assertFalse(ResponsePath.errorConditionApplies(responses("200", condition), response));
	}

	static Stream<Arguments> bodiesThatAreNotJson() {
		String xml = "<status><error>locked</error></status>";
		ErrorCondition noSession = new ErrorCondition("body.$.session", false, null, null);
		return Stream.of(arguments("exists on an XML body", "application/xml", xml, ERROR_EXISTS),
				arguments("equals on an XML body", "application/xml", xml,
						new ErrorCondition("body.$.error", null, "locked", null)),
				arguments("exists on a text body", "text/plain", "{\"error\": \"locked\"}", ERROR_EXISTS),
				arguments("exists false on an XML body", "application/xml", xml, noSession),
				arguments("exists false on a text body", "text/plain", "The desk is open.", noSession),
				arguments("exists false on an empty body with a JSON media type", JSON, "", noSession),
				arguments("exists false on a JSON media type with a body that does not parse", JSON, "not JSON",
						noSession),
				arguments("exists false on a body deeper than 1000 levels", JSON, errorAtTheDepth(MAX_DEPTH + 1),
						noSession));
	}

	@Test
	void errorConditionAppliesGivesTrueWhenAHeaderPathInAnotherCaseHasTheTextOfAnEqualsCondition() {
		ErrorCondition locked = new ErrorCondition("header.$['X-Desk-State']", null, "locked", null);
		ReceivedResponse response = new ReceivedResponse(200, Map.of("x-desk-state", List.of("locked")), "");

		assertTrue(ResponsePath.errorConditionApplies(responses("200", locked), response));
	}

	@Test
	void errorConditionAppliesGivesTrueWhenTheResponseHasNoCookieOfACookiePathWithExistsFalse() {
		ErrorCondition noSession = new ErrorCondition("header.$.cookies.session", false, null, null);
		ReceivedResponse response = new ReceivedResponse(200, Map.of("Set-Cookie", List.of("theme=dark")), "");

		assertTrue(ResponsePath.errorConditionApplies(responses("200", noSession), response));
	}

	/** The response {@code 200} has no error condition, and the range {@code 2XX} has 1. */
	@ParameterizedTest(name = "{0} -> {1}")
	@MethodSource("exactAndRange")
	void errorConditionAppliesReadsTheResponseWithTheExactStatusCodeBeforeTheRangeWhenBothExist(int statusCode,
			boolean expected) {
		List<Response> responses = List.of(new Response("2XX", null, null, List.of(ERROR_EXISTS)),
				new Response("200", null, null, null));

		assertEquals(expected, ResponsePath.errorConditionApplies(responses, json(statusCode, "{\"error\": \"x\"}")));
	}

	static Stream<Arguments> exactAndRange() {
		return Stream.of(arguments(200, false), arguments(201, true));
	}

	/** The response {@code default} has the error condition, and the range has none. */
	@Test
	void errorConditionAppliesReadsTheRangeBeforeDefaultWhenBothExist() {
		List<Response> responses = List.of(new Response("default", null, null, List.of(ERROR_EXISTS)),
				new Response("2XX", null, null, List.of()));

		assertFalse(ResponsePath.errorConditionApplies(responses, json("{\"error\": \"x\"}")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "2XX", "default" })
	void errorConditionAppliesReadsTheRangeOrDefaultWhenNoResponseHasTheExactStatusCode(String status) {
		assertTrue(ResponsePath.errorConditionApplies(responses(status, ERROR_EXISTS),
				json(202, "{\"error\": \"x\"}")));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("responsesThatDoNotApply")
	void errorConditionAppliesGivesFalseWhenNoResponseOfTheOperationApplies(String description,
			List<Response> responses) {
		assertFalse(ResponsePath.errorConditionApplies(responses, json("{\"error\": \"x\"}")));
	}

	static Stream<Arguments> responsesThatDoNotApply() {
		return Stream.of(arguments("another status code", responses("201", ERROR_EXISTS)),
				arguments("another range", responses("4XX", ERROR_EXISTS)), arguments("no response", List.of()));
	}

	@Test
	void errorConditionAppliesGivesFalseWhenTheResponseThatAppliesHasNoErrorCondition() {
		assertFalse(ResponsePath.errorConditionApplies(List.of(new Response("200", null, null, null)),
				json("{\"error\": \"x\"}")));
	}

	@ParameterizedTest(name = "{0} -> {1}")
	@MethodSource("twoConditions")
	void errorConditionAppliesGivesTrueWhenAtLeastOneErrorConditionApplies(String body, boolean expected) {
		ErrorCondition failed = new ErrorCondition("body.$.state", null, "failed", null);

		assertEquals(expected, ResponsePath.errorConditionApplies(responses("200", ERROR_EXISTS, failed), json(body)));
	}

	static Stream<Arguments> twoConditions() {
		return Stream.of(arguments("{\"state\": \"failed\"}", true), arguments("{\"error\": \"x\"}", true),
				arguments("{\"state\": \"ok\"}", false));
	}

	/** A condition {@code exists="false"} with such a path would apply if the path found no value. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectPaths")
	void errorConditionAppliesGivesFalseWhenThePathOfTheConditionIsOutsideTheDialect(String description,
			ErrorCondition condition) {
		assertFalse(ResponsePath.errorConditionApplies(responses("200", condition),
				json("{\"error\": \"locked\", \"a\": \"b\"}")));
	}

	static Stream<Arguments> incorrectPaths() {
		return Stream.of(arguments("exists false, a filter =~", new ErrorCondition("body.$.a=~b", false, null, null)),
				arguments("exists false, no source", new ErrorCondition("nobody.$.error", false, null, null)),
				arguments("exists false, an open bracket", new ErrorCondition("body.$[", false, null, null)),
				arguments("exists true, no source", new ErrorCondition("$.error", true, null, null)),
				arguments("equals, an open bracket", new ErrorCondition("body.$[", null, "locked", null)),
				arguments("contains, no source", new ErrorCondition("error", null, null, "locked")));
	}

	@Test
	void toStringShowsNoHeaderValueAndNoBodyWhenTheResponseHasHeadersAndABody() {
		String headerValue = "Header-" + UUID.randomUUID();
		String bodyValue = "Body-" + UUID.randomUUID();
		ReceivedResponse response = new ReceivedResponse(401, Map.of("WWW-Authenticate", List.of(headerValue)),
				"{\"error\": \"" + bodyValue + "\"}");

		String text = response.toString();

		assertAll(() -> assertTrue(text.contains("401"), "the status code in " + text),
				() -> assertFalse(text.contains(headerValue), "the header value in " + text),
				() -> assertFalse(text.contains(bodyValue), "the body in " + text));
	}

	/**
	 * A deep scan on 999 nested arrays around 1 long text finds an array at each level, and the text of each array holds
	 * the long text. The texts of all arrays together are about 1000 times as long as the body, so the evaluation
	 * reaches the memory limit, and the condition does not apply.
	 */
	@Test
	void errorConditionAppliesGivesFalseAtTheMemoryLimitWhenADeepScanFindsALongValueAtEachLevel() {
		ReceivedResponse response = json(nestedArraysAround(LONG_TEXT_LENGTH));
		ErrorCondition noMatch = new ErrorCondition("body.$..*", null, "No-" + UUID.randomUUID(), null);

		boolean applies = assertTimeoutPreemptively(BOUNDED_EVALUATION,
				() -> ResponsePath.errorConditionApplies(responses("200", noMatch), response));

		assertFalse(applies);
	}

	@Test
	void errorConditionAppliesGivesTrueWhenADeepScanFindsALongValueAtEachLevelAndTheConditionIsExists() {
		ReceivedResponse response = json(nestedArraysAround(LONG_TEXT_LENGTH));
		ErrorCondition exists = new ErrorCondition("body.$..*", true, null, null);

		boolean applies = assertTimeoutPreemptively(BOUNDED_EVALUATION,
				() -> ResponsePath.errorConditionApplies(responses("200", exists), response));

		assertTrue(applies);
	}

	/** The first value of the deep scan is the outer object at {@code error}, and its text holds the marker. */
	@Test
	void errorConditionAppliesGivesTrueWhenTheFirstValueOfADeepScanHoldsTheTextOfAContains() {
		String marker = "Marker-" + UUID.randomUUID();
		int levels = 500;
		String body = "{\"error\": ".repeat(levels) + "\"" + marker + "x".repeat(LONG_TEXT_LENGTH) + "\""
				+ "}".repeat(levels);
		ErrorCondition contains = new ErrorCondition("body.$..error", null, null, marker);

		boolean applies = assertTimeoutPreemptively(BOUNDED_EVALUATION,
				() -> ResponsePath.errorConditionApplies(responses("200", contains), json(body)));

		assertTrue(applies);
	}

	/** The deep scan reaches the memory limit, so the path gives no result: no value, also not the values before. */
	@Test
	void valuesGivesNoValueWhenTheEvaluationReachesTheMemoryLimit() {
		ReceivedResponse response = json(nestedArraysAround(LONG_TEXT_LENGTH));

		List<String> values = assertTimeoutPreemptively(BOUNDED_EVALUATION,
				() -> ResponsePath.values(InvokerPath.parse("body.$..*"), response));

		assertEquals(List.of(), values);
	}

	/** The result of the function is the value: the sum 12.0, and not its inputs 5 and 7. */
	@Test
	void valuesGivesTheResultOfTheFunctionAndNotItsInputsWhenThePathEndsWithAFunction() {
		ReceivedResponse response = json("{\"a\": {\"count\": 5}, \"b\": {\"count\": 7}}");
		InvokerPath sum = InvokerPath.parse("body.$..count.sum()");

		assertAll(() -> assertEquals(List.of("12.0"), ResponsePath.values(sum, response)),
				() -> assertFalse(ResponsePath.errorConditionApplies(
						responses("200", new ErrorCondition("body.$..count.sum()", null, "5", null)), response)));
	}

	/** The result has 104 digits, and no filter compares it: the filter compares only the types. */
	@Test
	@Timeout(10)
	void valuesGivesTheResultOfTheFunctionWhenItsArgumentHasAFilterAndTheResultHasMoreThan100Digits() {
		String item = "{\"type\": \"a\", \"ean\": \"4006381333931\"}";
		ReceivedResponse response = json("{\"items\": [" + String.join(",", Collections.nCopies(8, item)) + "]}");

		assertEquals(List.of("4006381333931".repeat(8)),
				ResponsePath.values(InvokerPath.parse("body.$.concat($.items[?(@.type == 'a')].ean)"), response));
	}

	@ParameterizedTest(name = "{0} in {1}")
	@MethodSource("joinedObjectsAndArrays")
	@Timeout(10)
	void valuesGivesTheTextOfTheObjectOrOfTheArrayWhenAFunctionJoinsIt(String path, String body, String expected) {
		assertEquals(List.of(expected), ResponsePath.values(InvokerPath.parse(path), json(body)));
	}

	static Stream<Arguments> joinedObjectsAndArrays() {
		String error = "{\"error\": {\"message\": \"not found\"}}";
		String nested = "{\"error\": {\"message\": \"not found\", \"n\": [1, null, 2.50]}}";
		String items = "{\"error\": {\"message\": \"not found\"}, \"items\": [{\"id\": 1, \"name\": \"Router\"}]}";
		return Stream.of(arguments("body.$.concat($.error)", error, "{message=not found}"),
				arguments("body.$..error.concat()", error, "{message=not found}"),
				arguments("body.$.concat($.error)", nested, "{message=not found, n=[1, null, 2.50]}"),
				arguments("body.$..error.concat()", nested, "{message=not found, n=[1, null, 2.50]}"),
				arguments("body.$.concat($.a[*])", "{\"a\": [[1, []], {\"b\": {}, \"c\": true}]}",
						"[1, []]{b={}, c=true}"),
				arguments("body.$.concat($.error, $.items[?(@.id == 1)].name)", items, "{message=not found}Router"),
				arguments("body.$..items[0]['id','name'].concat()", items, "{id=1, name=Router}"),
				arguments("body.$.concat($.items[*].keys(), $.items[*].id)", items, "[id, name]1"),
				arguments("body.$.items[?(@.tags.concat() == 'xy')].id",
						"{\"items\": [{\"id\": 1, \"tags\": [\"x\", 7, \"y\"]}, {\"id\": 2, \"tags\": [\"y\", \"x\"]}]}", "1"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "body.$.concat($.error)", "body.$..error.concat()" })
	@Timeout(10)
	void errorConditionAppliesGivesTrueWhenTheTextOfAJoinedObjectHoldsTheTextOfAContains(String path) {
		ReceivedResponse response = json("{\"error\": {\"message\": \"not found\"}}");

		assertAll(
				() -> assertTrue(ResponsePath.errorConditionApplies(
						responses("200", new ErrorCondition(path, null, null, "not found")), response)),
				() -> assertFalse(ResponsePath.errorConditionApplies(
						responses("200", new ErrorCondition(path, null, null, "not allowed")), response)));
	}

	/** A copy of the text for each level would need more than 1 GB, so the path would give no value. */
	@Test
	@Timeout(5)
	void valuesGivesTheTextOfTheObjectInAShortTimeWhenItHasManyLevelsAboveALongText() {
		String text = "x".repeat(LONG_TEXT_LENGTH);
		String body = "{\"a\":".repeat(990) + "\"" + text + "\"" + "}".repeat(990);

		assertEquals(List.of("{a=".repeat(989) + text + "}".repeat(989)),
				ResponsePath.values(InvokerPath.parse("body.$.concat($.a)"), json(body)));
	}

	@ParameterizedTest(name = "{0} characters after 10,485,759")
	@ValueSource(ints = { 1, 2 })
	void valueTextsGivesTheTextsOnlyWhenTheyHave10485760CharactersOrLessTogether(int length) {
		InvokerPath first = InvokerPath.parse("header.$.X-First");
		InvokerPath second = InvokerPath.parse("header.$.X-Second");

		Optional<Map<InvokerPath, String>> texts = ResponsePath.valueTexts(List.of(first, second),
				withHeaders("x".repeat(10_485_759), "y".repeat(length)), guard());

		assertEquals(length == 1 ? Optional.of(Set.of(first, second)) : Optional.empty(), texts.map(Map::keySet));
	}

	@Test
	void valueTextsGivesTheOtherTextsWhenTheTextOfAnOptionalPathIsAboveTheLimit() {
		InvokerPath first = InvokerPath.parse("header.$.X-First");
		InvokerPath second = InvokerPath.parse("header.$.X-Second");

		Optional<Map<InvokerPath, String>> texts = ResponsePath.valueTexts(List.of(first), List.of(second),
				withHeaders("x".repeat(10_485_759), "yy"), guard());

		assertEquals(Optional.of(Set.of(first)), texts.map(Map::keySet));
	}

	private static ReceivedResponse withHeaders(String first, String second) {
		return new ReceivedResponse(200, Map.of("X-First", List.of(first), "X-Second", List.of(second)), "");
	}

	private static EvaluationGuard guard() {
		return new EvaluationGuard(TimeLimit.none(), EvaluationThreads.memoryOfCurrentThread());
	}

	/** The path names 1 value many times, and the reader of the path writes it as a text or joins it each time. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("copiesOfOnePlaceThatThePathNamesManyTimes")
	@Timeout(20)
	void valuesGivesNoValueInTheMemoryLimitWhenThePathCopiesOnePlaceManyTimes(String path, String body) {
		LongSupplier allocatedBytes = EvaluationThreads.memoryOfCurrentThread();
		ReceivedResponse response = json(body);
		long before = allocatedBytes.getAsLong();

		List<String> values = ResponsePath.values(InvokerPath.parse(path), response);

		long allocated = allocatedBytes.getAsLong() - before;
		assertAll(() -> assertEquals(List.of(), values),
				() -> assertTrue(allocated < EvaluationGuard.MAX_ALLOCATED_BYTES + MEMORY_OF_THE_PARSE,
						allocated + " bytes"));
	}

	static Stream<Arguments> copiesOfOnePlaceThatThePathNamesManyTimes() {
		String text = "\"" + "x".repeat(LONG_TEXT_LENGTH) + "\"";
		String object = "{\"text\": " + text + ", \"id\": 1}";
		String longName = "{\"" + "n".repeat(49_000) + "\": 1}";
		String argument = "$..a[0,0][0,0][0,0]";
		return Stream.of(arguments("body.$..a" + times(13) + ".concat()", inArrays(object, 13)),
				arguments("body.$..a" + times(8) + ".concat()", inArrays(text, 8)),
				arguments("body.$.x[?($..a" + times(8) + ".concat() == 'q')]", inArrays(text, 8)),
				arguments("body.$.x[?($.a" + times(8) + ".concat() == 'q')]",
						inArrays("\"" + "\u0416".repeat(LONG_TEXT_LENGTH / 2) + "\"", 9)),
				arguments("body.$.x[?('q' in $.a" + times(8) + ")]", inArrays(text, 8)),
				arguments("body.$.x[?($..a" + times(14) + ".concat() == 'q')]", inArrays("7".repeat(1000), 14)),
				arguments("body.$.x[?($..a" + times(16) + ".concat() == 'q')]", inArrays("0." + "7".repeat(999), 16)),
				arguments("body.$..a" + times(8) + ".concat()", inArrays("\"" + "\u0416".repeat(100_000) + "\"", 8)),
				arguments("body.$..a" + times(8) + "['text','id'].concat()", inArrays(object, 8)),
				arguments("body.$.a" + times(8) + ".concat()", inArrays(
						"[\"\u0416\"" + (",\"" + "x".repeat(LONG_TEXT_LENGTH / 9) + "\"").repeat(9) + "]", 8)),
				arguments("body.$.concat($.a" + times(9) + ".keys())", inArrays(longName, 9)),
				arguments("body.$.concat($.a" + times(12) + ".keys())", inArrays(longName, 12)),
				arguments("body.$.concat(" + String.join(",", Collections.nCopies(12, argument)) + ")",
						inArrays(text, 3)));
	}

	/**
	 * The text of the object has 450,000 characters with 2 bytes each. Its builder has grown to 1 MB when it needs 1 MB
	 * more, and 2 MB when the full text is copied. So the evaluation ends before the growth at the first limit, and before
	 * the copy at the second one.
	 */
	@ParameterizedTest(name = "a limit of {0} bytes")
	@ValueSource(longs = { 1_500_000, 2_500_000 })
	void valuesGivesNoValueInTheMemoryLimitWhenTheNextCopyOfALongTextIsAboveTheLimit(long limit) {
		InvokerPath path = InvokerPath.parse("body.$.a");
		ReceivedResponse received = json("{\"a\":{\"text\":\"" + "\u0416".repeat(LONG_TEXT_LENGTH / 2) + "\"}}");
		// The first evaluation loads the classes, which also needs memory of the thread.
		assertEquals(1, ResponsePath.values(path, received).size());
		LongSupplier allocatedBytes = EvaluationThreads.memoryOfCurrentThread();
		ReadableResponse response = new ReadableResponse(received,
				new EvaluationGuard(TimeLimit.none(), limit, allocatedBytes));
		assertEquals(Existence.FOUND, response.existence(path));
		long before = allocatedBytes.getAsLong();

		List<String> values = response.values(path);

		long allocated = allocatedBytes.getAsLong() - before;
		assertAll(() -> assertEquals(List.of(), values),
				() -> assertTrue(allocated <= limit, allocated + " bytes"));
	}

	/**
	 * All paths of 1 response share the body. With {@code append()}, a few paths could make a body of 1 MB so large that
	 * the memory of the JVM ends.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$.list.append($.text)", "$.list.append($)", "$.list.append(7)",
			"$.list.append($.text).length()", "$.items[*].list.append($.text, $.text)",
			"$.items[?(@.list'.append($.text,$[\")'\"].concat() == \"q\")]" })
	void existenceIsUnknownAndTheBodyStaysTheSameWhenAFunctionOfThePathWritesIntoTheBody(String path) {
		String body = "{\"list\":[1],\"items\":[{\"list\":[2],\"list'\":[3]}],\"text\":\"x\"}";
		ReadableResponse response = new ReadableResponse(json(body),
				new EvaluationGuard(TimeLimit.none(), EvaluationThreads.memoryOfCurrentThread()));

		Existence existence = response.existence(InvokerPath.parse("body." + path));

		assertAll(() -> assertEquals(Existence.UNKNOWN, existence),
				() -> assertEquals(List.of(body), response.values(InvokerPath.parse("body.$"))));
	}

	/** @return a part of a path that names 1 place many times: 2 times for the first array, and then 2 times more */
	private static String times(int arrays) {
		return "[0,0]".repeat(arrays);
	}

	/** @return a body with the value at {@code a} in arrays with 1 element, 1 in the other */
	private static String inArrays(String value, int arrays) {
		return "{\"x\": [1], \"a\": " + "[".repeat(arrays) + value + "]".repeat(arrays) + "}";
	}

	/** The reader of the path writes the object into the message of a failure, 1 time for each part of the filter. */
	@Test
	@Timeout(5)
	void valuesGivesNoValueInAShortTimeWhenAFilterAsksForAnIndexOfAnObjectWithManyLevelsAboveALongText() {
		String object = "{\"a\":".repeat(990) + "\"" + "x".repeat(LONG_TEXT_LENGTH) + "\"" + "}".repeat(990);
		String filter = String.join(" || ", Collections.nCopies(20, "@.o[0]"));

		assertEquals(List.of(), ResponsePath.values(InvokerPath.parse("body.$.items[?(" + filter + ")]"),
				json("{\"items\": [{\"o\": " + object + "}]}")));
	}

	/**
	 * About 1 MB of small objects, and only the last one matches: the evaluation reads to the end of the list in the
	 * memory limit.
	 */
	@Test
	void errorConditionAppliesGivesTrueWhenOnlyTheLastOfManySmallObjectsMatches() {
		String body = "{\"items\": [" + "{\"s\":1},".repeat(MAX_JSON_BYTES / 8 - 10) + "{\"s\":2}]}";
		ErrorCondition lastMatches = new ErrorCondition("body.$.items[*].s", null, "2", null);

		assertTrue(ResponsePath.errorConditionApplies(responses("200", lastMatches), json(body)));
	}

	@Test
	void errorConditionAppliesReadsTheBodyPathOnlyWhenTheJsonBodyIsNotLargerThan1Mb() {
		String padding = "x".repeat(MAX_JSON_BYTES);
		ReceivedResponse large = json("{\"error\": \"locked\", \"padding\": \"" + padding + "\"}");
		ReceivedResponse small = json("{\"error\": \"locked\", \"padding\": \"" + padding.substring(1000) + "\"}");

		assertAll(() -> assertFalse(ResponsePath.errorConditionApplies(responses("200", ERROR_EXISTS), large)),
				() -> assertTrue(ResponsePath.errorConditionApplies(
						responses("200", new ErrorCondition(null, null, null, "locked")), large)),
				() -> assertTrue(ResponsePath.errorConditionApplies(responses("200", ERROR_EXISTS), small)));
	}

	/**
	 * The function {@code max()} of an empty array fails in the reader of the path. The path is in the dialect, so the
	 * check of the invoker accepts it, and its failure gives no value, as a path outside the dialect does.
	 */
	@Test
	void errorConditionAppliesGivesFalseAndValuesGivesNoValueWhenTheEvaluationOfAFunctionOfThePathFails() {
		ReceivedResponse response = json("{\"errors\": []}");
		InvokerPath path = InvokerPath.parse("body.$.errors.max()");

		assertAll(() -> assertEquals(List.of(), ResponsePath.values(path, response)),
				() -> assertFalse(ResponsePath.errorConditionApplies(
						responses("200", new ErrorCondition("body.$.errors.max()", true, null, null)), response)));
	}

	/**
	 * A deep scan inside a filter finds each value below the element, with a place of about 3000 characters each, so
	 * the evaluation reaches the memory limit, and no condition on it applies, also not with {@code exists="false"}.
	 * The body has 998 nested arrays around 200,000 numbers.
	 */
	@ParameterizedTest(name = "{0} exists={1}")
	@MethodSource("deepScansInAFilter")
	void errorConditionAppliesGivesFalseAtTheMemoryLimitWhenTheFilterOfThePathHasADeepScan(String path, boolean exists) {
		String zeros = String.join(",", Collections.nCopies(200_000, "0"));
		ReceivedResponse response = json("[".repeat(MAX_DEPTH - 2) + zeros + "]".repeat(MAX_DEPTH - 2));
		List<Response> responses = responses("200", new ErrorCondition(path, exists, null, null));
		long deadline = System.nanoTime() + BOUNDED_EVALUATION.toNanos();

		boolean applies = assertTimeoutPreemptively(BOUNDED_EVALUATION,
				() -> EVALUATION_THREADS.errorConditionApplies(responses, response, deadline));

		assertFalse(applies);
	}

	static Stream<Arguments> deepScansInAFilter() {
		return Stream.of(arguments("body.$[?(@..*)]", true), arguments("body.$[?(@..*)]", false),
				arguments("body.$[ ?(@..*)]", true), arguments("body.$[?(@..* == 1)]", true));
	}

	@Test
	void errorConditionAppliesReadsTheFilterWhenTheDeepScanIsBeforeTheFilter() {
		ReceivedResponse response = json("{\"desk\": {\"tickets\": [{\"id\": 1}, {\"id\": 2}]}}");
		long deadline = System.nanoTime() + BOUNDED_EVALUATION.toNanos();

		assertTrue(EVALUATION_THREADS.errorConditionApplies(
				responses("200", new ErrorCondition("body.$..[?(@.id == 2)]", true, null, null)), response, deadline));
	}

	@Test
	void errorConditionAppliesThrowsPathTimeLimitExceptionWhenTheDeadlineHasPassed() {
		List<Response> responses = responses("200", ERROR_EXISTS);
		ReceivedResponse response = json("{\"error\": \"locked\"}");
		long passed = System.nanoTime() - Duration.ofSeconds(1).toNanos();

		assertThrows(PathTimeLimitException.class,
				() -> EVALUATION_THREADS.errorConditionApplies(responses, response, passed));
	}

	/**
	 * A path with 4 deep scans visits each 4 of the 999 levels of the body and finds nothing. Its walk would take hours
	 * and allocates very much memory fast, so the memory limit ends it long before the deadline, and the condition does
	 * not apply.
	 */
	@Test
	void errorConditionAppliesGivesFalseAtTheMemoryLimitWhenThePathHasChainedDeepScansOnADeepBody() {
		List<Response> responses = responses("200", new ErrorCondition("body.$..*..*..*..zz", true, null, null));
		ReceivedResponse response = json("[".repeat(MAX_DEPTH - 1) + "]".repeat(MAX_DEPTH - 1));
		long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();

		boolean applies = assertTimeoutPreemptively(BOUNDED_EVALUATION,
				() -> EVALUATION_THREADS.errorConditionApplies(responses, response, deadline));

		assertFalse(applies);
	}

	@Test
	void errorConditionAppliesGivesTheResultWhenTheEvaluationEndsBeforeTheDeadline() {
		long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();

		assertTrue(EVALUATION_THREADS.errorConditionApplies(responses("200", ERROR_EXISTS), json("{\"error\": \"locked\"}"),
				deadline));
	}

	@AfterAll
	static void closeTheThreadsOfTheEvaluations() {
		EVALUATION_THREADS.close();
	}

	/** @param values the value of each {@code Link} header */
	private static ReceivedResponse withLinks(String headerName, String... values) {
		return new ReceivedResponse(200, Map.of(headerName, List.of(values)), "");
	}

	/** A response with the status code 200, the header {@code Content-Type: application/json} and the body. */
	private static ReceivedResponse json(String body) {
		return json(200, body);
	}

	private static ReceivedResponse json(int statusCode, String body) {
		return new ReceivedResponse(statusCode, Map.of(CONTENT_TYPE, List.of(JSON)), body);
	}

	/** 1 response of the operation with the status and the error conditions. */
	private static List<Response> responses(String status, ErrorCondition... conditions) {
		return List.of(new Response(status, null, null, List.of(conditions)));
	}

	private static String nestedArraysAround(int textLength) {
		return nestedArraysAround(textLength, MAX_DEPTH - 1);
	}

	/** The arrays, each inside the one before, around 1 text of the length. */
	private static String nestedArraysAround(int textLength, int arrays) {
		return "[".repeat(arrays) + "\"" + "x".repeat(textLength) + "\"" + "]".repeat(arrays);
	}

	/**
	 * A JSON object with {@code "error": "locked"} and a field {@code deep} of nested arrays, with the levels in all:
	 * the object is the first level, and each array adds 1.
	 */
	private static String errorAtTheDepth(int levels) {
		int arrays = levels - 1;
		return "{\"error\": \"locked\", \"deep\": " + "[".repeat(arrays) + "]".repeat(arrays) + "}";
	}

}
