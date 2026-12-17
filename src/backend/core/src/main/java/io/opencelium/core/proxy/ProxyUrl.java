package io.opencelium.core.proxy;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.core.settings.SettingType;

/**
 * The form of a proxy URL, the same for the global proxy and for the connector proxy: only the scheme {@code http}, a
 * host name or an IP address, and a port from 1 to 65535 that the URL can leave out for the port 80. A URL with a
 * username, a password, a path, a query or a fragment does not have the form. The length of the URL is not part of the
 * form: each caller examines its limit of 255 characters first, so that it can name the 2 problems apart.
 * <p>
 * The form of a host is the rule of {@link SettingType#HOST}, so that the proxy URL, the no-proxy hosts and the host
 * settings accept the same host names and IP addresses. A proxy URL with an IPv6 address does not have the form,
 * because a URL writes it in brackets, which that rule does not accept.
 */
public final class ProxyUrl {

	/** The longest host name, in characters. */
	private static final int MAX_HOST_LENGTH = 253;

	private static final int MAX_PORT = 65535;

	/** The scheme {@code http}, a host without a colon, a slash, a question mark, a number sign or an at sign, a port. */
	private static final Pattern PROXY_URL = Pattern.compile("http://([^:/?#@\\[\\]\\s]+)(?::([0-9]{1,5}))?");

	private ProxyUrl() {
	}

	/**
	 * @param text a proxy URL as a body or a setting gives it
	 * @return {@code true} when the text has the form of a proxy URL
	 */
	public static boolean isValid(String text) {
		Matcher parts = PROXY_URL.matcher(text);
		return parts.matches() && isHost(parts.group(1)) && (parts.group(2) == null || isPort(parts.group(2)));
	}

	/** A host name or an IP address by the rule of {@link SettingType#HOST}, with at most 253 characters. */
	static boolean isHost(String host) {
		return SettingType.HOST.validate(host, 1, MAX_HOST_LENGTH);
	}

	private static boolean isPort(String port) {
		int number = Integer.parseInt(port);
		return number >= 1 && number <= MAX_PORT;
	}

}
