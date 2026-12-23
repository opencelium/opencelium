package io.opencelium.execution.request;

import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The address of the URL of a raw request node is its scheme, its host and its port, before a run gives the values of
 * its references. Without a port, the default port of the scheme applies. A reference or a {@code :name} part in the
 * scheme, the host or the port gives no address, because only a run knows where the request goes. In each other part of
 * the URL, the user information before the host, the path, the query and the fragment, it does not count.
 * <p>
 * No character in the path, the query or the fragment changes the address, also a character that a URL does not permit,
 * for example a space. Such a character before the path, for example a backslash before an at sign, gives no address,
 * because 2 readers of the URL can then find 2 hosts. The same applies to a character outside ASCII, for example a wide
 * slash, and to a brace, because a raw request has no placeholder. A backslash before a colon gives the colon, and
 * <code>{##</code> is text and no reference.
 * <p>
 * A character in a reference divides no URL, so a slash or an at sign in its path starts no path and ends no user
 * information.
 */
class RequestNodeAddressTest {

	@ParameterizedTest(name = "{0}")
	@MethodSource("urlsWithAnAddress")
	void ofGivesTheAddressWhenNoReferenceAndNoNameIsInTheSchemeTheHostOrThePort(String url, String address) {
		assertEquals(Optional.of(address), RequestNodeAddress.of(url).map(RequestAddress::text));
	}

	static Stream<Arguments> urlsWithAnAddress() {
		String chat = "https://chat.example.com:443";
		return Stream.of(arguments("https://chat.example.com/messages", chat),
				arguments("http://chat.example.com", "http://chat.example.com:80"),
				arguments("HTTPS://Chat.Example.COM:8443/Messages", "https://chat.example.com:8443"),
				arguments("https://chat.example.com\\:8443/messages", "https://chat.example.com:8443"),
				arguments("https://chat.example.com/{#global.team}/messages", chat),
				arguments("https://chat.example.com/{#createChannel_1.rs.body.$.id}", chat),
				arguments("https://chat.example.com/{#webhook.body.$['a}/@evil.example/']}", chat),
				arguments("https://chat.example.com/messages?team={#global.team}", chat),
				arguments("https://chat.example.com?team={#global.team}", chat),
				arguments("https://chat.example.com/messages#{#global.team}", chat),
				arguments("https://chat.example.com/messages?text=New ticket", chat),
				arguments("https://chat.example.com/{##messages", chat),
				arguments("https://chat.example.com/channels/:channel", chat),
				arguments("https://chat.example.com/tickets/:id\\:close", chat),
				arguments("https://chat.example.com:8443/:team/{#global.channel}?at=:time",
						"https://chat.example.com:8443"),
				arguments("https://{#global.user}@chat.example.com/messages", chat),
				arguments("https://{#global.user}:{#global.password}@chat.example.com:8443/messages",
						"https://chat.example.com:8443"));
	}

	/** The host is the host that an HTTP client connects to, also when another part of the URL has the form of a host. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://chat.example.com@evil.example/messages",
			"https://chat.example.com:443@evil.example/messages", "https://{#global.user}@evil.example/messages",
			"https://evil.example/@chat.example.com/messages", "https://evil.example?@chat.example.com/messages",
			"https://evil.example#@chat.example.com/messages" })
	void ofGivesTheHostOfTheRequestWhenAnotherPartOfTheUrlHasTheFormOfAHost(String url) {
		assertEquals(Optional.of("https://evil.example:443"), RequestNodeAddress.of(url).map(RequestAddress::text));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{#global.chatUrl}", "{#global.chatUrl}/messages",
			"{#global.scheme}://chat.example.com/messages", "http{#global.scheme}://chat.example.com/messages",
			"https://{#global.host}", "https://{#global.host}/messages", "https://{#global.team}.example.com/messages",
			"https://chat.{#global.domain}:8443/messages", "https://chat.example.com{#global.domain}",
			"https://chat.example.com{#global.domain}/messages", "https://user@{#global.host}/messages",
			"https://chat.example.com:{#global.port}/messages", "https://chat.example.com:44{#global.port}/messages",
			"https://[fe80::1{#global.zone}]/messages", "https://{#webhook.body.$['@chat.example.com/']}/messages",
			"https://{#webhook.body.$['a/b']}.example.com/messages" })
	void ofGivesNoAddressWhenAReferenceIsInTheSchemeTheHostOrThePort(String url) {
		assertEquals(Optional.empty(), RequestNodeAddress.of(url));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { ":scheme://chat.example.com/messages", "https://:host/messages",
			"https://:team.example.com/messages", "https://chat.example.com:port", "https://chat.example.com:port/messages",
			"https://chat.example.com:port/channels/:channel" })
	void ofGivesNoAddressWhenANamePartIsInTheSchemeTheHostOrThePort(String url) {
		assertEquals(Optional.empty(), RequestNodeAddress.of(url));
	}

	/** One reader of such a URL ends the host at the character, and another one takes the text after the at sign. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://evil.example\\@chat.example.com/messages",
			"https://chat.example.com\\@evil.example/messages", "https://evil.example{##@chat.example.com/messages",
			"https://evil.example\uFF0F@chat.example.com/messages", "https://{host}/messages" })
	void ofGivesNoAddressWhenACharacterBeforeThePathIsNotPermitted(String url) {
		assertEquals(Optional.empty(), RequestNodeAddress.of(url));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "ftp://chat.example.com/messages", "chat.example.com/messages", "/messages",
			"https:///messages" })
	void ofGivesNoAddressWhenTheUrlHasNoHostOrAnotherSchemeThanHttpAndHttps(String url) {
		assertEquals(Optional.empty(), RequestNodeAddress.of(url));
	}

}
