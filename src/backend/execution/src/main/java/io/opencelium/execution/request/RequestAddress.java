package io.opencelium.execution.request;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Comparator;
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
 * Comparable, because a person can choose many hosts with 1 hash code: a {@link java.util.HashSet} uses the order and
 * stays fast then, but a set of {@link java.util.Set#copyOf} does not.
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
	 * A URL permits this escaped octet in the path, the query and the user information, but not in the scheme, the host
	 * name or the port. So a URL with it there has no address, and no secret gets into an address.
	 */
	static final String HIDDEN_VALUE = "%00";

	public RequestAddress {
		Objects.requireNonNull(scheme, "scheme");
		Objects.requireNonNull(host, "host");
		if (!(scheme.equals(HTTP) || scheme.equals(HTTPS)) || host.isEmpty()
				|| !host.equals(host.toLowerCase(Locale.ROOT)) || port < 1 || port > MAX_PORT) {
			throw new IllegalArgumentException("The scheme, the host or the port is not valid for an address.");
		}
	}

	public static Optional<RequestAddress> of(String url, List<ConfigItem> config, Map<String, String> texts) {
		Objects.requireNonNull(url, "url");
		return of(url, sharedOf(config, texts));
	}

	public static Optional<RequestAddress> of(String url, SharedConnector connector) {
		return addressOf(url, new Replacement(connector));
	}

	/**
	 * In the order of the URLs. The URL that goes above the limit of all URLs and each later one have no address.
	 * {@code marks} must have a text of the same length for each text: a character and its mark then have the same place.
	 */
	public static List<Optional<MarkedAddress>> ofEach(List<String> urls, List<ConfigItem> config,
			Map<String, String> texts, Map<String, String> marks) {
		Objects.requireNonNull(urls, "urls");
		requireTheSameLengths(texts, marks);
		Replacement ofTheTexts = new Replacement(sharedOf(config, texts));
		Replacement ofTheMarks = new Replacement(sharedOf(config, marks));
		List<Optional<MarkedAddress>> addresses = new ArrayList<>();
		for (String url : urls) {
			addresses.add(filled(url, ofTheTexts).flatMap(plain -> ofPlainUrl(plain)
				.flatMap(address -> filled(url, ofTheMarks)
					.map(marked -> new MarkedAddress(address, markedHost(plain, marked))))));
		}
		return addresses;
	}

	private static void requireTheSameLengths(Map<String, String> texts, Map<String, String> marks) {
		Objects.requireNonNull(texts, "texts");
		Objects.requireNonNull(marks, "marks");
		boolean same = texts.size() == marks.size() && texts.entrySet().stream().allMatch(text -> {
			String mark = marks.get(text.getKey());
			return mark != null && mark.length() == text.getValue().length();
		});
		if (!same) {
			throw new IllegalArgumentException("Each text must have marks of the same length.");
		}
	}

	/** Only for a URL that has an address: {@code //} is then directly after the scheme, and 1 {@code @} is possible. */
	private static String markedHost(String plainUrl, String markedUrl) {
		int start = plainUrl.indexOf("//") + 2;
		int end = start;
		while (end < plainUrl.length() && "/?#".indexOf(plainUrl.charAt(end)) < 0) {
			end++;
		}
		int host = Math.max(start, plainUrl.lastIndexOf('@', end - 1) + 1);
		int colon = plainUrl.lastIndexOf(':', end - 1);
		boolean hasPort = colon >= host && colon > plainUrl.lastIndexOf(']', end - 1);
		return hasPort ? markedUrl.substring(host, colon) + ':' + markedUrl.substring(colon + 1, end)
				: markedUrl.substring(host, end);
	}

	private static SharedConnector sharedOf(List<ConfigItem> config, Map<String, String> texts) {
		Objects.requireNonNull(config, "config");
		Objects.requireNonNull(texts, "texts");
		return new SharedConnector(config, List.of(), texts, Set.of());
	}

	@Override
	public int compareTo(RequestAddress other) {
		return ORDER.compare(this, other);
	}

	/**
	 * Stored as an accepted address of a connector and of a secret global variable, and compared with the address of a
	 * request: after a change of this form, no stored address is accepted any more.
	 */
	public String text() {
		return scheme + "://" + host + ":" + port;
	}

	static Optional<RequestAddress> addressOf(String url, Replacement replacement) {
		return filled(url, replacement).flatMap(RequestAddress::ofPlainUrl);
	}

	private static Optional<String> filled(String url, Replacement replacement) {
		Objects.requireNonNull(url, "url");
		if (replacement.isAboveTheLimit()) {
			return Optional.empty();
		}
		try {
			return Optional.of(PlaceholderText.replacePlaceholders(url, replacement));
		}
		catch (IllegalArgumentException incorrectPlaceholderOrAboveTheLimit) {
			return Optional.empty();
		}
	}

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
		// java.net.URI accepts a hidden value at the end of an IPv6 address: it is a correct zone.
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
	 * 1 count for all URLs that the object gets: an invoker can have thousands of URLs, and each can name 1 public item
	 * millions of times.
	 */
	static final class Replacement implements UnaryOperator<String> {

		private final SharedConnector connector;

		private long characters;

		Replacement(SharedConnector connector) {
			this.connector = connector;
		}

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

		boolean isAboveTheLimit() {
			return characters > RequestLimits.MAX_CHARACTERS;
		}

	}

}
