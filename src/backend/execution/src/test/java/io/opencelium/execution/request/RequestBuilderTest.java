package io.opencelium.execution.request;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The Request Builder makes the request of 1 operation of an invoker from the values of a connector. Each placeholder
 * of the URL, of a header value and of the default value of a parameter or a field takes the value of its item, and an
 * item without a value gives an empty text. A backslash before a colon gives the colon. A path parameter takes its
 * default value. The request has each header with a value, and each query parameter and each field with a default
 * value; a JSON body holds each such field with its value in its JSON type and sets the header {@code Content-Type}.
 * A body of each other kind, for example XML, is part of the request too, with its media type as the header
 * {@code Content-Type}.
 * The value of a query parameter is encoded, so a space or an {@code &} in it stays in the 1 value. The request has
 * no header {@code Host}: the client of the request sets it from the URL.
 * <p>
 * Before the request reads a protected value, the builder compares the address of its URL, from the public values
 * alone, with the accepted addresses of the connector. A URL without an address gives no address, and an address that
 * is not accepted gives the new address; in both cases the builder reads no protected value. Without a port, the
 * default port of the scheme applies, so {@code https://api.example.com} has the accepted address
 * {@code https://api.example.com:443}. After the replacement of each value, the URL must still have the address that
 * the builder compared: a protected value that moves the host or the port, or that gives a URL that does not parse,
 * gives no address. The text of a prepared request shows no part of its URL, a header or its body.
 * <p>
 * A computed item is a private item whose text gives its value: the text with the value of each item that a
 * placeholder names, also of another computed item, and with each escape as its character. A placeholder of an item
 * without a value gives an empty text. With {@code encode="base64"}, the value is the Base64 form (RFC 4648, section 4)
 * of the UTF-8 bytes of that text: the encoding comes last. A placeholder of a computed item in the URL, a header, a
 * parameter or a field gives that value. The builder makes the value of an item only for a placeholder that names it.
 * It gets no value of a step item, a private item whose text is 1 step reference, so a placeholder of a step item gives
 * an empty text. A computed item gives no address in the host, and the builder reads no protected value for a URL
 * without an accepted address, also when a computed item names a protected item.
 * <p>
 * The builder limits the values of 1 request. A sequence of computed items, in which each item names the next one, has
 * {@value #MAX_SEQUENCE_LENGTH} computed items or less. The values that the placeholders of 1 request give have
 * {@value #MAX_TOTAL_CHARACTERS} characters or less together, in all places of the request, and a value counts each
 * time that a placeholder gets it. The builder compares the count with the limit before a value goes into a text, so
 * it builds no text above the limit. The value of a computed item does not change during 1 request, so the builder
 * makes it 1 time. A request above a limit gives an {@link IllegalArgumentException} whose message holds no part of a
 * value, also for a sequence far above the limit.
 * <p>
 * The config of the tests has the public items {@code url} and {@code team} and the protected item {@code apiKey}. The
 * connector has the accepted address {@value #API_ADDRESS}. The tests of the computed items add the public item
 * {@code username} and the protected item {@code password}, which the connector gives a value, and the public item
 * {@code region} and the protected item {@code pin}, which the connector gives no value.
 */
class RequestBuilderTest {

	private static final List<ConfigItem> CONFIG = List.of(item("url", "public"), item("team", "public"),
			item("apiKey", "protected"));

	private static final String API_URL = "https://api.example.com";

	private static final String API_ADDRESS = "https://api.example.com:443";

	private static final Set<String> ACCEPTED = Set.of(API_ADDRESS);

	private static final String TEAM = "blue";

	private static final Map<String, String> PUBLIC_VALUES = Map.of("url", API_URL, "team", TEAM);

	/** A value of the protected item that occurs in no other place. */
	private static final String API_KEY = "Key-" + UUID.randomUUID();

	private static final Header API_KEY_HEADER = new Header("X-Api-Key", null, "{apiKey}");

	private static final ObjectMapper JSON = new ObjectMapper();

	private static final String BASE64 = "base64";

	/** The public value of {@code username}, which occurs in no other place. */
	private static final String USERNAME = "user-" + UUID.randomUUID();

	/**
	 * The protected value of {@code password}, which occurs in no other place. It has characters outside ASCII, so the
	 * Base64 form of its UTF-8 bytes differs from the Base64 form of its bytes in a character set of 1 byte.
	 */
	private static final String PASSWORD = "Pässwört-" + UUID.randomUUID();

	/**
	 * The items of {@link #CONFIG} and the items that the tests of the computed items add, without a computed item:
	 * {@code username}, {@code password}, {@code region} and {@code pin}.
	 */
	private static final List<ConfigItem> COMPUTED_ITEMS_CONFIG = Stream.concat(CONFIG.stream(),
			Stream.of(item("username", "public"), item("password", "protected"), item("region", "public"),
					item("pin", "protected")))
		.toList();

	/** The values of {@link #PUBLIC_VALUES} and the value of {@code username}; {@code region} has no value. */
	private static final Map<String, String> COMPUTED_ITEMS_PUBLIC_VALUES = withValue(PUBLIC_VALUES, "username",
			USERNAME);

	/** The value of {@code apiKey} and the value of {@code password}; {@code pin} has no value. */
	private static final Map<String, String> COMPUTED_ITEMS_PROTECTED_VALUES = Map.of("apiKey", API_KEY, "password",
			PASSWORD);

	/** The most computed items in a sequence in which each item names the next one through a placeholder. */
	private static final int MAX_SEQUENCE_LENGTH = 100;

	/**
	 * The most characters that the placeholders of 1 request give together; each value counts each time that a
	 * placeholder gets it.
	 */
	private static final int MAX_TOTAL_CHARACTERS = 10_485_760;

	/** The text of a computed item of a sequence that names the next item 1 time. */
	private static final String ONCE = "{%1$s}";

	/** The text of a computed item of a sequence that names the next item 2 times. */
	private static final String TWICE = "{%1$s}{%1$s}";

	/** The time limit of a request with a sequence of computed items that each name the next item 2 times. */
	private static final Duration SEQUENCE_TIME_LIMIT = Duration.ofSeconds(5);

	/** Half of {@link #MAX_TOTAL_CHARACTERS}. */
	private static final int HALF_OF_THE_LIMIT = MAX_TOTAL_CHARACTERS / 2;

	/** A URL of the accepted address without a placeholder. */
	private static final String FIXED_URL = API_URL + "/status";

	/** The start of the marker of the values of the tests of the limits; a message of a refusal must not hold it. */
	private static final String VALUE_MARKER_START = "Marker-";

	/** A value that occurs in no other place, and the start of each long value of the tests of the limits. */
	private static final String VALUE_MARKER = VALUE_MARKER_START + UUID.randomUUID();

	private final RequestBuilder builder = new RequestBuilder();

	@Test
	void prepareReplacesEachPlaceholderOfTheUrlWithTheValueOfItsItemWhenTheAddressIsAccepted() {
		PreparedRequest request = prepared(get("{url}/teams/{team}/status"), PUBLIC_VALUES);

		assertEquals(URI.create("https://api.example.com/teams/blue/status"), request.uri());
	}

	@Test
	void prepareGivesAnEmptyTextForAPlaceholderWhenItsItemHasNoValue() {
		PreparedRequest request = prepared(get("{url}/teams/{team}/status"), Map.of("url", API_URL));

		assertEquals(URI.create("https://api.example.com/teams//status"), request.uri());
	}

	/** The name of the path parameter ends before the backslash, and the escaped colon stays in the path. */
	@Test
	void prepareReplacesThePathParameterWithItsDefaultValueWhenTheUrlHasAPathParameterAndAnEscapedColon() {
		Request request = new Request("GET", "{url}/tickets/:ticketId\\:close",
				List.of(new Parameter("ticketId", "path", "integer", "int64", true, null, null, null,
						new BigDecimal("7"))),
				List.of(API_KEY_HEADER), null);

		assertEquals(URI.create("https://api.example.com/tickets/7:close"), prepared(request, PUBLIC_VALUES).uri());
	}

	/** {@code filter} has no default value, so the request does not have it. */
	@Test
	void prepareGivesEachQueryParameterWithADefaultValueAndNoOtherWhenTheOperationHasQueryParameters() {
		Request request = new Request("GET", "{url}/tickets",
				List.of(query("state", "string", "open"), query("team", "string", "{team}"),
						query("limit", "integer", new BigDecimal("50")), query("filter", "string", null)),
				List.of(API_KEY_HEADER), null);

		PreparedRequest prepared = prepared(request, PUBLIC_VALUES);

		assertEquals("/tickets", prepared.uri().getPath());
		assertEquals(Set.of("state=open", "team=blue", "limit=50"),
				Set.copyOf(Arrays.asList(prepared.uri().getRawQuery().split("&"))));
	}

	/** {@code X-Trace} has no value, so the request does not have it. */
	@Test
	void prepareGivesEachHeaderWithAValueAndNoHeaderWithoutAValueWhenTheOperationHasHeaders() {
		Request request = new Request("GET", "{url}/status", List.of(),
				List.of(API_KEY_HEADER, new Header("X-Team", null, "Team {team}"), new Header("X-Trace", false, null)),
				null);

		PreparedRequest prepared = prepared(request, PUBLIC_VALUES);

		assertAll(() -> assertEquals(Set.of("x-api-key", "x-team"), headerNamesOf(prepared)),
				() -> assertEquals(API_KEY, headerOf(prepared, "X-Api-Key")),
				() -> assertEquals("Team blue", headerOf(prepared, "X-Team")));
	}

	/** The decoded value is the default value: the {@code &} does not start a second parameter. */
	@Test
	void prepareGivesTheEncodedValueOfAQueryParameterWhenTheValueHasASpaceAndAnAmpersand() {
		Request request = new Request("GET", "{url}/tickets", List.of(query("search", "string", "a b&c")),
				List.of(API_KEY_HEADER), null);

		PreparedRequest prepared = prepared(request, PUBLIC_VALUES);

		assertEquals(Map.of("search", "a b&c"), decodedQueryOf(prepared));
	}

	/** The client of the request refuses a header {@code Host} and sets it from the URL itself. */
	@Test
	void prepareGivesNoHeaderHostWhenTheOperationHasAHeaderHostWithAValue() {
		Request request = new Request("GET", "{url}/status", List.of(),
				List.of(API_KEY_HEADER, new Header("Host", null, "other.example.net")), null);

		PreparedRequest prepared = prepared(request, PUBLIC_VALUES);

		assertAll(() -> assertEquals(Set.of("x-api-key"), headerNamesOf(prepared)),
				() -> assertEquals("api.example.com", prepared.uri().getHost()));
	}

	/** {@code note} has no default value, so the body does not have it. */
	@Test
	void prepareGivesTheJsonBodyOfEachFieldWithADefaultValueWhenTheBodyIsJson() {
		Body body = new Body("application/json", "object", null,
				List.of(field("subject", "string", "{team} status"), field("priority", "integer", new BigDecimal("3")),
						field("notify", "boolean", Boolean.TRUE), field("note", "string", null)),
				null);
		Request request = new Request("POST", "{url}/tickets", List.of(), List.of(API_KEY_HEADER), body);

		PreparedRequest prepared = prepared(request, PUBLIC_VALUES);

		assertAll(() -> assertEquals("POST", prepared.method()),
				() -> assertEquals("application/json", headerOf(prepared, "Content-Type")),
				() -> assertEquals(JSON.readTree("{\"subject\": \"blue status\", \"priority\": 3, \"notify\": true}"),
						JSON.readTree(prepared.body())));
	}

	/** The root element {@code status} has the child element {@code team} with the value of its placeholder. */
	@Test
	void prepareGivesTheXmlBodyWithItsMediaTypeAsTheContentTypeWhenTheBodyIsXml() throws Exception {
		Body body = new Body("application/xml", null, null, List.of(new Field("status", null, "object", null, true,
				null, List.of(field("team", "string", "{team}")), null, null)), null);
		Request request = new Request("POST", "{url}/status", List.of(), List.of(API_KEY_HEADER), body);

		PreparedRequest prepared = prepared(request, PUBLIC_VALUES);

		assertEquals("application/xml", headerOf(prepared, "Content-Type"));
		assertNotNull(prepared.body(), "the body");
		DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		Element root = factory.newDocumentBuilder()
			.parse(new ByteArrayInputStream(prepared.body().getBytes(StandardCharsets.UTF_8)))
			.getDocumentElement();
		Node team = root.getElementsByTagName("team").item(0);
		assertAll(() -> assertEquals("status", root.getTagName()), () -> assertNotNull(team, "the element team"),
				() -> assertEquals("blue", team == null ? null : team.getTextContent()));
	}

	@Test
	void prepareGivesNoBodyAndNoContentTypeWhenTheOperationHasNoBody() {
		PreparedRequest prepared = prepared(get("{url}/status"), PUBLIC_VALUES);

		assertAll(() -> assertEquals("GET", prepared.method()), () -> assertNull(prepared.body()),
				() -> assertFalse(headerNamesOf(prepared).contains("content-type"), "a header Content-Type"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithoutAnAddress")
	void prepareGivesNoAddressAndReadsNoProtectedValueWhenTheUrlHasNoAddress(String form, String url) {
		RecordingValues protectedValues = new RecordingValues();

		RequestPreparation preparation = builder.prepare(get(url), CONFIG, PUBLIC_VALUES, ACCEPTED, protectedValues);

		assertInstanceOf(RequestPreparation.NoAddress.class, preparation);
		assertEquals(0, protectedValues.calls(), "the reads of the protected values");
	}

	static Stream<Arguments> urlsWithoutAnAddress() {
		return Stream.of(arguments("a protected item in the host", "https://{apiKey}.example.com/status"),
				arguments("another scheme", "ftp://api.example.com/status"));
	}

	/**
	 * The path names {@code team} 42 times, and its text has 250,000 characters, so the public values of the URL give
	 * 10,500,000 characters: above the limit of 10,485,760. The comparison of the address counts them, so the request
	 * has no address, and the builder reads no protected value.
	 */
	@Test
	void prepareGivesNoAddressAndReadsNoProtectedValueWhenThePublicValuesOfTheUrlAreAboveTheLimit() {
		RecordingValues protectedValues = new RecordingValues();
		Map<String, String> publicValues = Map.of("url", API_URL, "team", "t".repeat(250_000));

		RequestPreparation preparation = builder.prepare(get("{url}/" + "{team}".repeat(42)), CONFIG, publicValues,
				ACCEPTED, protectedValues);

		assertInstanceOf(RequestPreparation.NoAddress.class, preparation);
		assertEquals(0, protectedValues.calls(), "the reads of the protected values");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("newAddresses")
	void prepareGivesTheNewAddressAndReadsNoProtectedValueWhenTheAddressIsNotAccepted(String form, String url,
			String address) {
		RecordingValues protectedValues = new RecordingValues();

		RequestPreparation preparation = builder.prepare(get("{url}/status"), CONFIG, Map.of("url", url, "team", TEAM),
				ACCEPTED, protectedValues);

		assertEquals(address, assertInstanceOf(RequestPreparation.NewAddress.class, preparation).address().text());
		assertEquals(0, protectedValues.calls(), "the reads of the protected values");
	}

	static Stream<Arguments> newAddresses() {
		return Stream.of(arguments("another host", "https://api.example.net", "https://api.example.net:443"),
				arguments("another scheme", "http://api.example.com", "http://api.example.com:80"),
				arguments("another port", "https://api.example.com:8443", "https://api.example.com:8443"));
	}

	/** The protected value is in the request, so the builder read it once, after the address was accepted. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("acceptedUrls")
	void prepareGivesTheRequestWithTheProtectedValueWhenTheAddressIsAcceptedWithTheDefaultPort(String form,
			String url) {
		RecordingValues protectedValues = new RecordingValues();

		RequestPreparation preparation = builder.prepare(get(url), CONFIG, PUBLIC_VALUES, ACCEPTED, protectedValues);

		PreparedRequest request = assertInstanceOf(RequestPreparation.Prepared.class, preparation).request();
		assertEquals(API_KEY, headerOf(request, "X-Api-Key"));
		assertEquals(1, protectedValues.calls(), "the reads of the protected values");
	}

	static Stream<Arguments> acceptedUrls() {
		return Stream.of(arguments("the host of a public item", "{url}/status"),
				arguments("a URL without a port", "https://api.example.com/status"),
				arguments("a URL with the default port", "https://api.example.com:443/status"));
	}

	/**
	 * The protected item is in the user information, so the URL has the accepted address before the replacement of the
	 * protected value. The value then moves the host or the port, or the URL with it does not parse.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("protectedValuesThatChangeTheUrl")
	void prepareGivesNoAddressWhenAProtectedValueChangesTheAddressOfTheUrl(String form, String url, String apiKey) {
		RequestPreparation preparation = builder.prepare(get(url), CONFIG, PUBLIC_VALUES, ACCEPTED,
				() -> Map.of("apiKey", apiKey));

		assertInstanceOf(RequestPreparation.NoAddress.class, preparation);
	}

	static Stream<Arguments> protectedValuesThatChangeTheUrl() {
		return Stream.of(
				arguments("a slash and a question mark move the host", "https://{apiKey}@api.example.com/status",
						"attacker.example.net/x?"),
				arguments("a number sign moves the host", "https://{apiKey}@api.example.com/status",
						"attacker.example.net#"),
				arguments("an at sign and a slash in the password move the host",
						"https://user:{apiKey}@api.example.com/status", "x@attacker.example.net/"),
				arguments("an at sign, a port and a slash move the port", "https://{apiKey}@api.example.com/status",
						"x@api.example.com:8443/"),
				arguments("a space gives a URL that does not parse", "https://{apiKey}@api.example.com/status",
						"Key with a space"));
	}

	/** The protected value has only letters, digits and hyphens, so the URL keeps the address that was compared. */
	@Test
	void prepareGivesTheRequestWithTheComparedAddressWhenAProtectedValueIsInTheUserInformation() {
		PreparedRequest request = prepared(get("https://{apiKey}@api.example.com/status"), PUBLIC_VALUES);

		assertEquals(Optional.of(API_ADDRESS),
				RequestAddress.of(request.uri().toString(), List.of(), Map.of()).map(RequestAddress::text));
	}

	@Test
	void prepareGivesARequestWhoseTextShowsNoUrlHeaderOrBodyWhenTheRequestHoldsAProtectedValue() {
		Body body = new Body("application/json", "object", null, List.of(field("subject", "string", "{team} status")),
				null);
		Request request = new Request("POST", "{url}/teams/{team}/status", List.of(), List.of(API_KEY_HEADER), body);

		String text = prepared(request, PUBLIC_VALUES).toString();

		assertAll(() -> assertFalse(text.contains(API_KEY), "the protected value in " + text),
				() -> assertFalse(text.contains("api.example.com"), "the host in " + text),
				() -> assertFalse(text.contains(TEAM), "the public value in " + text));
	}

	/** {@code basicAuth} names the public item {@code username} and the protected item {@code password}. */
	@Test
	void prepareGivesTheBase64OfTheUtf8BytesOfTheComputedValueWhenAComputedItemHasEncodeBase64() {
		PreparedRequest prepared = preparedWithComputedItems(getWithHeader("Authorization", "Basic {basicAuth}"),
				computed("basicAuth", BASE64, "{username}:{password}"));

		assertEquals("Basic " + base64(USERNAME + ":" + PASSWORD), headerOf(prepared, "Authorization"));
	}

	@Test
	void prepareGivesTheTextWithTheValueOfEachItemWhenAComputedItemHasNoEncode() {
		PreparedRequest prepared = preparedWithComputedItems(getWithHeader("X-Account", "{account}"),
				computed("account", null, "{team}/{username}/{apiKey}"));

		assertEquals(TEAM + "/" + USERNAME + "/" + API_KEY, headerOf(prepared, "X-Account"));
	}

	/** The text of a computed item can have no placeholder. */
	@Test
	void prepareGivesTheBase64OfTheTextWhenAComputedItemWithEncodeHasNoPlaceholder() {
		PreparedRequest prepared = preparedWithComputedItems(getWithHeader("X-Client", "{client}"),
				computed("client", BASE64, "desk-client"));

		assertEquals(base64("desk-client"), headerOf(prepared, "X-Client"));
	}

	/** The connector gives no value to the public item {@code region} and to the protected item {@code pin}. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("computedItemsWithItemsWithoutAValue")
	void prepareGivesAnEmptyTextForAPlaceholderOfAComputedItemWhenItsItemHasNoValue(String form, String encode,
			String expected) {
		PreparedRequest prepared = preparedWithComputedItems(getWithHeader("X-Account", "{account}"),
				computed("account", encode, "{username}:{region}:{pin}"));

		assertEquals(expected, headerOf(prepared, "X-Account"));
	}

	static Stream<Arguments> computedItemsWithItemsWithoutAValue() {
		return Stream.of(arguments("without encode", null, USERNAME + "::"),
				arguments("with encode base64", BASE64, base64(USERNAME + "::")));
	}

	/**
	 * {@code authorization} names {@code basicAuth}, which has {@code encode} and names {@code credentials}, and each
	 * of them names an item after it in the config. The Base64 form is of the text of {@code basicAuth} after the
	 * replacement of its placeholder, and {@code authorization} takes that Base64 form without a second encoding.
	 */
	@Test
	void prepareEncodesTheTextAfterTheReplacementOfEachPlaceholderWhenAComputedItemWithEncodeNamesAnotherComputedItem() {
		PreparedRequest prepared = preparedWithComputedItems(getWithHeader("Authorization", "{authorization}"),
				computed("authorization", null, "Basic {basicAuth}"), computed("basicAuth", BASE64, "{credentials}"),
				computed("credentials", null, "{username}:{password}"));

		assertEquals("Basic " + base64(USERNAME + ":" + PASSWORD), headerOf(prepared, "Authorization"));
	}

	/** The same text with escapes gives the brace and the colon, also before the encoding. */
	@Test
	void prepareGivesTheBraceAndTheColonOfEachEscapeWhenTheTextOfAComputedItemHasEscapes() {
		Request request = new Request("GET", "{url}/status", List.of(),
				List.of(new Header("X-Literal", null, "{literal}"), new Header("X-Encoded", null, "{encoded}")), null);

		PreparedRequest prepared = preparedWithComputedItems(request, computed("literal", null, "\\{team} {team}\\:1"),
				computed("encoded", BASE64, "\\{team} {team}\\:1"));

		String text = "{team} " + TEAM + ":1";
		assertAll(() -> assertEquals(text, headerOf(prepared, "X-Literal")),
				() -> assertEquals(base64(text), headerOf(prepared, "X-Encoded")));
	}

	@Test
	void prepareGivesTheComputedValuesInThePathAQueryParameterAndABodyFieldWhenTheyNameComputedItems() {
		Body body = new Body("application/json", "object", null, List.of(field("auth", "string", "{basicAuth}")),
				null);
		Request request = new Request("POST", "{url}/teams/{slug}/tickets",
				List.of(query("account", "string", "{account}")), List.of(API_KEY_HEADER), body);

		PreparedRequest prepared = preparedWithComputedItems(request, computed("slug", null, "{team}-{username}"),
				computed("account", null, "{username} {team}"), computed("basicAuth", BASE64, "{username}:{password}"));

		assertAll(() -> assertEquals("/teams/" + TEAM + "-" + USERNAME + "/tickets", prepared.uri().getPath()),
				() -> assertEquals(Map.of("account", USERNAME + " " + TEAM), decodedQueryOf(prepared)),
				() -> assertEquals(JSON.createObjectNode().put("auth", base64(USERNAME + ":" + PASSWORD)),
						JSON.readTree(prepared.body())));
	}

	/** The request holds the value of the computed item, and a log line of the request must not show it. */
	@Test
	void prepareGivesARequestWhoseTextShowsNoComputedValueWhenAHeaderHoldsAComputedItemWithEncode() {
		String value = base64(USERNAME + ":" + PASSWORD);
		PreparedRequest prepared = preparedWithComputedItems(getWithHeader("Authorization", "Basic {basicAuth}"),
				computed("basicAuth", BASE64, "{username}:{password}"));
		assertEquals("Basic " + value, headerOf(prepared, "Authorization"), "the header with the computed value");

		String text = prepared.toString();

		assertAll(() -> assertFalse(text.contains(value), "the computed value in " + text),
				() -> assertFalse(text.contains(PASSWORD), "the protected value in " + text));
	}

	/**
	 * The step item {@code accessToken} has a step reference as its text, and no placeholder of the request names it.
	 * The builder makes the value of an item only for a placeholder that names it, so the step item does not stop the
	 * request.
	 */
	@Test
	void prepareGivesTheRequestWithTheComputedValueWhenTheConfigHasAStepItemThatNoPlaceholderNames() {
		PreparedRequest prepared = preparedWithComputedItems(getWithHeader("Authorization", "Basic {basicAuth}"),
				computed("basicAuth", BASE64, "{username}:{password}"),
				stepItem("accessToken", "{#login.body.$.access_token}"));

		assertEquals("Basic " + base64(USERNAME + ":" + PASSWORD), headerOf(prepared, "Authorization"));
	}

	/**
	 * The step item {@code accessToken} gets its value from the response of the authentication step {@code login}. The
	 * builder gets no value of a step item, so a placeholder of the step item gives an empty text.
	 */
	@Test
	void prepareGivesAnEmptyTextForAPlaceholderOfAStepItemWhenAComputedItemNamesIt() {
		PreparedRequest prepared = preparedWithComputedItems(getWithHeader("Authorization", "{bearer}"),
				computed("bearer", null, "Bearer {accessToken}"),
				stepItem("accessToken", "{#login.body.$.access_token}"));

		assertEquals("Bearer ", headerOf(prepared, "Authorization"));
	}

	/**
	 * The header of the request names the computed item {@code basicAuth}, which names the protected item
	 * {@code password}, so its value needs the protected values. The URL has a new address or no address, also with
	 * a computed item in the host, so the builder reads no protected value. A computed item is private, so it gives no
	 * address in the host, also when its text names only public items.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithoutAnAcceptedAddress")
	void prepareReadsNoProtectedValueWhenTheRequestHasAComputedItemAndTheUrlHasNoAcceptedAddress(String form,
			String url, Class<? extends RequestPreparation> result) {
		RecordingValues protectedValues = new RecordingValues();
		Request request = new Request("GET", url, List.of(),
				List.of(new Header("Authorization", null, "Basic {basicAuth}")), null);

		RequestPreparation preparation = builder.prepare(request,
				computedItemsConfig(computed("basicAuth", BASE64, "{username}:{password}"),
						computed("tenant", null, "{team}")),
				COMPUTED_ITEMS_PUBLIC_VALUES, ACCEPTED, protectedValues);

		assertInstanceOf(result, preparation);
		assertEquals(0, protectedValues.calls(), "the reads of the protected values");
	}

	static Stream<Arguments> urlsWithoutAnAcceptedAddress() {
		return Stream.of(
				arguments("a new address", "https://api.example.net/status", RequestPreparation.NewAddress.class),
				arguments("another scheme", "ftp://api.example.com/status", RequestPreparation.NoAddress.class),
				arguments("the computed item with the protected item in the host",
						"https://{basicAuth}.example.com/status", RequestPreparation.NoAddress.class),
				arguments("a computed item with a public item in the host", "https://{tenant}.example.com/status",
						RequestPreparation.NoAddress.class));
	}

	/** The last computed item names {@code base}, so each item of the sequence has the base value. */
	@Test
	void prepareGivesTheValueOfTheFirstItemWhenASequenceOf100ComputedItemsEachNameTheNextOne() {
		PreparedRequest prepared = assertInstanceOf(RequestPreparation.Prepared.class,
				prepareWithBase(getWithFixedUrl("X-Sequence", "{link0}"), VALUE_MARKER,
						sequence(MAX_SEQUENCE_LENGTH, ONCE)))
			.request();

		assertEquals(VALUE_MARKER, headerOf(prepared, "X-Sequence"));
	}

	/** The message of the exception holds no part of the base value, which each item of the sequence has. */
	@Test
	void prepareThrowsIllegalArgumentExceptionWhenASequenceOf101ComputedItemsEachNameTheNextOne() {
		Request request = getWithFixedUrl("X-Sequence", "{link0}");
		List<ConfigItem> sequence = sequence(MAX_SEQUENCE_LENGTH + 1, ONCE);

		IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> prepareWithBase(request, VALUE_MARKER, sequence));

		assertNoValueIn(refused);
	}

	/** The URL has no placeholder, so the value of {@code base} in the header is the only value that counts. */
	@Test
	void prepareGivesTheRequestWhenThePlaceholdersGiveExactlyTheLimitOfCharacters() {
		PreparedRequest prepared = assertInstanceOf(RequestPreparation.Prepared.class,
				prepareWithBase(getWithFixedUrl("X-Big", "{base}"), valueOfLength(MAX_TOTAL_CHARACTERS), List.of()))
			.request();

		String header = headerOf(prepared, "X-Big");
		assertNotNull(header, "the header X-Big");
		assertEquals(MAX_TOTAL_CHARACTERS, header.length(), "the characters of the header X-Big");
	}

	/**
	 * The URL has no placeholder, so the value of {@code base} in the header is the only value that counts. The
	 * message of the exception holds no part of the value.
	 */
	@Test
	void prepareThrowsIllegalArgumentExceptionWhenThePlaceholdersGiveOneCharacterMoreThanTheLimit() {
		Request request = getWithFixedUrl("X-Big", "{base}");
		String value = valueOfLength(MAX_TOTAL_CHARACTERS + 1);

		IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> prepareWithBase(request, value, List.of()));

		assertNoValueIn(refused);
	}

	/**
	 * The URL names the path parameter {@code p} 11 times, and its default value is the public item {@code base} with
	 * 1,048,576 characters. The value goes into the URL at each {@code :p}, and each copy counts, so the URL gives more
	 * than the limit although the placeholder of the default value gives its value 1 time. The message of the exception
	 * holds no part of the value.
	 */
	@Test
	void prepareThrowsIllegalArgumentExceptionWhenElevenCopiesOfAPathParameterGiveMoreThanTheLimit() {
		Request request = new Request("GET", FIXED_URL + "/" + ":p".repeat(11),
				List.of(new Parameter("p", "path", "string", null, true, null, null, null, "{base}")), List.of(), null);
		String value = valueOfLength(1_048_576);

		IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> prepareWithBase(request, value, List.of()));

		assertNoValueIn(refused);
	}

	/**
	 * The computed item {@code chunk} has a text of 1,048,576 characters without a placeholder, and the header names it
	 * 11 times. Each placeholder counts its value, so the header gives 11,534,336 characters. The message of the
	 * exception holds no part of the value.
	 */
	@Test
	void prepareThrowsIllegalArgumentExceptionWhenElevenPlaceholdersOfAComputedItemGiveMoreThanTheLimit() {
		Request request = getWithFixedUrl("X-Chunks", "{chunk}".repeat(11));
		List<ConfigItem> chunk = List.of(computed("chunk", null, valueOfLength(1_048_576)));

		IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> prepareWithBase(request, "", chunk));

		assertNoValueIn(refused);
	}

	/**
	 * Each computed item names the next one 2 times, so the value of {@code link0} would be 2^18 times the base value
	 * of 43 characters: 11,272,192 characters, more than the limit already without the values of the other items. The
	 * message of the exception holds no part of a value.
	 */
	@Test
	void prepareThrowsIllegalArgumentExceptionWhenComputedItemsThatEachNameTheNextOneTwiceGiveMoreThanTheLimit() {
		Request request = getWithFixedUrl("X-Sequence", "{link0}");
		List<ConfigItem> sequence = sequence(18, TWICE);

		IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> prepareWithBase(request, VALUE_MARKER, sequence));

		assertNoValueIn(refused);
	}

	/**
	 * Each of the 40 computed items names the next one 2 times, and the base value is empty, so each value is empty.
	 * The value of a computed item does not change during 1 request, so the builder makes each item 1 time: 40 values.
	 * A builder that makes an item again for each placeholder that names it makes 2^40 values and does not end in the
	 * time limit, so the test runs the builder with a time limit.
	 */
	@Test
	void prepareGivesTheEmptyValueWithinTheTimeLimitWhen40ComputedItemsEachNameTheNextOneTwice() {
		Request request = getWithFixedUrl("X-Sequence", "{link0}");
		List<ConfigItem> sequence = sequence(40, TWICE);

		PreparedRequest prepared = assertTimeoutPreemptively(SEQUENCE_TIME_LIMIT,
				() -> assertInstanceOf(RequestPreparation.Prepared.class, prepareWithBase(request, "", sequence))
					.request());

		assertEquals("", headerOf(prepared, "X-Sequence"));
	}

	/**
	 * Each of the 30 computed items names the next one 2 times, and the base value has 43 characters, so the value of
	 * {@code link0} would have 43 × 2^30 characters. The builder compares the count with the limit before a value goes
	 * into a text, so it refuses the request without such a text. A builder that builds the text first and compares
	 * its length after it runs out of memory or out of the time limit. The message of the exception holds no part of a
	 * value.
	 */
	@Test
	void prepareThrowsIllegalArgumentExceptionWithinTheTimeLimitWhen30ComputedItemsEachNameTheNextOneTwice() {
		Request request = getWithFixedUrl("X-Sequence", "{link0}");
		List<ConfigItem> sequence = sequence(30, TWICE);

		Throwable failure = assertTimeoutPreemptively(SEQUENCE_TIME_LIMIT,
				() -> failureOf(() -> prepareWithBase(request, VALUE_MARKER, sequence)));

		assertNoValueIn(assertInstanceOf(IllegalArgumentException.class, failure));
	}

	/**
	 * A sequence of 100,000 computed items is far above the limit. The builder refuses it before it reaches the end of
	 * the sequence, so the request gives no {@link StackOverflowError}. The message of the exception holds no part of
	 * the base value, which each item of the sequence has.
	 */
	@Test
	void prepareThrowsIllegalArgumentExceptionWhenASequenceOf100000ComputedItemsEachNameTheNextOne() {
		Request request = getWithFixedUrl("X-Sequence", "{link0}");
		List<ConfigItem> sequence = sequence(100_000, ONCE);

		IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> prepareWithBase(request, VALUE_MARKER, sequence));

		assertNoValueIn(refused);
	}

	/**
	 * The first place gets the public item {@code first} and the second place gets the item {@code second}. No other
	 * placeholder of the request names an item, so only the 2 values count.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("twoPlaces")
	void prepareGivesTheRequestWhenTwoPlacesTogetherGiveExactlyTheLimitOfCharacters(String form, Request request,
			String secondAccess) {
		RequestPreparation preparation = prepareWithTwoValues(request, secondAccess, HALF_OF_THE_LIMIT,
				HALF_OF_THE_LIMIT);

		assertInstanceOf(RequestPreparation.Prepared.class, preparation);
	}

	/**
	 * The first place gets 1 character more than half of the limit, and the second place half of the limit. Each
	 * value alone is below the limit, but the request is 1 character above it. The message of the exception holds no
	 * part of a value.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("twoPlaces")
	void prepareThrowsIllegalArgumentExceptionWhenTwoPlacesTogetherGiveOneCharacterMoreThanTheLimit(String form,
			Request request, String secondAccess) {
		IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> prepareWithTwoValues(request, secondAccess, HALF_OF_THE_LIMIT + 1, HALF_OF_THE_LIMIT));

		assertNoValueIn(refused);
	}

	static Stream<Arguments> twoPlaces() {
		Header first = new Header("X-First", null, "{first}");
		Header second = new Header("X-Second", null, "{second}");
		Body body = new Body("application/json", "object", null, List.of(field("second", "string", "{second}")),
				null);
		return Stream.of(
				arguments("a header and the path of the URL",
						new Request("GET", FIXED_URL + "/{second}", List.of(), List.of(first), null), "public"),
				arguments("a header and another header",
						new Request("GET", FIXED_URL, List.of(), List.of(first, second), null), "public"),
				arguments("a header and a query parameter",
						new Request("GET", FIXED_URL, List.of(query("second", "string", "{second}")), List.of(first),
								null),
						"public"),
				arguments("a header and a field of the body",
						new Request("POST", FIXED_URL, List.of(), List.of(first), body), "public"),
				arguments("a public value in a header and a protected value in another header",
						new Request("GET", FIXED_URL, List.of(), List.of(first, second), null), "protected"));
	}

	/**
	 * The preparation of the request with the items of {@link #CONFIG}, the public item {@code first} and the item
	 * {@code second} with the access, each with a value of the length, for the accepted address.
	 */
	private RequestPreparation prepareWithTwoValues(Request request, String secondAccess, int firstLength,
			int secondLength) {
		List<ConfigItem> config = Stream
			.concat(CONFIG.stream(), Stream.of(item("first", "public"), item("second", secondAccess)))
			.toList();
		Map<String, String> publicValues = withValue(PUBLIC_VALUES, "first", valueOfLength(firstLength));
		String second = valueOfLength(secondLength);
		boolean secondIsPublic = "public".equals(secondAccess);
		Map<String, String> protectedValues = secondIsPublic ? Map.of("apiKey", API_KEY)
				: Map.of("apiKey", API_KEY, "second", second);
		return builder.prepare(request, config, secondIsPublic ? withValue(publicValues, "second", second)
				: publicValues, ACCEPTED, () -> protectedValues);
	}

	/**
	 * The failure of the action, or {@code null} when it ends without one. An {@link OutOfMemoryError} is a result too:
	 * JUnit ends the whole test run for it, and the memory that the action used is free again after its end.
	 */
	private static Throwable failureOf(Runnable action) {
		try {
			action.run();
			return null;
		}
		catch (Throwable failure) {
			return failure;
		}
	}

	/**
	 * The preparation of the request with the items of {@link #CONFIG}, the public item {@code base} with the value,
	 * and the computed items, for the accepted address.
	 */
	private RequestPreparation prepareWithBase(Request request, String baseValue, List<ConfigItem> computedItems) {
		List<ConfigItem> config = Stream
			.concat(Stream.concat(CONFIG.stream(), Stream.of(item("base", "public"))), computedItems.stream())
			.toList();
		return builder.prepare(request, config, withValue(PUBLIC_VALUES, "base", baseValue), ACCEPTED,
				() -> Map.of("apiKey", API_KEY));
	}

	/**
	 * The computed items {@code link0} to {@code link<count - 1>}: the text of each item names the next item, and the
	 * text of the last item names the public item {@code base}.
	 *
	 * @param count        the number of computed items
	 * @param placeholders the text of each item with {@code %1$s} for the name of the next item
	 */
	private static List<ConfigItem> sequence(int count, String placeholders) {
		List<ConfigItem> items = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			String next = i == count - 1 ? "base" : "link" + (i + 1);
			items.add(computed("link" + i, null, placeholders.formatted(next)));
		}
		return items;
	}

	/** A value of the length: the marker of the values, followed by the character {@code x}. */
	private static String valueOfLength(int length) {
		return VALUE_MARKER + "x".repeat(length - VALUE_MARKER.length());
	}

	/** A {@code GET} request to the accepted address with a URL without a placeholder, with 1 header and no body. */
	private static Request getWithFixedUrl(String name, String value) {
		return new Request("GET", FIXED_URL, List.of(), List.of(new Header(name, null, value)), null);
	}

	/** The message of the refusal holds no part of a value: not the start of the marker and no run of {@code x}. */
	private static void assertNoValueIn(IllegalArgumentException refused) {
		String message = String.valueOf(refused.getMessage());
		assertAll(() -> assertFalse(message.contains(VALUE_MARKER_START), "the marker of the values in " + message),
				() -> assertFalse(message.contains("xxxx"), "a part of a long value in " + message));
	}

	/**
	 * The request of the builder with the config of {@link #computedItemsConfig} and the values of the connector for
	 * the tests of the computed items; it must have an accepted address.
	 */
	private PreparedRequest preparedWithComputedItems(Request request, ConfigItem... privateItems) {
		RequestPreparation preparation = builder.prepare(request, computedItemsConfig(privateItems),
				COMPUTED_ITEMS_PUBLIC_VALUES, ACCEPTED, () -> COMPUTED_ITEMS_PROTECTED_VALUES);
		return assertInstanceOf(RequestPreparation.Prepared.class, preparation).request();
	}

	/** The items of {@link #COMPUTED_ITEMS_CONFIG}, followed by the private items. */
	private static List<ConfigItem> computedItemsConfig(ConfigItem... privateItems) {
		return Stream.concat(COMPUTED_ITEMS_CONFIG.stream(), Stream.of(privateItems)).toList();
	}

	/** The values and 1 more value. */
	private static Map<String, String> withValue(Map<String, String> values, String name, String value) {
		Map<String, String> more = new HashMap<>(values);
		more.put(name, value);
		return Map.copyOf(more);
	}

	/** A {@code GET} request to <code>{url}/status</code> with 1 header and no body. */
	private static Request getWithHeader(String name, String value) {
		return new Request("GET", "{url}/status", List.of(), List.of(new Header(name, null, value)), null);
	}

	/** A computed item: a private item with its text and its encoding, or none. */
	private static ConfigItem computed(String name, String encode, String text) {
		return new ConfigItem(name, "private", null, encode, null, text);
	}

	/** A step item: a private item whose text is 1 step reference, without a lifetime. */
	private static ConfigItem stepItem(String name, String stepReference) {
		return new ConfigItem(name, "private", null, null, null, stepReference);
	}

	/** The Base64 form of RFC 4648, section 4, with padding, of the UTF-8 bytes of the text. */
	private static String base64(String text) {
		return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
	}

	/** The request of the builder for the request with the public values, which must have an accepted address. */
	private PreparedRequest prepared(Request request, Map<String, String> publicValues) {
		RequestPreparation preparation = builder.prepare(request, CONFIG, publicValues, ACCEPTED,
				() -> Map.of("apiKey", API_KEY));
		return assertInstanceOf(RequestPreparation.Prepared.class, preparation).request();
	}

	/** A {@code GET} request with the URL, the header {@code X-Api-Key} with the protected item, and no body. */
	private static Request get(String url) {
		return new Request("GET", url, List.of(), List.of(API_KEY_HEADER), null);
	}

	/** Each query parameter of the URL by its decoded name, with its decoded value. */
	private static Map<String, String> decodedQueryOf(PreparedRequest request) {
		return Stream.of(request.uri().getRawQuery().split("&"))
			.map(parameter -> parameter.split("=", 2))
			.collect(Collectors.toMap(parts -> URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
					parts -> URLDecoder.decode(parts.length == 2 ? parts[1] : "", StandardCharsets.UTF_8)));
	}

	/** The names of the headers of the request in lower case: a header name is not case-sensitive. */
	private static Set<String> headerNamesOf(PreparedRequest request) {
		return request.headers().keySet().stream().map(name -> name.toLowerCase(Locale.ROOT))
			.collect(Collectors.toSet());
	}

	/** The value of the header with the name, not case-sensitive; {@code null} when the request lacks it. */
	private static String headerOf(PreparedRequest request, String name) {
		return request.headers().entrySet().stream()
			.filter(header -> header.getKey().equalsIgnoreCase(name))
			.map(Map.Entry::getValue)
			.findFirst()
			.orElse(null);
	}

	private static ConfigItem item(String name, String access) {
		return new ConfigItem(name, access, null, null, null, null);
	}

	/** A query parameter that is not required, with the default value in its JSON type, or none. */
	private static Parameter query(String name, String type, Object value) {
		return new Parameter(name, "query", type, null, false, null, null, null, value);
	}

	/** A field of a body that is not required, with the default value in its JSON type, or none. */
	private static Field field(String name, String type, Object value) {
		return new Field(name, null, type, null, false, null, null, null, value);
	}

	/** The protected values of the connector, with the number of reads. */
	private static final class RecordingValues implements Supplier<Map<String, String>> {

		private int calls;

		@Override
		public Map<String, String> get() {
			calls++;
			return Map.of("apiKey", API_KEY);
		}

		int calls() {
			return calls;
		}

	}

}
