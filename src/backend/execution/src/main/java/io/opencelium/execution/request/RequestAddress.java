package io.opencelium.execution.request;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.PlaceholderText;

/**
 * The address of a request URL: its scheme, its host and its port. The address is what a kept credential of a connector
 * may reach, so a request goes only to an address that the connector accepts. A URL has an address only with the scheme
 * {@code http} or {@code https} and a host; without a port, the default port of the scheme applies. A text of an item
 * that the invoker does not mark as public never takes part in an address, so an address holds no secret.
 *
 * @param scheme the scheme in lower case: {@code http} or {@code https}
 * @param host   the host in lower case
 * @param port   the port of the URL, or the default port of the scheme when the URL gives none
 */
public record RequestAddress(String scheme, String host, int port) {

	private static final String HTTP = "http";

	private static final String HTTPS = "https";

	private static final int HTTP_PORT = 80;

	private static final int HTTPS_PORT = 443;

	private static final int MAX_PORT = 65535;

	private static final String PUBLIC = "public";

	/**
	 * The text that stands for the value of an item that the invoker does not mark as public: an escaped octet. The URL
	 * syntax allows it in the path, the query and the user information, but not in a scheme, a host name or a port. So
	 * when such an item is in one of these 3 places, the URL has no host or does not parse, and it has no address. The
	 * zone of an IPv6 address is the one place in a host where an escaped octet is allowed, so a host with a percent
	 * sign has no address either.
	 */
	private static final String HIDDEN_VALUE = "%00";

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
	 *
	 * @param url    the URL of a request as the invoker gives it, with its placeholders and escapes
	 * @param config the items of the config of the invoker; only the access of each item counts
	 * @param texts  the text of each item of the connector that core keeps as a text, by item name
	 * @return the address; nothing when the scheme is not {@code http} or {@code https}, when the URL has no host or
	 *         a host with a percent sign, when the URL does not parse, when it has an incorrect placeholder or a step
	 *         reference, or when an item that the invoker does not mark as public is in the scheme, the host or the
	 *         port
	 */
	public static Optional<RequestAddress> of(String url, List<ConfigItem> config, Map<String, String> texts) {
		Objects.requireNonNull(url, "url");
		Objects.requireNonNull(config, "config");
		Objects.requireNonNull(texts, "texts");
		Set<String> publicItems = config.stream()
			.filter(item -> PUBLIC.equals(item.access()))
			.map(ConfigItem::name)
			.collect(Collectors.toSet());
		String replaced;
		try {
			replaced = PlaceholderText.replacePlaceholders(url, name -> valueOf(name, publicItems, texts));
		}
		catch (IllegalArgumentException incorrectPlaceholder) {
			return Optional.empty();
		}
		URI uri;
		try {
			uri = new URI(replaced);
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

	/** @return the address as {@code scheme://host:port}, with the port also when it is the default port */
	public String text() {
		return scheme + "://" + host + ":" + port;
	}

	/** The text of a public item, empty without a text; the stand-in for each other item and each unknown name. */
	private static String valueOf(String name, Set<String> publicItems, Map<String, String> texts) {
		if (!publicItems.contains(name)) {
			return HIDDEN_VALUE;
		}
		String text = texts.get(name);
		return text == null ? "" : text;
	}

	private static int defaultPort(String scheme) {
		return scheme.equals(HTTPS) ? HTTPS_PORT : HTTP_PORT;
	}

}
