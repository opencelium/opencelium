package io.opencelium.core.invoker.rules;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;

import static io.opencelium.core.invoker.check.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static io.opencelium.core.invoker.check.InvokerCheckRun.example;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check names each incorrect header of a request with its line number, its element path and its error code:
 * <ul>
 * <li>A request has no header {@code Content-Type}, because the media type of its body gives that header. A header name
 * is not case-sensitive, so the rule applies to each case of the name, with or without a value. A header whose name only
 * holds the words is another header.</li>
 * <li>The name of a header is a token of HTTP: ASCII letters, digits and some symbols, without a space. The rule also
 * applies to a header without a value, because a workflow gives the value.</li>
 * <li>The text of a value around its placeholders has only characters of ISO-8859-1 and no control character other than
 * the tab. A line break around the text is a part of the value. The item name of a placeholder is no part of the
 * text.</li>
 * </ul>
 * A response describes what the external system sends, so its headers have none of these rules.
 * <p>
 * Each test changes parts of the example file, so that the file has exactly the errors of those parts. An error has
 * the path of the header element, or of its name, and the errors are in the order of the file.
 */
class HeaderRulesTest {

	private static final String OPERATION_1 = "/invoker/operations/operation[1]";

	private static final String OPERATION_2 = "/invoker/operations/operation[2]";

	private static final String HEADERS_1 = OPERATION_1 + "/request/headers";

	/** The header of the first request, on the line 14. */
	private static final String HEADER = "          <header name=\"X-Api-Key\">{apiKey}</header>";

	/** The protected item of the example file. */
	private static final String ITEM = "    <item name=\"apiKey\" access=\"protected\" required=\"true\"/>";

	/** The request of the second operation, on the line 29; it has no header. */
	private static final String REQUEST_2 = "      <request method=\"POST\" url=\"{url}/tickets\">";

	/** The response of the second operation, on the line 36; it has no header. */
	private static final String RESPONSE_2 = "        <response status=\"201\"/>";

	@ParameterizedTest(name = "{0}")
	@MethodSource("contentTypeHeaders")
	void checkGivesContentTypeHeaderNotAllowedAtTheHeaderWhenARequestHasTheHeaderContentType(String form,
			String header) {
		String file = example(HEADER, HEADER + header);

		assertThat(errorsOf(file))
			.containsExactly(new Found(14, HEADERS_1 + "/header[2]", "content-type-header-not-allowed"));
	}

	static Stream<Arguments> contentTypeHeaders() {
		return Stream.of(
				arguments("Content-Type with a value", "<header name=\"Content-Type\">application/json</header>"),
				arguments("content-type in lower case without a value", "<header name=\"content-type\"/>"),
				arguments("CONTENT-TYPE in upper case, required, with a value",
						"<header name=\"CONTENT-TYPE\" required=\"true\">application/json</header>"),
				arguments("Content-type with a placeholder", "<header name=\"Content-type\">{apiKey}</header>"));
	}

	@Test
	void checkGivesContentTypeHeaderNotAllowedAtTheHeaderWhenTheOnlyHeaderOfARequestIsContentType() {
		String file = example(REQUEST_2,
				REQUEST_2 + "<headers><header name=\"Content-Type\">text/plain</header></headers>");

		assertThat(errorsOf(file)).containsExactly(
				new Found(29, OPERATION_2 + "/request/headers/header[1]", "content-type-header-not-allowed"));
	}

	/**
	 * The response header {@code Content-Type} and the request header {@code X-Content-Type-Options} are correct, so
	 * only the request header {@code Content-Type} has an error.
	 */
	@Test
	void checkGivesContentTypeHeaderNotAllowedOnlyAtTheRequestHeaderWhenAResponseHasItAndAnotherNameHoldsIt() {
		String file = changed(
				example(HEADER,
						HEADER + "<header name=\"X-Content-Type-Options\">nosniff</header>"
								+ "<header name=\"Content-Type\">application/json</header>"),
				RESPONSE_2, "        <response status=\"201\"><headers><header name=\"Content-Type\">application/json"
						+ "</header></headers></response>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(14, HEADERS_1 + "/header[3]", "content-type-header-not-allowed"));
	}

	/** The header of the first request is before the header of the second request in the file. */
	@Test
	void checkGivesBothErrorsInTheOrderOfTheFileWhenTwoRequestsHaveTheHeaderContentType() {
		String file = changed(example(HEADER, HEADER + "<header name=\"content-type\"/>"), REQUEST_2,
				REQUEST_2 + "<headers><header name=\"Content-Type\">text/plain</header></headers>");

		assertThat(errorsOf(file)).containsExactly(
				new Found(14, HEADERS_1 + "/header[2]", "content-type-header-not-allowed"),
				new Found(29, OPERATION_2 + "/request/headers/header[1]", "content-type-header-not-allowed"));
	}

	/** An attribute keeps a line break only as a character reference. */
	@ParameterizedTest(name = "name=\"{0}\"")
	@ValueSource(strings = { "X Team", " X-Team", "X-Team:", "X-Team&#13;&#10;X-Injected", "X-T\u00e4m", "X-\u0416",
			"{apiKey}", "X(Team)" })
	void checkGivesInvalidHeaderNameAtTheNameWhenTheNameHasACharacterThatAHeaderNameCannotHave(String name) {
		String withAValue = example(HEADER, HEADER + "<header name=\"" + name + "\">support</header>");
		String withoutAValue = example(HEADER, HEADER + "<header name=\"" + name + "\"/>");

		assertThat(errorsOf(withAValue)).as("the errors of a header with a value")
			.containsExactly(new Found(14, HEADERS_1 + "/header[2]/@name", "invalid-header-name"));
		assertThat(errorsOf(withoutAValue)).as("the errors of a header without a value")
			.containsExactly(new Found(14, HEADERS_1 + "/header[2]/@name", "invalid-header-name"));
	}

	@Test
	void checkGivesNoErrorWhenTheNameHasEachSymbolThatAHeaderNameCanHave() {
		String file = example(HEADER, HEADER + "<header name=\"!#$%&amp;'*+-.^_`|~aZ09\">support</header>");

		assertThat(errorsOf(file)).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectValues")
	void checkGivesInvalidHeaderValueAtTheHeaderWhenTheTextHasACharacterThatAHeaderCannotHave(String form,
			String value) {
		String file = example(HEADER, HEADER + "<header name=\"X-Team\">" + value + "</header>");

		assertThat(errorsOf(file)).extracting(Found::path, Found::code)
			.containsExactly(tuple(HEADERS_1 + "/header[2]", "invalid-header-value"));
	}

	static Stream<Arguments> incorrectValues() {
		return Stream.of(arguments("a line break in the text", "support&#13;&#10;X-Injected: 1"),
				arguments("a placeholder on its own line", "\n            {apiKey}\n          "),
				arguments("a line break between 2 placeholders", "{apiKey}\n{apiKey}"),
				arguments("the control character U+007F", "support&#127;"),
				arguments("the control character U+0085", "support&#133;"),
				arguments("a character outside ISO-8859-1", "\u0416"),
				arguments("a character outside ISO-8859-1 after a placeholder", "Bearer {apiKey}\u20ac"),
				arguments("a character outside ISO-8859-1 after an escaped brace", "\\{\u0416}"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("correctValues")
	void checkGivesNoErrorWhenTheTextHasOnlyCharactersThatAHeaderCanHave(String form, String value) {
		String file = example(HEADER, HEADER + "<header name=\"X-Team\">" + value + "</header>");

		assertThat(errorsOf(file)).isEmpty();
	}

	static Stream<Arguments> correctValues() {
		return Stream.of(arguments("a tab", "first&#9;second"),
				arguments("the letters of ISO-8859-1 outside ASCII", "Gr\u00fc\u00dfe \u00ff\u00a0"),
				arguments("spaces around the text", "  Bearer {apiKey}  "),
				arguments("only a line break, which is no value", "\n          "),
				arguments("an escaped brace and an escaped colon", "\\{a\\:b} {apiKey}"));
	}

	/** An item name can have each letter. It never goes into the request, only the value of the item does. */
	@Test
	void checkGivesNoErrorWhenOnlyTheItemNameOfAPlaceholderHasACharacterOutsideIso88591() {
		String file = changed(example(HEADER, HEADER + "<header name=\"X-Team\">Team {\u0416}</header>"), ITEM,
				ITEM + "<item name=\"\u0416\" access=\"protected\" required=\"true\"/>");

		assertThat(errorsOf(file)).isEmpty();
	}

	/** Without a correct placeholder, the end of the text around it is not certain. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			\u0416 {apiKey                 | invalid-placeholder
			\u0416 {api Key}               | invalid-placeholder
			\u0416 {#login.body.$.\u0416} | step-reference-not-allowed
			""")
	void checkGivesOnlyTheErrorOfThePlaceholderWhenTheTextAroundItIsAlsoIncorrect(String value, String code) {
		String file = example(HEADER, HEADER + "<header name=\"X-Team\">" + value + "</header>");

		assertThat(errorsOf(file)).containsExactly(new Found(14, HEADERS_1 + "/header[2]", code));
	}

	@Test
	void checkGivesInvalidHeaderValueAndUnknownItemWhenThePlaceholderNamesNoItemAndTheTextIsIncorrect() {
		String file = example(HEADER, HEADER + "<header name=\"X-Team\">\u0416 {team}</header>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(new Found(14, HEADERS_1 + "/header[2]", "unknown-item"),
				new Found(14, HEADERS_1 + "/header[2]", "invalid-header-value"));
	}

	@Test
	void checkGivesBothErrorsWhenTheNameAndTheValueOfOneHeaderAreIncorrect() {
		String file = example(HEADER, HEADER + "<header name=\"X Team\">\u0416</header>");

		assertThat(errorsOf(file)).containsExactly(
				new Found(14, HEADERS_1 + "/header[2]/@name", "invalid-header-name"),
				new Found(14, HEADERS_1 + "/header[2]", "invalid-header-value"));
	}

	/** The header of the request has the 2 errors, so the response is examined and gives none. */
	@Test
	void checkGivesNoErrorAtTheHeaderOfAResponseWhenTheRequestHasTheSameIncorrectHeader() {
		String header = "<headers><header name=\"X Team\">\u0416</header></headers>";
		String file = changed(example(REQUEST_2, REQUEST_2 + header), RESPONSE_2,
				"        <response status=\"201\">" + header + "</response>");

		assertThat(errorsOf(file)).containsExactly(
				new Found(29, OPERATION_2 + "/request/headers/header[1]/@name", "invalid-header-name"),
				new Found(29, OPERATION_2 + "/request/headers/header[1]", "invalid-header-value"));
	}

}
