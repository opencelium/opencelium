package io.opencelium.common.transport;

import java.util.List;
import java.util.Objects;

/**
 * The HTTP proxy of the requests of a connector or of the raw request nodes in a run. It holds the proxy password only as a
 * ciphertext with the key of the run. The text of the record shows no value and no ciphertext.
 *
 * @param url          the proxy URL
 * @param username     the proxy username; {@code null} for none
 * @param password     the ciphertext of the proxy password, for the place {@link CiphertextPlace#ofProxyPassword} of a
 *                     connector, or {@link CiphertextPlace#ofGlobalProxyPassword} for the raw request nodes;
 *                     {@code null} for none
 * @param noProxyHosts the hosts that a request reaches without the proxy; empty for the own proxy of a connector
 */
public record ProxyData(String url, String username, String password, List<String> noProxyHosts) {

	public ProxyData {
		Objects.requireNonNull(url, "url");
		noProxyHosts = List.copyOf(noProxyHosts);
	}

	@Override
	public String toString() {
		return "ProxyData[authenticated=" + (username != null) + ", noProxyHosts=" + noProxyHosts.size() + "]";
	}

}
