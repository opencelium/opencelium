package io.opencelium.core.proxy;

import java.util.List;
import java.util.Map;

import io.opencelium.core.settings.SettingRule;
import io.opencelium.execution.request.ProxyAddress;

/**
 * The code that makes the proxy of a request reads the proxy URL with the same {@link ProxyAddress}, and the request
 * client compares the no-proxy hosts with it, so the rule accepts exactly what a request can use.
 */
final class ProxySettingRule implements SettingRule {

	static final String URL = "url";

	static final String NO_PROXY_HOSTS = "no-proxy-hosts";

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
