package io.opencelium.execution.request;

import java.net.InetAddress;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The address of an HTTP proxy, and the 1 reader of the form of a proxy URL and of a no-proxy host. The global proxy
 * of a tenant and the proxy of a connector have the same form, so each place that examines a proxy URL or a no-proxy
 * host uses this reader.
 * <p>
 * A proxy URL has only the scheme {@code http}, a host name or an IPv4 address, and a port from 1 to 65535, which it
 * can leave out for the port 80. A URL with a user part, a path, a query, a fragment or an IPv6 address does not have
 * the form. The length limit of a proxy URL is not part of the form: each caller examines it first.
 * <p>
 * A no-proxy host is a host name, an IPv4 address, an IPv6 address without brackets, or {@code *.} and a host name.
 * The host of a request matches a no-proxy host when the 2 are equal, not case-sensitive, or when the no-proxy host is
 * {@code *.} and a domain and the host ends with {@code .} and that domain, not case-sensitive. The port of a request
 * does not count.
 * <p>
 * The form of a host is {@link #isHost(String)}: it is also the rule of the host type of the runtime settings, so that
 * a setting, a proxy URL and a no-proxy host accept the same hosts. The reader does no DNS lookup.
 *
 * @param host the host name or the IPv4 address of the proxy
 * @param port the port of the proxy
 */
public record ProxyAddress(String host, int port) {

	private static final String SCHEME = "http";

	private static final int DEFAULT_PORT = 80;

	private static final int MAX_PORT = 65535;

	/** The longest host name, in characters. */
	private static final int MAX_HOST_LENGTH = 253;

	/** The start of a no-proxy host that matches each host name below a domain. */
	private static final String WILDCARD = "*.";

	/** The scheme {@code http}, a host without a colon, a slash, a question mark, a number sign or an at sign, a port. */
	private static final Pattern PROXY_URL = Pattern.compile(SCHEME + "://([^:/?#@\\[\\]\\s]+)(?::([0-9]{1,5}))?");

	private static final Pattern LABEL_SEPARATOR = Pattern.compile("\\.");

	private static final Pattern HOST_NAME_LABEL = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?");

	private static final Pattern DIGITS = Pattern.compile("[0-9]+");

	private static final Pattern IPV4_PART = Pattern.compile("25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9]");

	/**
	 * @param proxyUrl a proxy URL as a body or a setting gives it
	 * @return the host and the port of the proxy URL, with the port 80 when the URL has none; empty when the text does
	 *         not have the form of a proxy URL
	 */
	public static Optional<ProxyAddress> parse(String proxyUrl) {
		Matcher parts = PROXY_URL.matcher(proxyUrl);
		if (!parts.matches() || !isHost(parts.group(1))) {
			return Optional.empty();
		}
		int port = parts.group(2) == null ? DEFAULT_PORT : Integer.parseInt(parts.group(2));
		return port >= 1 && port <= MAX_PORT ? Optional.of(new ProxyAddress(parts.group(1), port)) : Optional.empty();
	}

	/**
	 * @param text a no-proxy host as a setting gives it
	 * @return {@code true} when the text is a host name, an IPv4 address, an IPv6 address without brackets, or
	 *         {@code *.} and a host name
	 */
	public static boolean isNoProxyHost(String text) {
		return isHost(text.startsWith(WILDCARD) ? text.substring(WILDCARD.length()) : text);
	}

	/**
	 * The form of a host, which the proxy URL, the no-proxy hosts and the host settings share. It examines the form of
	 * the text only and does no DNS lookup:
	 * <ul>
	 * <li>A host name has labels of 1 to 63 letters, digits and hyphens, and a label does not start or end with a
	 * hyphen.</li>
	 * <li>A text whose last label is all digits is an IPv4 address of 4 numbers from 0 to 255 without a leading
	 * zero.</li>
	 * <li>An IPv6 address has no brackets and no zone.</li>
	 * <li>The text has 253 characters or less.</li>
	 * </ul>
	 *
	 * @param host a text that must be a host
	 * @return {@code true} when the text is a host name, an IPv4 address, or an IPv6 address without brackets and
	 *         without a zone, with at most 253 characters
	 */
	public static boolean isHost(String host) {
		return host.length() <= MAX_HOST_LENGTH && (isHostNameOrIpv4Address(host) || isIpv6Address(host));
	}

	/**
	 * @param requestHost  the host of a request URL as {@link java.net.URI#getHost()} gives it, an IPv6 address in
	 *                     brackets
	 * @param noProxyHosts the no-proxy hosts of the proxy
	 * @return {@code true} when the host matches a no-proxy host, so that the request goes without the proxy
	 */
	public static boolean bypasses(String requestHost, List<String> noProxyHosts) {
		if (requestHost == null) {
			return false;
		}
		String host = withoutBrackets(requestHost).toLowerCase(Locale.ROOT);
		for (String noProxyHost : noProxyHosts) {
			String pattern = noProxyHost.toLowerCase(Locale.ROOT);
			boolean matches = pattern.startsWith(WILDCARD) ? host.endsWith(pattern.substring(1)) : host.equals(pattern);
			if (matches) {
				return true;
			}
		}
		return false;
	}

	/** {@link java.net.URI#getHost()} gives an IPv6 address in its brackets, and a no-proxy host has none. */
	private static String withoutBrackets(String host) {
		return host.length() > 1 && host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1)
				: host;
	}

	/**
	 * A host name, or an IPv4 address in the dotted form of 4 numbers from 0 to 255. The last label of a host name is
	 * not all digits, so a text whose last label is all digits must be an IPv4 address.
	 */
	private static boolean isHostNameOrIpv4Address(String host) {
		String[] labels = LABEL_SEPARATOR.split(host, -1);
		for (String label : labels) {
			if (!HOST_NAME_LABEL.matcher(label).matches()) {
				return false;
			}
		}
		return !DIGITS.matcher(labels[labels.length - 1]).matches() || isIpv4Address(labels);
	}

	private static boolean isIpv4Address(String[] labels) {
		if (labels.length != 4) {
			return false;
		}
		for (String label : labels) {
			if (!IPV4_PART.matcher(label).matches()) {
				return false;
			}
		}
		return true;
	}

	/**
	 * An IPv6 address without brackets and without a zone. The literal parser of the JDK reads the text only and does
	 * no DNS lookup, but it accepts brackets and a zone that names a network interface of the host that parses it: such
	 * a value can be valid on 1 core instance and not valid on another.
	 */
	private static boolean isIpv6Address(String host) {
		if (host.indexOf(':') < 0 || host.indexOf('[') >= 0 || host.indexOf('%') >= 0) {
			return false;
		}
		try {
			InetAddress.ofLiteral(host);
			return true;
		}
		catch (IllegalArgumentException notAnAddress) {
			return false;
		}
	}

}
