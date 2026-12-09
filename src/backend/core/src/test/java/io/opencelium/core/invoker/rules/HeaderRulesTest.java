package io.opencelium.core.invoker.rules;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;

import static io.opencelium.core.invoker.check.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static io.opencelium.core.invoker.check.InvokerCheckRun.example;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check names each incorrect header with its line number, its element path and its error code. A request has no
 * header {@code Content-Type}, because the media type of its body gives that header. A header name is not
 * case-sensitive, so the rule applies to each case of the name, with or without a value. A response can have the header
 * {@code Content-Type}, and a header whose name only holds the words is another header.
 * <p>
 * Each test changes parts of the example file, so that the file has exactly the errors of those parts. The error has
 * the path of the header element, and the errors are in the order of the file.
 */
class HeaderRulesTest {

	private static final String OPERATION_1 = "/invoker/operations/operation[1]";

	private static final String OPERATION_2 = "/invoker/operations/operation[2]";

	private static final String HEADERS_1 = OPERATION_1 + "/request/headers";

	/** The header of the first request, on the line 14. */
	private static final String HEADER = "          <header name=\"X-Api-Key\">{apiKey}</header>";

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

}
