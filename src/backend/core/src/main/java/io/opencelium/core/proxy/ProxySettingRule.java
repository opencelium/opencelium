package io.opencelium.core.proxy;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.core.settings.SettingRule;
import io.opencelium.core.settings.SettingType;

/**
 * The rule of the global proxy for a change of the tenant setting {@code proxy.servers}. A proxy URL has only the
 * scheme {@code http}, a host name or an IP address, and a port; without a port, the port is 80. Each no-proxy host is
 * a host name, an IP address, or {@code *.} and a host name.
 * <p>
 * The form of a host is the rule of {@link SettingType#HOST}, so that the proxy setting and the host settings accept
 * the same host names and IP addresses. A proxy URL with an IPv6 address is not accepted, because a URL writes it in
 * brackets, which that rule does not accept.
 */
final class ProxySettingRule implements SettingRule {

	static final String URL = "url";

	static final String NO_PROXY_HOSTS = "no-proxy-hosts";

	/** The longest host name, in characters. */
	private static final int MAX_HOST_LENGTH = 253;

	private static final int MAX_PORT = 65535;

	/** The scheme {@code http}, a host without a colon, a slash, a question mark, a number sign or an at sign, a port. */
	private static final Pattern PROXY_URL = Pattern.compile("http://([^:/?#@\\[\\]\\s]+)(?::([0-9]{1,5}))?");

	/** The start of a no-proxy host that matches each host name below a domain. */
	private static final String WILDCARD = "*.";

	/**
	 * @param value the items of a change, whose form the list of the setting accepts
	 * @return {@code true} when the proxy URL and each no-proxy host of each item have their form
	 */
	@Override
	public boolean validate(Object value) {
		if (!(value instanceof List<?> items)) {
			return false;
		}
		for (Object item : items) {
			if (!(item instanceof Map<?, ?> proxy) || !isProxyUrl(proxy.get(URL)) || !hasNoProxyHosts(proxy)) {
				return false;
			}
		}
		return true;
	}

	/** The scheme {@code http}, a host name or an IP address, and a port from 1 to 65535 that can be left out. */
	private static boolean isProxyUrl(Object url) {
		if (!(url instanceof String text)) {
			return false;
		}
		Matcher parts = PROXY_URL.matcher(text);
		return parts.matches() && isHost(parts.group(1)) && (parts.group(2) == null || isPort(parts.group(2)));
	}

	private static boolean isPort(String port) {
		int number = Integer.parseInt(port);
		return number >= 1 && number <= MAX_PORT;
	}

	/** An item without the field has no no-proxy host. */
	private static boolean hasNoProxyHosts(Map<?, ?> proxy) {
		Object hosts = proxy.get(NO_PROXY_HOSTS);
		return hosts == null || hosts instanceof List<?> list && list.stream().allMatch(ProxySettingRule::isNoProxyHost);
	}

	/** A host name, an IP address, or {@code *.} and a host name. */
	private static boolean isNoProxyHost(Object host) {
		if (!(host instanceof String text)) {
			return false;
		}
		return isHost(text.startsWith(WILDCARD) ? text.substring(WILDCARD.length()) : text);
	}

	private static boolean isHost(String host) {
		return SettingType.HOST.validate(host, 1, MAX_HOST_LENGTH);
	}

}
