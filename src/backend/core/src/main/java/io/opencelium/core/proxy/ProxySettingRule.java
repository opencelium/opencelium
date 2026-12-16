package io.opencelium.core.proxy;

import io.opencelium.core.settings.SettingRule;

/**
 * The rule of the global proxy for a change of the tenant setting {@code proxy.servers}. A proxy URL has only the
 * scheme {@code http}, a host name or an IP address, and a port; without a port, the port is 80. Each no-proxy host is
 * a host name, an IP address, or {@code *.} and a host name.
 */
final class ProxySettingRule implements SettingRule {

	/**
	 * @param value the items of a change, whose form the list of the setting accepts
	 * @return {@code true} when the proxy URL and each no-proxy host of each item have their form
	 */
	@Override
	public boolean validate(Object value) {
		throw new UnsupportedOperationException("Not implemented yet: the rule of the global proxy.");
	}

}
