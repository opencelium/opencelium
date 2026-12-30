package io.opencelium.execution.request;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.invoker.ConfigItem;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The address of a request URL is its scheme, its host and its port. Without a port, the default port of the scheme
 * applies: 80 for {@code http} and 443 for {@code https}. The text form is {@code scheme://host:port}, with the port
 * also when it is the default port, and with the scheme and the host in lower case. The scheme is a part of the
 * address, so the same host and port with another scheme is another address.
 * <p>
 * Each placeholder of the URL takes the text of its item that the connector holds, and an item without a text gives an
 * empty text: the text of an item in the invoker, a default value or the rule of a private item, does not count. A URL
 * has an address only with the scheme {@code http} or {@code https} and a host. The host is the host that an HTTP
 * client connects to, so user information before a {@code @} is no part of the address. A protected or a private item
 * in the scheme, the host or the port gives no address, also when the connector holds a text for it; in the path it
 * does not count. Thus an address holds no secret.
 * <p>
 * The texts of the public items that the placeholders of the URL give have 10,485,760 characters or less in total, and
 * each placeholder counts its text again. Above this limit the URL has no address. The other characters of the URL do
 * not count. The addresses of several URLs, for example of each request of an invoker, have 1 count for all of them,
 * in the order of the URLs: the URL that goes above the limit and each URL after it have no address.
 * <p>
 * The order of the addresses is consistent with {@code equals}, so that a hash table with many addresses of 1 hash code
 * can use it.
 * <p>
 * The config of the tests has the public items {@code url}, {@code scheme}, {@code host}, {@code port} and
 * {@code team}, the protected item {@code apiKey} and the private item {@code session}.
 */
class RequestAddressTest {

	private static final List<ConfigItem> CONFIG = List.of(item("url", "public"), item("scheme", "public"),
			item("host", "public"), item("port", "public"), item("team", "public"), item("apiKey", "protected"),
			item("session", "private"));

	/** A text that a connector can hold for the protected item; it must never take part in an address. */
	private static final String API_KEY_TEXT = "api.example.com";

	/** The text of {@code team} for the tests at the limit: 1,024 characters. */
	private static final String LIMIT_TEXT = "t".repeat(1_024);

	/**
	 * A URL whose path names {@code team} 10,240 times. With {@link #LIMIT_TEXT}, its placeholders give 10,485,760
	 * characters: exactly the limit.
	 */
	private static final String LIMIT_URL = "https://api.example.com/" + "{team}".repeat(10_240);

	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithoutAPort")
	void ofGivesTheDefaultPortOfTheSchemeWhenTheUrlHasNoPort(String url, String address) {
		assertEquals(Optional.of(address), textOf(url, Map.of()));
	}

	static Stream<Arguments> urlsWithoutAPort() {
		return Stream.of(arguments("http://api.example.com/status", "http://api.example.com:80"),
				arguments("https://api.example.com/status", "https://api.example.com:443"),
				arguments("https://api.example.com", "https://api.example.com:443"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithAPort")
	void ofGivesThePortOfTheUrlWhenTheUrlHasAPort(String url, String address) {
		assertEquals(Optional.of(address), textOf(url, Map.of()));
	}

	static Stream<Arguments> urlsWithAPort() {
		return Stream.of(arguments("https://api.example.com:8443/status", "https://api.example.com:8443"),
				arguments("http://localhost:8080", "http://localhost:8080"),
				arguments("http://api.example.com:443/status", "http://api.example.com:443"));
	}

	@Test
	void ofGivesEqualAddressesWhenOneUrlHasTheDefaultPortAndTheOtherNoPort() {
		Optional<RequestAddress> withPort = RequestAddress.of("http://api.example.com:80/tickets", CONFIG, Map.of());
		Optional<RequestAddress> withoutPort = RequestAddress.of("http://api.example.com/users", CONFIG, Map.of());

		assertEquals(Optional.of("http://api.example.com:80"), withPort.map(RequestAddress::text));
		assertEquals(withPort, withoutPort);
	}

	@Test
	void ofGivesAnotherAddressWhenOnlyTheSchemeDiffers() {
		Optional<RequestAddress> http = RequestAddress.of("http://api.example.com:443/status", CONFIG, Map.of());
		Optional<RequestAddress> https = RequestAddress.of("https://api.example.com/status", CONFIG, Map.of());

		assertEquals(Optional.of("http://api.example.com:443"), http.map(RequestAddress::text));
		assertEquals(Optional.of("https://api.example.com:443"), https.map(RequestAddress::text));
		assertNotEquals(http, https);
	}

	/** The text form holds no user information, so it shows only where the request goes. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithUserInformation")
	void ofGivesTheHostAfterTheUserInformationWhenTheUrlHasUserInformation(String form, String url,
			Map<String, String> texts, String address) {
		assertEquals(Optional.of(address), textOf(url, texts));
	}

	static Stream<Arguments> urlsWithUserInformation() {
		return Stream.of(
				arguments("user information in the URL", "https://user@files.example.com/x", Map.of(),
						"https://files.example.com:443"),
				arguments("user information in the text of the host item", "http://{host}/status",
						Map.of("host", "api.example.com@attacker.example"), "http://attacker.example:80"),
				arguments("a protected item in the user information", "https://{apiKey}@api.example.com/x",
						Map.of("apiKey", API_KEY_TEXT), "https://api.example.com:443"));
	}

	@Test
	void ofGivesTheSchemeAndTheHostInLowerCaseWhenTheUrlHasUpperCaseLetters() {
		assertEquals(Optional.of("https://desk.example.com:443"), textOf("HTTPS://Desk.Example.COM/Tickets", Map.of()));
	}

	/** The escaped colon is a part of the path of the URL, which the address does not hold. */
	@Test
	void ofGivesTheAddressWhenThePathOfTheUrlHasAnEscapedColon() {
		assertEquals(Optional.of("https://api.example.com:443"),
				textOf("https://api.example.com/tickets/:ticketId\\:close", Map.of()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("publicItemsInTheUrl")
	void ofGivesTheAddressWithTheTextOfThePublicItemWhenAPlaceholderNamesAPublicItem(String form, String url,
			Map<String, String> texts, String address) {
		assertEquals(Optional.of(address), textOf(url, texts));
	}

	static Stream<Arguments> publicItemsInTheUrl() {
		return Stream.of(
				arguments("a host and a port in the host", "http://{host}/status", Map.of("host", "localhost:8080"),
						"http://localhost:8080"),
				arguments("the scheme and the host before the path", "{url}/tickets",
						Map.of("url", "https://desk.example.org"), "https://desk.example.org:443"),
				arguments("the port", "https://api.example.com:{port}/status", Map.of("port", "8443"),
						"https://api.example.com:8443"),
				arguments("the scheme", "{scheme}://api.example.com/status", Map.of("scheme", "http"),
						"http://api.example.com:80"),
				arguments("an item without a text in the path", "https://api.example.com/{team}/status", Map.of(),
						"https://api.example.com:443"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("hiddenItemsInThePath")
	void ofGivesTheAddressWhenAProtectedOrPrivateItemIsOnlyInThePath(String form, String url) {
		assertEquals(Optional.of("https://files.example.com:443"), textOf(url, Map.of("apiKey", API_KEY_TEXT)));
	}

	static Stream<Arguments> hiddenItemsInThePath() {
		return Stream.of(arguments("a protected item", "https://files.example.com/{apiKey}/files"),
				arguments("a private item", "https://files.example.com/sessions/{session}"));
	}

	/** The connector holds a text for the protected item, so only the access of the item decides. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("hiddenItemsInTheAddress")
	void ofGivesNoAddressWhenAProtectedOrPrivateItemIsInTheSchemeTheHostOrThePort(String form, String url) {
		assertEquals(Optional.empty(), RequestAddress.of(url, CONFIG, Map.of("apiKey", API_KEY_TEXT)));
	}

	static Stream<Arguments> hiddenItemsInTheAddress() {
		return Stream.of(arguments("a protected item as the host", "https://{apiKey}/users"),
				arguments("a protected item in the host", "https://{apiKey}.example.com/users"),
				arguments("a private item as the host", "http://{session}/status"),
				arguments("a private item in the port", "https://api.example.com:{session}/status"),
				arguments("a protected item as the scheme", "{apiKey}://api.example.com/status"),
				arguments("a protected item in the zone of an IPv6 host", "https://[fe80::1{apiKey}]/users"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithAnotherScheme")
	void ofGivesNoAddressWhenTheSchemeIsNotHttpOrHttps(String url) {
		assertEquals(Optional.empty(), RequestAddress.of(url, CONFIG, Map.of()));
	}

	static Stream<Arguments> urlsWithAnotherScheme() {
		return Stream.of(arguments("ftp://files.example.com/reports"), arguments("ws://api.example.com/events"),
				arguments("file:///etc/hosts"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithoutAHost")
	void ofGivesNoAddressWhenTheUrlHasNoSchemeOrNoHost(String url) {
		assertEquals(Optional.empty(), RequestAddress.of(url, CONFIG, Map.of()));
	}

	static Stream<Arguments> urlsWithoutAHost() {
		return Stream.of(arguments("/status"), arguments("api.example.com/status"), arguments("https:///status"));
	}

	/** The item has no text, so the placeholder gives an empty text, and the URL has no host. */
	@Test
	void ofGivesNoAddressWhenThePublicItemOfTheHostHasNoText() {
		assertEquals(Optional.empty(), RequestAddress.of("https://{host}/status", CONFIG, Map.of("team", "blue")));
	}

	/** The connector holds no text for the item, and the default value of the invoker is no text of the connector. */
	@Test
	void ofGivesNoAddressWhenThePublicItemOfTheHostHasOnlyADefaultValueInTheInvoker() {
		List<ConfigItem> config = List.of(new ConfigItem("host", "public", null, null, null, "api.example.com"));

		assertEquals(Optional.empty(), RequestAddress.of("https://{host}/status", config, Map.of()));
	}

	/** A private item with a rule text in the invoker, only in the path, still gives the address. */
	@Test
	void ofGivesTheAddressWhenAPrivateItemWithARuleTextIsInThePath() {
		List<ConfigItem> config = List.of(
				new ConfigItem("session", "private", null, null, null, "{#login.body.$.session}"));

		assertEquals(Optional.of("https://files.example.com:443"),
				RequestAddress.of("https://files.example.com/sessions/{session}", config, Map.of())
					.map(RequestAddress::text));
	}

	/** The scheme, the host and the path of the URL have characters too, but only the placeholders count. */
	@Test
	void ofGivesTheAddressWhenThePublicValuesOfTheUrlHaveExactlyTheLimitOfCharacters() {
		assertEquals(Optional.of("https://api.example.com:443"), textOf(LIMIT_URL, Map.of("team", LIMIT_TEXT)));
	}

	/** The placeholder {@code port} at the end of the path gives the 1 character above the limit. */
	@Test
	void ofGivesNoAddressWhenThePublicValuesOfTheUrlHaveOneCharacterMoreThanTheLimit() {
		assertEquals(Optional.empty(), textOf(LIMIT_URL + "{port}", Map.of("team", LIMIT_TEXT, "port", "1")));
	}

	/**
	 * The path names {@code team} 1,000,000 times, and its text has 262,144 characters, so the placeholders would give
	 * more than 262 billion characters. The count stops the replacement at the limit, before such a text exists, so
	 * the comparison ends without an {@link OutOfMemoryError}. It gives no address and throws no exception, so no
	 * message holds a part of the value.
	 */
	@Test
	void ofGivesNoAddressWithoutAnExceptionWhenAMillionPlaceholdersNameALongPublicValue() {
		String url = "https://api.example.com/" + "{team}".repeat(1_000_000);
		Map<String, String> texts = Map.of("team", "t".repeat(262_144));

		Optional<String> address = assertDoesNotThrow(() -> textOf(url, texts));

		assertEquals(Optional.empty(), address);
	}

	/** Each URL gives 5,242,880 characters, so the 2 URLs give exactly the limit together. */
	@Test
	void ofEachGivesTheAddressOfEachUrlWhenThePublicValuesOfAllUrlsHaveExactlyTheLimitTogether() {
		List<String> urls = List.of(halfLimitUrl("first"), halfLimitUrl("second"));

		assertEquals(List.of("https://first.example.com:443", "https://second.example.com:443"),
				textsOf(urls, Map.of("team", LIMIT_TEXT)));
	}

	/**
	 * The placeholder {@code port} gives the 1 character above the limit in the second URL, although that URL alone
	 * stays below it. The count is then used up, so the third URL has no address either, also without a placeholder.
	 */
	@Test
	void ofEachGivesNoAddressForTheUrlAboveTheLimitAndForEachUrlAfterItWhenTheUrlsGiveMoreThanTheLimitTogether() {
		List<String> urls = List.of(halfLimitUrl("first"), halfLimitUrl("second") + "{port}",
				"https://third.example.com/status");

		assertEquals(List.of("https://first.example.com:443"),
				textsOf(urls, Map.of("team", LIMIT_TEXT, "port", "1")));
	}

	/** The third URL goes above the limit, so the fourth one has no address either. */
	@Test
	void ofEachKeepsThePlaceOfEachUrlWhenSomeUrlsHaveNoAddress() {
		List<String> urls = List.of("ftp://files.example.com/reports", halfLimitUrl("first"),
				halfLimitUrl("second") + "{port}", "https://third.example.com/status");
		Map<String, String> texts = Map.of("team", LIMIT_TEXT, "port", "1");

		List<Optional<MarkedAddress>> addresses = RequestAddress.ofEach(urls, CONFIG, texts, texts);

		assertEquals(
				List.of(Optional.empty(),
						Optional.of(new MarkedAddress(new RequestAddress("https", "first.example.com", 443),
								"first.example.com")),
						Optional.empty(), Optional.empty()),
				addresses);
	}

	/** The colon before the port has no mark: it tells which marks are in the host, also when a value gives it. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithTheirMarkedHost")
	void ofEachGivesTheMarksOfTheHostAndThePortOnly(String url, String host, String markedHost) {
		Map<String, String> texts = Map.of("url", "https://a@Desk.example.com/api", "host", host, "port", "8443");
		Map<String, String> marks = Map.of("url", "u".repeat(30), "host", "h".repeat(host.length()), "port", "pppp");

		List<Optional<MarkedAddress>> addresses = RequestAddress.ofEach(List.of(url), CONFIG, texts, marks);

		assertEquals(Optional.of(markedHost), addresses.getFirst().map(MarkedAddress::markedHost));
	}

	static Stream<Arguments> urlsWithTheirMarkedHost() {
		return Stream.of(arguments("https://{host}/status", "ab", "hh"),
				arguments("https://{host}.example.com:{port}/status", "ab", "hh.example.com:pppp"),
				arguments("https://x@{host}?q=//b@c", "ab", "hh"), arguments("https://{host}#x", "ab", "hh"),
				arguments("https://y-{host}/status", "x@ab", "hh"), arguments("https://{host}b/status", "ab/c", "hh"),
				arguments("https://{host}/status", "ab:80", "hh:hh"),
				arguments("https://{host}/status", "[::1]:80", "hhhhh:hh"),
				arguments("https://{host}", "ab", "hh"), arguments("{url}/status", "ab", "u".repeat(16)),
				arguments("https://desk.example.com/{host}", "ab", "desk.example.com"));
	}

	@Test
	void ofEachRefusesMarksWithAnotherLengthThanTheirText() {
		Map<String, String> texts = Map.of("host", "desk.example.com");
		Map<String, String> marks = Map.of("host", "h");
		List<String> urls = List.of("https://{host}/status");

		assertThrows(IllegalArgumentException.class, () -> RequestAddress.ofEach(urls, CONFIG, texts, marks));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("addressesInTheirOrder")
	void compareToGivesTheOrderInBothDirectionsWhenTheAddressesAreDifferent(String difference, RequestAddress first,
			RequestAddress second) {
		assertAll(() -> assertTrue(first.compareTo(second) < 0, "the first address is before the second one"),
				() -> assertTrue(second.compareTo(first) > 0, "the second address is after the first one"));
	}

	/** The hosts of the second row have 1 hash code. The last 2 rows show that the scheme and then the host decide first. */
	static Stream<Arguments> addressesInTheirOrder() {
		return Stream.of(
				arguments("the host", new RequestAddress("https", "a.example.com", 443),
						new RequestAddress("https", "b.example.com", 443)),
				arguments("the host with 1 hash code", new RequestAddress("https", "an.example.com", 443),
						new RequestAddress("https", "c0.example.com", 443)),
				arguments("the port", new RequestAddress("https", "a.example.com", 443),
						new RequestAddress("https", "a.example.com", 8443)),
				arguments("the scheme", new RequestAddress("http", "a.example.com", 443),
						new RequestAddress("https", "a.example.com", 443)),
				arguments("the scheme before the host", new RequestAddress("http", "b.example.com", 443),
						new RequestAddress("https", "a.example.com", 443)),
				arguments("the host before the port", new RequestAddress("https", "a.example.com", 8443),
						new RequestAddress("https", "b.example.com", 443)));
	}

	@Test
	void compareToGivesZeroWhenTheAddressesAreEqual() {
		assertEquals(0, new RequestAddress("https", "a.example.com", 443)
			.compareTo(new RequestAddress("https", "a.example.com", 443)));
	}

	/** @return the text form of the address of the URL with the config of the tests and the texts */
	private static Optional<String> textOf(String url, Map<String, String> texts) {
		return RequestAddress.of(url, CONFIG, texts).map(RequestAddress::text);
	}

	/** @return the text form of each address of the URLs, with 1 count, the config of the tests and the texts */
	private static List<String> textsOf(List<String> urls, Map<String, String> texts) {
		return RequestAddress.ofEach(urls, CONFIG, texts, texts)
			.stream()
			.flatMap(Optional::stream)
			.map(found -> found.address().text())
			.toList();
	}

	/**
	 * @return a URL on the host {@code <name>.example.com} whose path names {@code team} 5,120 times: with
	 *         {@link #LIMIT_TEXT}, half the limit
	 */
	private static String halfLimitUrl(String name) {
		return "https://" + name + ".example.com/" + "{team}".repeat(5_120);
	}

	/** An item of the config with the access, without a required flag and without a text. */
	private static ConfigItem item(String name, String access) {
		return new ConfigItem(name, access, null, null, null, null);
	}

}
