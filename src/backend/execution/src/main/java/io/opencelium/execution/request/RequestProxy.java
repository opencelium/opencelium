package io.opencelium.execution.request;

import java.util.List;
import java.util.Objects;

/**
 * For 1 request only: {@link RequestClient} zeroes the array {@code password} itself after it, also when the request
 * goes without the proxy.
 */
public record RequestProxy(ProxyAddress address, String username, byte[] password, List<String> noProxyHosts) {

	public RequestProxy {
		Objects.requireNonNull(address, "The proxy has no address.");
		if (password != null && username == null) {
			throw new IllegalArgumentException("A proxy password needs a proxy username.");
		}
		noProxyHosts = List.copyOf(noProxyHosts);
	}

	/** Without the address, the credentials and the no-proxy hosts: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "RequestProxy[authenticated=" + (username != null) + ", noProxyHosts=" + noProxyHosts.size() + "]";
	}

}
