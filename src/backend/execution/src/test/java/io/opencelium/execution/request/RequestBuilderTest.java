package io.opencelium.execution.request;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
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
 * The config of the tests has the public items {@code url} and {@code team} and the protected item {@code apiKey}. The
 * connector has the accepted address {@value #API_ADDRESS}.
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
