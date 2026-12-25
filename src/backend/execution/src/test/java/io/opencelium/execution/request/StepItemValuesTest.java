package io.opencelium.execution.request;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import io.opencelium.execution.testsupport.fixture.HashCodes;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The Request Builder gives the values of the step items to a request. A step item is a private item whose text is 1
 * step reference, and its value is the text that the step reference found in the response of its authentication step.
 * A placeholder of a step item gets that value in the URL, a header, a parameter and a field, also in the text of a
 * computed item, and the {@code encode} of the computed item applies last. A step item without a value gives an empty
 * text. A step item is private, so a step item in the host gives no address, and a step value that moves the host of
 * the URL gives no address too. The text of the step values shows no value. Many step items whose names have 1 hash code
 * do not make the step values slow.
 * <p>
 * The config of the tests has the public items {@code url} and {@code clientId}, the protected item
 * {@code clientSecret}, the step items {@code accessToken}, {@code sessionId} and {@code tenantHost}, and the computed
 * items {@code bearer} (<code>Bearer {accessToken}</code>) and {@code basicAuth}
 * (<code>{clientId}:{accessToken}</code> with {@code encode="base64"}). The connector has the accepted address
 * {@value #API_ADDRESS}.
 */
class StepItemValuesTest {

	private static final String API_URL = "https://api.example.com";

	private static final String API_ADDRESS = "https://api.example.com:443";

	private static final Set<String> ACCEPTED = Set.of(API_ADDRESS);

	private static final String BASE64 = "base64";

	/** The public value of {@code clientId}, which occurs in no other place. */
	private static final String CLIENT_ID = "client-" + UUID.randomUUID();

	/** The protected value of {@code clientSecret}, which occurs in no other place. */
	private static final String CLIENT_SECRET = "Secret-" + UUID.randomUUID();

	/** The value of the step item {@code accessToken}, which occurs in no other place. */
	private static final String TOKEN = "Token-" + UUID.randomUUID();

	/** The value of the step item {@code sessionId}, which occurs in no other place. */
	private static final String SESSION = "Session-" + UUID.randomUUID();

	private static final Map<String, String> PUBLIC_VALUES = Map.of("url", API_URL, "clientId", CLIENT_ID);

	private static final List<ConfigItem> CONFIG = List.of(item("url", "public"), item("clientId", "public"),
			item("clientSecret", "protected"), stepItem("accessToken", "{#login.body.$.access_token}"),
			stepItem("sessionId", "{#login.body.$.session}"), stepItem("tenantHost", "{#login.body.$.host}"),
			computed("bearer", null, "Bearer {accessToken}"), computed("basicAuth", BASE64, "{clientId}:{accessToken}"));

	private static final StepItemValues STEP_VALUES = new StepItemValues(
			Map.of("accessToken", TOKEN, "sessionId", SESSION));

	private static final ObjectMapper JSON = new ObjectMapper();

	private final RequestBuilder builder = new RequestBuilder();

	@Test
	void prepareGivesTheValueOfTheStepItemWhenAHeaderNamesAStepItem() {
		PreparedRequest prepared = prepared(getWithHeader("Authorization", "Bearer {accessToken}"), STEP_VALUES);

		assertEquals("Bearer " + TOKEN, headerOf(prepared, "Authorization"));
	}

	@Test
	void prepareGivesTheValueOfTheStepItemWhenAComputedItemNamesAStepItem() {
		PreparedRequest prepared = prepared(getWithHeader("Authorization", "{bearer}"), STEP_VALUES);

		assertEquals("Bearer " + TOKEN, headerOf(prepared, "Authorization"));
	}

	/** The Base64 form is of the text of {@code basicAuth} with the public value and the step value. */
	@Test
	void prepareEncodesTheTextWithTheStepValueWhenAComputedItemWithEncodeBase64NamesAStepItem() {
		PreparedRequest prepared = prepared(getWithHeader("Authorization", "Basic {basicAuth}"), STEP_VALUES);

		assertEquals("Basic " + base64(CLIENT_ID + ":" + TOKEN), headerOf(prepared, "Authorization"));
	}

	/** The step values have no value of {@code accessToken}. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("placesOfAStepItem")
	void prepareGivesAnEmptyTextForAPlaceholderOfAStepItemWhenTheStepItemHasNoValue(String form, String headerValue,
			String expected) {
		PreparedRequest prepared = prepared(getWithHeader("Authorization", headerValue),
				new StepItemValues(Map.of("sessionId", SESSION)));

		assertEquals(expected, headerOf(prepared, "Authorization"));
	}

	static Stream<Arguments> placesOfAStepItem() {
		return Stream.of(arguments("in a header", "Bearer {accessToken}", "Bearer "),
				arguments("through a computed item", "{bearer}", "Bearer "),
				arguments("through a computed item with encode base64", "{basicAuth}", base64(CLIENT_ID + ":")));
	}

	@Test
	void prepareGivesTheStepValuesInThePathAQueryParameterAndABodyFieldWhenTheyNameStepItems() {
		Body body = new Body("application/json", "object", null, List.of(field("token", "{accessToken}")), null);
		Request request = new Request("POST", "{url}/sessions/{sessionId}/status",
				List.of(new Parameter("session", "query", "string", null, false, null, null, null, "{sessionId}")),
				List.of(), body);

		PreparedRequest prepared = prepared(request, STEP_VALUES);

		assertAll(() -> assertEquals("/sessions/" + SESSION + "/status", prepared.uri().getPath()),
				() -> assertEquals(Map.of("session", SESSION), decodedQueryOf(prepared)),
				() -> assertEquals(JSON.createObjectNode().put("token", TOKEN), JSON.readTree(prepared.body())));
	}

	/**
	 * The step value would give the host or the port of the accepted address, but a step item is private, so the URL
	 * has no address before the builder reads a value. The builder reads no protected value.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithAStepItemInTheAddress")
	void prepareGivesNoAddressAndReadsNoProtectedValueWhenAStepItemIsInTheHostOrThePort(String form, String url,
			String stepValue) {
		RecordingValues protectedValues = new RecordingValues();

		RequestPreparation preparation = builder.prepare(getWithUrl(url), CONFIG, PUBLIC_VALUES, ACCEPTED,
				protectedValues, new StepItemValues(Map.of("tenantHost", stepValue, "accessToken", TOKEN)));

		assertInstanceOf(RequestPreparation.NoAddress.class, preparation);
		assertEquals(0, protectedValues.calls(), "the reads of the protected values");
	}

	static Stream<Arguments> urlsWithAStepItemInTheAddress() {
		return Stream.of(arguments("a step item in the host", "https://{tenantHost}/status", "api.example.com"),
				arguments("a step item in the port", "https://api.example.com:{tenantHost}/status", "443"));
	}

	@Test
	void prepareGivesTheNewAddressAndReadsNoProtectedValueWhenTheRequestWithStepValuesHasANewAddress() {
		RecordingValues protectedValues = new RecordingValues();

		RequestPreparation preparation = builder.prepare(getWithUrl("https://api.example.net/status"), CONFIG,
				PUBLIC_VALUES, ACCEPTED, protectedValues, STEP_VALUES);

		assertEquals("https://api.example.net:443",
				assertInstanceOf(RequestPreparation.NewAddress.class, preparation).address().text());
		assertEquals(0, protectedValues.calls(), "the reads of the protected values");
	}

	/**
	 * The step item is in the user information, so the URL has the accepted address before the replacement of the step
	 * value. The step value then moves the host.
	 */
	@Test
	void prepareGivesNoAddressWhenAStepValueMovesTheHostOfTheUrl() {
		RequestPreparation preparation = builder.prepare(getWithUrl("https://{accessToken}@api.example.com/status"),
				CONFIG, PUBLIC_VALUES, ACCEPTED, () -> Map.of("clientSecret", CLIENT_SECRET),
				new StepItemValues(Map.of("accessToken", "attacker.example.net/x?")));

		assertInstanceOf(RequestPreparation.NoAddress.class, preparation);
	}

	@Test
	void prepareGivesTheProtectedValueAndTheStepValueWhenARequestNamesBoth() {
		Request request = new Request("GET", "{url}/status", List.of(),
				List.of(new Header("X-Client-Secret", null, "{clientSecret}"),
						new Header("Authorization", null, "Bearer {accessToken}")),
				null);

		PreparedRequest prepared = prepared(request, STEP_VALUES);

		assertAll(() -> assertEquals(CLIENT_SECRET, headerOf(prepared, "X-Client-Secret")),
				() -> assertEquals("Bearer " + TOKEN, headerOf(prepared, "Authorization")));
	}

	@Test
	void toStringShowsNoValueWhenTheStepValuesHoldAToken() {
		String text = STEP_VALUES.toString();

		assertAll(() -> assertFalse(text.contains(TOKEN), "the value of accessToken in " + text),
				() -> assertFalse(text.contains(SESSION), "the value of sessionId in " + text));
	}

	@Test
	void constructorEndsInAShortTimeWhenManyNamesOfStepItemsHaveOneHashCode() {
		Map<String, String> values = HashCodes.textsWithOneHashCode(131_072)
			.collect(Collectors.toMap(Function.identity(), name -> SESSION));

		StepItemValues stepValues = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> new StepItemValues(values));

		assertEquals(values, stepValues.values());
	}

	/** The request of the builder with the step values, which must have an accepted address. */
	private PreparedRequest prepared(Request request, StepItemValues stepValues) {
		RequestPreparation preparation = builder.prepare(request, CONFIG, PUBLIC_VALUES, ACCEPTED,
				() -> Map.of("clientSecret", CLIENT_SECRET), stepValues);
		return assertInstanceOf(RequestPreparation.Prepared.class, preparation).request();
	}

	/** A {@code GET} request to <code>{url}/status</code> with 1 header and no body. */
	private static Request getWithHeader(String name, String value) {
		return new Request("GET", "{url}/status", List.of(), List.of(new Header(name, null, value)), null);
	}

	/** A {@code GET} request to the URL with the header <code>Authorization: {bearer}</code> and no body. */
	private static Request getWithUrl(String url) {
		return new Request("GET", url, List.of(), List.of(new Header("Authorization", null, "{bearer}")), null);
	}

	/** The value of the header with the name, not case-sensitive; {@code null} when the request lacks it. */
	private static String headerOf(PreparedRequest request, String name) {
		return request.headers().entrySet().stream()
			.filter(header -> header.getKey().equalsIgnoreCase(name))
			.map(Map.Entry::getValue)
			.findFirst()
			.orElse(null);
	}

	/** Each query parameter of the URL by its decoded name, with its decoded value. */
	private static Map<String, String> decodedQueryOf(PreparedRequest request) {
		return Stream.of(request.uri().getRawQuery().split("&"))
			.map(parameter -> parameter.split("=", 2))
			.collect(Collectors.toMap(parts -> URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
					parts -> URLDecoder.decode(parts.length == 2 ? parts[1] : "", StandardCharsets.UTF_8)));
	}

	/** The Base64 form of RFC 4648, section 4, with padding, of the UTF-8 bytes of the text. */
	private static String base64(String text) {
		return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
	}

	private static ConfigItem item(String name, String access) {
		return new ConfigItem(name, access, null, null, null, null);
	}

	/** A computed item: a private item with its text and its encoding, or none. */
	private static ConfigItem computed(String name, String encode, String text) {
		return new ConfigItem(name, "private", null, encode, null, text);
	}

	/** A step item: a private item whose text is 1 step reference, without a lifetime. */
	private static ConfigItem stepItem(String name, String stepReference) {
		return new ConfigItem(name, "private", null, null, null, stepReference);
	}

	/** A field of a body that is not required, of the type {@code string}, with the default value. */
	private static Field field(String name, String value) {
		return new Field(name, null, "string", null, false, null, null, null, value);
	}

	/** The protected values of the connector, with the number of reads. */
	private static final class RecordingValues implements Supplier<Map<String, String>> {

		private int calls;

		@Override
		public Map<String, String> get() {
			calls++;
			return Map.of("clientSecret", CLIENT_SECRET);
		}

		int calls() {
			return calls;
		}

	}

}
