package io.opencelium.execution.request;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.PlaceholderText;

/**
 * The address of a request URL: its scheme, its host and its port. The address is what a kept credential of a connector
 * may reach, so a request goes only to an address that the connector accepts. A URL has an address only with the scheme
 * {@code http} or {@code https} and a host; without a port, the default port of the scheme applies. A text of an item
 * that the invoker does not mark as public never takes part in an address, so an address holds no secret.
 * <p>
 * An OpenCelium user can choose many hosts with 1 hash code. A {@link java.util.HashSet} still finds an address in a short
 * time, but only because the addresses have an order. A set of {@link java.util.Set#copyOf} does not use the order.
 *
 * @param scheme the scheme in lower case: {@code http} or {@code https}
 * @param host   the host in lower case
 * @param port   the port of the URL, or the default port of the scheme when the URL gives none
 */
public record RequestAddress(String scheme, String host, int port) implements Comparable<RequestAddress> {

	private static final String HTTP = "http";

	private static final String HTTPS = "https";

	private static final int HTTP_PORT = 80;

	private static final int HTTPS_PORT = 443;

	private static final int MAX_PORT = 65535;

	private static final Comparator<RequestAddress> ORDER = Comparator.comparing(RequestAddress::scheme)
		.thenComparing(RequestAddress::host)
		.thenComparingInt(RequestAddress::port);

	/**
	 * The text that stands for a value that must not take part in an address, for example the value of an item that the
	 * invoker does not mark as public: an escaped octet. The URL syntax allows it in the path, the query and the user
	 * information, but not in a scheme, a host name or a port. So when such a value is in one of these 3 places, the URL
	 * has no host or does not parse, and it has no address. The zone of an IPv6 address is the one place in a host where
	 * an escaped octet is allowed, so a host with a percent sign has no address either.
	 */
	static final String HIDDEN_VALUE = "%00";

	/**
	 * @throws NullPointerException     when a component is {@code null}
	 * @throws IllegalArgumentException when the scheme is not {@code http} or {@code https} in lower case, when the
	 *                                  host is empty or not in lower case, or when the port is not between 1 and 65535
	 */
	public RequestAddress {
		Objects.requireNonNull(scheme, "scheme");
		Objects.requireNonNull(host, "host");
		if (!(scheme.equals(HTTP) || scheme.equals(HTTPS)) || host.isEmpty()
				|| !host.equals(host.toLowerCase(Locale.ROOT)) || port < 1 || port > MAX_PORT) {
			throw new IllegalArgumentException("The scheme, the host or the port is not valid for an address.");
		}
	}

	/**
	 * Gives the address of the URL of a request of an invoker after the replacement of its placeholders. Each
	 * placeholder takes the text of its item that the connector holds, and an item without a text gives an empty text;
	 * the text of an item in the config, a default value or the rule of a private item, does not count. A backslash
	 * before an opening brace or a colon gives that character. The host is the host that an HTTP client connects to,
	 * so user information before a {@code @} is no part of the address.
	 * <p>
	 * An invoker can name 1 public item millions of times in 1 URL, so the texts of the public items that the
	 * placeholders give have a limit of {@value RequestLimits#MAX_CHARACTERS} characters in total, the limit of the values
	 * of 1 request. Each placeholder counts its text again, also in the path, and the other characters of the URL do
	 * not count. The count comes before a text goes into the URL, so the method never builds a text longer than the URL
	 * and the limit.
	 *
	 * @param url    the URL of a request as the invoker gives it, with its placeholders and escapes
	 * @param config the items of the config of the invoker; only the access of each item counts
	 * @param texts  the text of each item of the connector that core keeps as a text, by item name
	 * @return the address; nothing when the scheme is not {@code http} or {@code https}, when the URL has no host or
	 *         a host with a percent sign, when the URL does not parse, when it has an incorrect placeholder or a step
	 *         reference, when the texts of the public items that its placeholders give are above the limit, or when an
	 *         item that the invoker does not mark as public is in the scheme, the host or the port
	 */
	public static Optional<RequestAddress> of(String url, List<ConfigItem> config, Map<String, String> texts) {
		Objects.requireNonNull(url, "url");
		return of(url, sharedOf(config, texts));
	}

	/**
	 * Gives the address as {@link #of(String, List, Map)} does, for a caller that asks for many URLs of 1 connector. The
	 * work depends only on the URL, and not on the number of the items.
	 *
	 * @param url       the URL of a request as the invoker gives it, with its placeholders and escapes
	 * @param connector the items and the public values of the connector
	 * @return the address; nothing in the same cases
	 */
	public static Optional<RequestAddress> of(String url, SharedConnector connector) {
		return addressOf(url, new Replacement(connector));
	}

	/**
	 * Gives the address of each of several request URLs of 1 connector, for example of each request of its invoker.
	 * Each URL has the address that {@link #of} gives it, but 1 count of the texts of the public items is for all URLs
	 * together, in the order of the list. The URL whose texts take the count above the limit has no address, and each
	 * URL after it has none either, so the method stops there. Thus thousands of URLs give no more work and no more
	 * address texts than the URLs and the limit.
	 *
	 * @param urls   the URLs of the requests as the invoker gives them, with their placeholders and escapes
	 * @param config the items of the config of the invoker; only the access of each item counts
	 * @param texts  the text of each item of the connector that core keeps as a text, by item name
	 * @return the address of each URL that has one, each address 1 time, in the order of its first URL
	 */
	public static List<RequestAddress> allOf(List<String> urls, List<ConfigItem> config, Map<String, String> texts) {
		Objects.requireNonNull(urls, "urls");
		Replacement replacement = new Replacement(sharedOf(config, texts));
		Set<RequestAddress> addresses = new LinkedHashSet<>();
		for (String url : urls) {
			if (replacement.isAboveTheLimit()) {
				break;
			}
			addressOf(Objects.requireNonNull(url, "url"), replacement).ifPresent(addresses::add);
		}
		return List.copyOf(addresses);
	}

	private static SharedConnector sharedOf(List<ConfigItem> config, Map<String, String> texts) {
		Objects.requireNonNull(config, "config");
		Objects.requireNonNull(texts, "texts");
		return new SharedConnector(config, List.of(), texts, Set.of());
	}

	/** Compares the schemes, then the hosts and then the ports. The result is 0 only for equal addresses. */
	@Override
	public int compareTo(RequestAddress other) {
		return ORDER.compare(this, other);
	}

	/** @return the address as {@code scheme://host:port}, with the port also when it is the default port */
	public String text() {
		return scheme + "://" + host + ":" + port;
	}

	/** The address of 1 URL, whose placeholders the replacement replaces and counts. */
	static Optional<RequestAddress> addressOf(String url, Replacement replacement) {
		String replaced;
		try {
			replaced = PlaceholderText.replacePlaceholders(url, replacement);
		}
		catch (IllegalArgumentException incorrectPlaceholderOrAboveTheLimit) {
			return Optional.empty();
		}
		return ofPlainUrl(replaced);
	}

	/**
	 * Gives the address of a URL in which each character stands for itself: it has no placeholder and no escape.
	 *
	 * @param url the URL, with {@link #HIDDEN_VALUE} at the place of each value that must not take part in the address
	 * @return the address; nothing for a URL that does not parse, that has another scheme than {@code http} and
	 *         {@code https} or no host, and for one with a hidden value in the scheme, the host or the port
	 */
	static Optional<RequestAddress> ofPlainUrl(String url) {
		URI uri;
		try {
			uri = new URI(url);
		}
		catch (URISyntaxException notAUri) {
			return Optional.empty();
		}
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		String host = uri.getHost();
		if (host == null || host.indexOf('%') >= 0 || !(scheme.equals(HTTP) || scheme.equals(HTTPS))) {
			return Optional.empty();
		}
		int port = uri.getPort() == -1 ? defaultPort(scheme) : uri.getPort();
		if (port < 1 || port > MAX_PORT) {
			return Optional.empty();
		}
		return Optional.of(new RequestAddress(scheme, host.toLowerCase(Locale.ROOT), port));
	}

	private static int defaultPort(String scheme) {
		return scheme.equals(HTTPS) ? HTTPS_PORT : HTTP_PORT;
	}

	/**
	 * The replacement of the placeholders of the URLs of 1 call: the text of a public item, empty without a text, and
	 * the stand-in for each other item and each unknown name. It counts the characters of each text of a public item
	 * that it gives, each time that it gives it, over all the URLs that it replaces. The count keeps the text that went
	 * above the limit, so a later URL cannot use the count again. The stand-in does not count: it is never longer than
	 * the placeholder that it replaces, so it makes the URL no longer.
	 */
	static final class Replacement implements UnaryOperator<String> {

		private final SharedConnector connector;

		/** The characters of the texts of the public items that the replacement gave until now. */
		private long characters;

		/** @param connector gives the access of each item and the text of each public item */
		Replacement(SharedConnector connector) {
			this.connector = connector;
		}

		/**
		 * @throws IllegalArgumentException when the characters that the replacement counted, with this text, are above
		 *                                  the limit; the message holds no part of a text
		 */
		@Override
		public String apply(String name) {
			if (!connector.isPublic(name)) {
				return HIDDEN_VALUE;
			}
			String text = connector.publicValues().get(name);
			if (text == null) {
				return "";
			}
			characters += text.length();
			if (isAboveTheLimit()) {
				throw new IllegalArgumentException(
						"The public values of the URLs have more than " + RequestLimits.MAX_CHARACTERS + " characters.");
			}
			return text;
		}

		/** @return {@code true} when the characters that the replacement counted until now are above the limit */
		boolean isAboveTheLimit() {
			return characters > RequestLimits.MAX_CHARACTERS;
		}

	}

}
