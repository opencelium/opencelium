package io.opencelium.common.transport;

import java.util.List;
import java.util.Objects;

/**
 * The HTTP proxy of the requests of a connector in a run. It holds no proxy password. The text of the record shows no
 * value.
 *
 * @param url          the proxy URL
 * @param username     the proxy username; {@code null} for none
 * @param noProxyHosts the hosts that a request reaches without the proxy; empty for the own proxy of a connector
 */
public record ProxyData(String url, String username, List<String> noProxyHosts) {

	public ProxyData {
		Objects.requireNonNull(url, "url");
		noProxyHosts = List.copyOf(noProxyHosts);
	}

	@Override
	public String toString() {
		return "ProxyData[authenticated=" + (username != null) + ", noProxyHosts=" + noProxyHosts.size() + "]";
	}

}
