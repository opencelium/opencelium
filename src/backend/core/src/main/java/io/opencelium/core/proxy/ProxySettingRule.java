package io.opencelium.core.proxy;

import java.util.List;
import java.util.Map;

import io.opencelium.core.settings.SettingRule;
import io.opencelium.execution.request.ProxyAddress;

/** Must use the reader of the requests, so that it accepts exactly what a request can use. */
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

	private static boolean hasNoProxyHosts(Map<?, ?> proxy) {
		Object hosts = proxy.get(NO_PROXY_HOSTS);
		return hosts == null || hosts instanceof List<?> list && list.stream().allMatch(ProxySettingRule::isNoProxyHost);
	}

	private static boolean isNoProxyHost(Object host) {
		return host instanceof String text && ProxyAddress.isNoProxyHost(text);
	}

}
