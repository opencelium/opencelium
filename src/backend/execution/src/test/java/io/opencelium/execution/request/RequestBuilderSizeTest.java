package io.opencelium.execution.request;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;
import io.opencelium.execution.testsupport.assertion.MemoryAssertions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The Request Builder refuses a request that is larger than the largest request of the caller. The size is the number of
 * bytes that the request has at the end: the URL with the encoded parameters, the name and the value of each header, and
 * the body in UTF-8 with each escape. The values of the items count and so does the fixed text of the invoker. The
 * builder stops at the part that goes above the limit, and the message of the refusal holds no part of a value.
 */
class RequestBuilderSizeTest {

	private static final String URL = "https://api.example.com/status";

	/** A value that occurs in no other place. The end has characters that each kind of a body writes in another way. */
	private static final String VALUE = "Value-" + UUID.randomUUID() + " \u0001\t\"<&>é中😀";

	private static final SharedConnector CONNECTOR = new SharedConnector(
			List.of(new ConfigItem("text", "public", null, null, null, null)), List.of(), Map.of("text", VALUE),
			Set.of("https://api.example.com:443"));

	private static final int LONG_TEXT_CHARACTERS = 1_000_000;

	private final RequestBuilder builder = new RequestBuilder();

	@ParameterizedTest(name = "{0}")
	@MethodSource("requests")
	void prepareGivesTheRequestWhenItHasExactlyTheLargestSize(String form, Request request) {
		long size = sizeOf(prepared(request, Long.MAX_VALUE));

		assertEquals(size, sizeOf(prepared(request, size)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("requests")
	void prepareThrowsIllegalArgumentExceptionWhenTheRequestIsOneByteLargerThanTheLargestSize(String form,
			Request request) {
		long size = sizeOf(prepared(request, Long.MAX_VALUE));

		IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> prepare(request, size - 1));

		String message = String.valueOf(refused.getMessage());
		assertFalse(message.contains("Value-"), "a part of the value in " + message);
	}

	static Stream<Arguments> requests() {
		Field value = field("value", "{text}");
		Field fixed = field("fixed", "A fixed text with \u0001, \", é and 中.");
		return Stream.of(arguments("a URL without a parameter", get(List.of(), List.of())),
				arguments("a query parameter", get(List.of(parameter("q", "query")), List.of())),
				arguments("a path parameter",
						new Request("GET", URL + "/:p/:p", List.of(parameter("p", "path")), List.of(), null)),
				arguments("a header", get(List.of(), List.of(new Header("X-Fixed", null, "A fixed text.")))),
				arguments("a JSON body with a value", post("application/json", value)),
				arguments("a JSON body with a fixed text", post("application/json", fixed)),
				arguments("a GraphQL body",
						new Request("POST", URL, List.of(), List.of(),
								new Body("application/json", null, Boolean.TRUE, List.of(field("query", "{ teams { id } }")),
										null))),
				arguments("an XML body with an attribute and a text",
						post("application/xml", new Field("note", null, "object", null, true, null,
								List.of(field("@title", "{text}"), field("#text", "{text}")), null, null))),
				arguments("a form", post("application/x-www-form-urlencoded", value, fixed)),
				arguments("a multipart body", post("multipart/form-data", value, fixed)),
				arguments("a text body without a field", post("text/plain")));
	}

	/** 2 placeholders get the 600 characters of the computed item, and the limit is 1,000 characters. */
	@Test
	void prepareThrowsIllegalArgumentExceptionWhenTheValuesOfThePlaceholdersHaveMoreCharactersThanTheLimitOfTheCaller() {
		SharedConnector connector = new SharedConnector(
				List.of(new ConfigItem("computed", "private", null, null, null, "x".repeat(600))), List.of(), Map.of(),
				Set.of("https://api.example.com:443"));
		Request request = post("application/json", field("first", "{computed}"), field("second", "{computed}"));

		assertThrows(IllegalArgumentException.class,
				() -> builder.prepare(request, connector, Map::of, new StepItemValues(Map.of()),
						new HeldSizes(Long.MAX_VALUE, Long.MAX_VALUE, 1_000)));
	}

	/**
	 * The text has a character that takes more characters in the request, and the largest size is much smaller than the
	 * text. The builder needs memory for the text of the field, and none for the text of the full request.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("requestsWithALongText")
	void prepareMakesNoFullRequestWhenTheRequestIsMuchLargerThanTheLargestSize(String form, Request request) {
		assertThrows(IllegalArgumentException.class, () -> prepare(request, 1_000));

		MemoryAssertions.assertAllocatesLessThan(3L * LONG_TEXT_CHARACTERS,
				() -> assertThrows(IllegalArgumentException.class, () -> prepare(request, 1_000)));
	}

	static Stream<Arguments> requestsWithALongText() {
		String quotes = "\"".repeat(LONG_TEXT_CHARACTERS);
		return Stream.of(
				arguments("a query parameter",
						get(List.of(new Parameter("q", "query", "string", null, null, null, null, null, quotes)), List.of())),
				arguments("a JSON body",
						post("application/json", field("fixed", "\u0001".repeat(LONG_TEXT_CHARACTERS)))),
				arguments("a JSON body with an object",
						post("application/json", new Field("meta", null, "object", null, true, null,
								List.of(field("fixed", quotes)), null, null))),
				arguments("an XML body",
						post("application/xml", new Field("note", null, "object", null, true, null,
								List.of(field("@title", quotes)), null, null))),
				arguments("a form", post("application/x-www-form-urlencoded", field("fixed", quotes))),
				arguments("a multipart body", post("multipart/form-data", field("fixed", quotes))));
	}

	private PreparedRequest prepared(Request request, long maxBytes) {
		return assertInstanceOf(RequestPreparation.Prepared.class, prepare(request, maxBytes)).request();
	}

	private RequestPreparation prepare(Request request, long maxBytes) {
		return builder.prepare(request, CONNECTOR, Map::of, new StepItemValues(Map.of()),
				new HeldSizes(maxBytes, Long.MAX_VALUE, RequestLimits.MAX_CHARACTERS));
	}

	private static long sizeOf(PreparedRequest request) {
		long headers = request.headers()
			.entrySet()
			.stream()
			.mapToLong(header -> bytesOf(header.getKey()) + bytesOf(header.getValue()))
			.sum();
		return bytesOf(request.uri().toString()) + headers + (request.body() == null ? 0 : bytesOf(request.body()));
	}

	private static long bytesOf(String text) {
		return text.getBytes(StandardCharsets.UTF_8).length;
	}

	private static Request get(List<Parameter> parameters, List<Header> headers) {
		return new Request("GET", URL, parameters, headers, null);
	}

	private static Request post(String mediaType, Field... fields) {
		return new Request("POST", URL, List.of(), List.of(), new Body(mediaType, null, null, List.of(fields), null));
	}

	private static Parameter parameter(String name, String in) {
		return new Parameter(name, in, "string", null, true, null, null, null, "{text}");
	}

	private static Field field(String name, String value) {
		return new Field(name, null, "string", null, null, null, null, null, value);
	}

}
