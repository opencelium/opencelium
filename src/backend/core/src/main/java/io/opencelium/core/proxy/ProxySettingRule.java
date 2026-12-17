package io.opencelium.core.proxy;

import java.util.List;
import java.util.Map;

import io.opencelium.core.settings.SettingRule;
import io.opencelium.execution.request.ProxyAddress;

/**
 * The rule of the global proxy for a change of the tenant setting {@code proxy.servers}. The proxy URL has the form of
 * {@link ProxyAddress#parse}, the same as the proxy URL of a connector. Each no-proxy host has the form of
 * {@link ProxyAddress#isNoProxyHost}: a host name, an IP address, or {@code *.} and a host name. The request client
 * that applies the proxy uses the same reader, so the rule accepts exactly what the request client can match.
 */
final class ProxySettingRule implements SettingRule {

	static final String URL = "url";

	static final String NO_PROXY_HOSTS = "no-proxy-hosts";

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
		return proxy.get(URL) instanceof String url && ProxyAddress.parse(url).isPresent();
	}

	/** An item without the field has no no-proxy host. */
	private static boolean hasNoProxyHosts(Map<?, ?> proxy) {
		Object hosts = proxy.get(NO_PROXY_HOSTS);
		return hosts == null || hosts instanceof List<?> list && list.stream().allMatch(ProxySettingRule::isNoProxyHost);
	}

	private static boolean isNoProxyHost(Object host) {
		return host instanceof String text && ProxyAddress.isNoProxyHost(text);
	}

}
