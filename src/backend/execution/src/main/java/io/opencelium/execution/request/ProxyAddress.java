package io.opencelium.execution.request;

import java.net.InetAddress;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record ProxyAddress(String host, int port) {

	private static final String SCHEME = "http";

	private static final int DEFAULT_PORT = 80;

	private static final int MAX_PORT = 65535;

	public static final int MAX_HOST_LENGTH = 253;

	private static final String WILDCARD = "*.";

	private static final Pattern PROXY_URL = Pattern.compile(SCHEME + "://([^:/?#@\\[\\]\\s]+)(?::([0-9]{1,5}))?");

	private static final Pattern LABEL_SEPARATOR = Pattern.compile("\\.");

	private static final Pattern HOST_NAME_LABEL = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?");

	private static final Pattern DIGITS = Pattern.compile("[0-9]+");

	private static final Pattern IPV4_PART = Pattern.compile("25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9]");

	public static Optional<ProxyAddress> parse(String proxyUrl) {
		Matcher parts = PROXY_URL.matcher(proxyUrl);
		if (!parts.matches() || !isHost(parts.group(1))) {
			return Optional.empty();
		}
		int port = parts.group(2) == null ? DEFAULT_PORT : Integer.parseInt(parts.group(2));
		return port >= 1 && port <= MAX_PORT ? Optional.of(new ProxyAddress(parts.group(1), port)) : Optional.empty();
	}

	public static boolean isNoProxyHost(String text) {
		return isHost(text.startsWith(WILDCARD) ? text.substring(WILDCARD.length()) : text);
	}

	public static boolean isHost(String host) {
		return host.length() <= MAX_HOST_LENGTH && (isHostNameOrIpv4Address(host) || isIpv6Address(host));
	}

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

	/** {@link java.net.URI#getHost()} gives an IPv6 address in brackets, and a no-proxy host has none. */
	private static String withoutBrackets(String host) {
		return host.length() > 1 && host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1)
				: host;
	}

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
	 * The parser of the JDK also accepts brackets and a zone. A zone can name a network interface of the computer that
	 * reads the text, so it can be correct on 1 core instance and not on another one.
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
