package io.opencelium.execution.request;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The form of a proxy URL and of a no-proxy host, and the no-proxy match of the host of a request.
 * <p>
 * A proxy URL has only the scheme {@code http}, a host name or an IPv4 address, and a port from 1 to 65535, which it
 * can leave out for the port 80: no other scheme, no user part, no path, no query, no fragment and no IPv6 address. A
 * host name has labels of 1 to 63 letters, digits and hyphens, without a hyphen at the start or at the end, and at most
 * 253 characters; a last label of digits only makes the host an IPv4 address, 4 numbers from 0 to 255. The length
 * limit of a proxy URL is examined by its callers, not here.
 * <p>
 * A no-proxy host is a host name, an IPv4 address, an IPv6 address without brackets, or {@code *.} and a host name. The
 * host of a request matches a no-proxy host when the 2 are equal, not case-sensitive; {@code *.acme.com} matches each
 * host that ends with {@code .acme.com}, not case-sensitive, and not {@code acme.com} itself. The host of a request
 * comes as {@link URI#getHost()} gives it, so an IPv6 address has brackets there.
 */
class ProxyAddressTest {

	/** A host name of 253 characters: 3 labels of 63 characters, 1 of 61, and the 3 dots. */
	private static final String HOST_253 = "a".repeat(63) + "." + "b".repeat(63) + "." + "c".repeat(63) + "."
			+ "d".repeat(61);

	@ParameterizedTest(name = "{0}")
	@MethodSource("proxyUrls")
	void parseGivesTheHostAndThePortWhenTheProxyUrlHasTheSchemeHttpAHostAndAPort(String proxyUrl,
			ProxyAddress expected) {
		assertEquals(Optional.of(expected), ProxyAddress.parse(proxyUrl));
	}

	static Stream<Arguments> proxyUrls() {
		return Stream.of(arguments("http://proxy.acme.com:3128", new ProxyAddress("proxy.acme.com", 3128)),
				arguments("http://proxy:3128", new ProxyAddress("proxy", 3128)),
				arguments("http://oc-proxy.acme.com:8080", new ProxyAddress("oc-proxy.acme.com", 8080)),
				arguments("http://10.20.30.40:8080", new ProxyAddress("10.20.30.40", 8080)),
				arguments("http://127.0.0.1:3128", new ProxyAddress("127.0.0.1", 3128)),
				arguments("http://proxy.acme.com:1", new ProxyAddress("proxy.acme.com", 1)),
				arguments("http://proxy.acme.com:65535", new ProxyAddress("proxy.acme.com", 65535)));
	}

	@Test
	void parseGivesThePort80WhenTheProxyUrlHasNoPort() {
		assertEquals(Optional.of(new ProxyAddress("proxy.acme.com", 80)), ProxyAddress.parse("http://proxy.acme.com"));
	}

	/** The proxy URL is longer than 255 characters, but that limit belongs to the callers. */
	@Test
	void parseGivesTheHostWhenTheHostNameHas253CharactersAndLabelsOf63Characters() {
		assertEquals(Optional.of(new ProxyAddress(HOST_253, 3128)), ProxyAddress.parse("http://" + HOST_253 + ":3128"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://proxy.acme.com:3128", "socks5://proxy.acme.com:1080", "ftp://proxy.acme.com:21",
			"proxy.acme.com:3128", "//proxy.acme.com:3128", "" })
	void parseGivesNothingWhenTheProxyUrlHasNoSchemeHttp(String proxyUrl) {
		assertEquals(Optional.empty(), ProxyAddress.parse(proxyUrl));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http://:3128", "http://", "http://proxy_acme.com:3128", "http://proxy acme.com:3128",
			"http://-proxy.acme.com:3128", "http://proxy-.acme.com:3128", "http://.acme.com:3128",
			"http://acme.com.:3128", "http://999.20.30.40:3128", "http://10.20.30:3128", "http://10.20.30.40.50:3128",
			"http://010.20.30.40:3128", "http://proxy.123:3128", "http://[::1]:3128", "http://[2001:db8::7]:3128" })
	void parseGivesNothingWhenTheProxyUrlHasNoHostNameAndNoIpv4Address(String proxyUrl) {
		assertEquals(Optional.empty(), ProxyAddress.parse(proxyUrl));
	}

	@Test
	void parseGivesNothingWhenTheHostNameHas254Characters() {
		assertEquals(Optional.empty(), ProxyAddress.parse("http://" + HOST_253 + "d:3128"));
	}

	@Test
	void parseGivesNothingWhenALabelOfTheHostNameHas64Characters() {
		assertEquals(Optional.empty(), ProxyAddress.parse("http://" + "a".repeat(64) + ".acme.com:3128"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http://proxy.acme.com:0", "http://proxy.acme.com:65536", "http://proxy.acme.com:99999",
			"http://proxy.acme.com:port", "http://proxy.acme.com:", "http://proxy.acme.com:-1" })
	void parseGivesNothingWhenThePortIsNotAPortFrom1To65535(String proxyUrl) {
		assertEquals(Optional.empty(), ProxyAddress.parse(proxyUrl));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "http://oc-proxy@proxy.acme.com:3128", "http://proxy.acme.com:3128/proxy",
			"http://proxy.acme.com:3128/", "http://proxy.acme.com:3128?mode=fast", "http://proxy.acme.com:3128#top" })
	void parseGivesNothingWhenTheProxyUrlHasMoreThanTheSchemeTheHostAndThePort(String proxyUrl) {
		assertEquals(Optional.empty(), ProxyAddress.parse(proxyUrl));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "localhost", "api.acme.com", "API.Acme.COM", "10.0.0.7", "127.0.0.1", "::1",
			"2001:db8::7", "*.acme.com", "*.internal" })
	void isNoProxyHostGivesTrueWhenTheTextIsAHostNameAnIpAddressOrAStarDotAndAHostName(String text) {
		assertTrue(ProxyAddress.isNoProxyHost(text));
	}

	@Test
	void isNoProxyHostGivesTrueWhenTheHostNameHas253Characters() {
		assertTrue(ProxyAddress.isNoProxyHost(HOST_253));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "*", "*.", "*acme.com", "acme.*", "api.*.acme.com", "**.acme.com", ".acme.com",
			"acme.com.", "http://acme.com", "acme.com:443", "acme.com/api", "acme_com", "acme com", "-acme.com",
			"999.0.0.7", "10.0.0", "[::1]", "fe80::1%en0" })
	void isNoProxyHostGivesFalseWhenTheTextIsNotAHostNameAnIpAddressOrAStarDotAndAHostName(String text) {
		assertFalse(ProxyAddress.isNoProxyHost(text));
	}

	@Test
	void isNoProxyHostGivesFalseWhenTheHostNameHas254Characters() {
		assertFalse(ProxyAddress.isNoProxyHost(HOST_253 + "d"));
	}

	@Test
	void isNoProxyHostGivesFalseWhenALabelHas64Characters() {
		assertFalse(ProxyAddress.isNoProxyHost("a".repeat(64) + ".acme.com"));
	}

	@ParameterizedTest(name = "{0} matches {1}")
	@MethodSource("equalHosts")
	void bypassesGivesTrueWhenTheHostEqualsANoProxyHostWithoutRegardToCase(String requestHost, String noProxyHost) {
		assertTrue(ProxyAddress.bypasses(requestHost, List.of(noProxyHost)));
	}

	static Stream<Arguments> equalHosts() {
		return Stream.of(arguments("api.acme.com", "api.acme.com"), arguments("API.Acme.com", "api.acme.COM"),
				arguments("localhost", "LOCALHOST"), arguments("10.0.0.7", "10.0.0.7"));
	}

	@ParameterizedTest(name = "{0} matches {1}")
	@MethodSource("hostsBelowTheDomain")
	void bypassesGivesTrueWhenTheHostEndsWithTheDomainOfAStarDotNoProxyHost(String requestHost, String noProxyHost) {
		assertTrue(ProxyAddress.bypasses(requestHost, List.of(noProxyHost)));
	}

	static Stream<Arguments> hostsBelowTheDomain() {
		return Stream.of(arguments("api.acme.com", "*.acme.com"), arguments("deep.api.acme.com", "*.acme.com"),
				arguments("API.ACME.COM", "*.acme.com"), arguments("api.acme.com", "*.ACME.com"));
	}

	@ParameterizedTest(name = "{0} does not match {1}")
	@MethodSource("hostsThatOnlyResembleANoProxyHost")
	void bypassesGivesFalseWhenTheHostOnlyResemblesTheNoProxyHost(String requestHost, String noProxyHost) {
		assertFalse(ProxyAddress.bypasses(requestHost, List.of(noProxyHost)));
	}

	static Stream<Arguments> hostsThatOnlyResembleANoProxyHost() {
		return Stream.of(arguments("acme.com", "*.acme.com"), arguments("badacme.com", "*.acme.com"),
				arguments("api.acme.com.evil.net", "*.acme.com"), arguments("api.acme.com", "*.api.acme.com"),
				arguments("api.acme.com", "acme.com"), arguments("acme.com", "api.acme.com"),
				arguments("127.0.0.1", "localhost"), arguments("10.0.0.70", "10.0.0.7"),
				arguments("110.0.0.7", "10.0.0.7"));
	}

	@Test
	void bypassesGivesFalseWhenTheProxyHasNoNoProxyHost() {
		assertFalse(ProxyAddress.bypasses("api.acme.com", List.of()));
	}

	@Test
	void bypassesGivesTrueWhenAnyNoProxyHostOfTheListMatches() {
		assertTrue(ProxyAddress.bypasses("api.acme.com", List.of("localhost", "*.other.net", "*.acme.com")));
	}

	/** {@link URI#getHost()} gives an IPv6 address of a URL in its brackets, and a no-proxy host has none. */
	@ParameterizedTest(name = "{0} matches {1}")
	@MethodSource("ipv6Hosts")
	void bypassesGivesTrueWhenTheIpv6HostOfTheUrlEqualsAnIpv6NoProxyHost(String url, String noProxyHost) {
		assertTrue(ProxyAddress.bypasses(URI.create(url).getHost(), List.of(noProxyHost)));
	}

	static Stream<Arguments> ipv6Hosts() {
		return Stream.of(arguments("http://[::1]:8080/status", "::1"),
				arguments("https://[2001:db8::7]/status", "2001:db8::7"),
				arguments("https://[2001:DB8::7]/status", "2001:db8::7"));
	}

	@Test
	void bypassesGivesFalseWhenTheIpv6HostOfTheUrlIsAnotherIpv6Address() {
		assertFalse(ProxyAddress.bypasses(URI.create("http://[::2]:8080/status").getHost(), List.of("::1")));
	}

}
