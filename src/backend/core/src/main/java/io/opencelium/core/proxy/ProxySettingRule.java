package io.opencelium.core.proxy;

import java.util.List;
import java.util.Map;

import io.opencelium.core.settings.SettingRule;

/**
 * The rule of the global proxy for a change of the tenant setting {@code proxy.servers}. The proxy URL has the form of
 * {@link ProxyUrl}, the same as the proxy URL of a connector. Each no-proxy host is a host name, an IP address, or
 * {@code *.} and a host name, with the host form of {@link ProxyUrl}.
 */
final class ProxySettingRule implements SettingRule {

	static final String URL = "url";

	static final String NO_PROXY_HOSTS = "no-proxy-hosts";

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
			if (!(item instanceof Map<?, ?> proxy) || !hasProxyUrl(proxy) || !hasNoProxyHosts(proxy)) {
				return false;
			}
		}
		return true;
	}

	private static boolean hasProxyUrl(Map<?, ?> proxy) {
		return proxy.get(URL) instanceof String url && ProxyUrl.isValid(url);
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
		return ProxyUrl.isHost(text.startsWith(WILDCARD) ? text.substring(WILDCARD.length()) : text);
	}

}
