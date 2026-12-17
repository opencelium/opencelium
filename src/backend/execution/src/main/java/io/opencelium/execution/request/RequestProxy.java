package io.opencelium.execution.request;

import java.util.List;
import java.util.Objects;

/**
 * The HTTP proxy of 1 request. The request goes through the proxy unless its host is a no-proxy host. With a proxy
 * username, the proxy gets the proxy username and the proxy password with the basic authentication of HTTP; the
 * external system never gets them. The request client zeroes the bytes of the proxy password after the send.
 * <p>
 * The proxy password stays in its array without a copy, so that the code that made the array and the request client
 * that zeroes it use the same bytes. The text of the value shows neither the address of the proxy, nor the proxy
 * username, nor the proxy password, nor a no-proxy host, because a log line can show the text of a record.
 *
 * @param address      the address of the proxy
 * @param username     the proxy username; {@code null} for a proxy without proxy authentication
 * @param password     the proxy password as UTF-8 bytes; {@code null} without a proxy username, and for a proxy
 *                     username without a proxy password
 * @param noProxyHosts the hosts that the request reaches without the proxy, in the form of
 *                     {@link ProxyAddress#isNoProxyHost(String)}
 */
public record RequestProxy(ProxyAddress address, String username, byte[] password, List<String> noProxyHosts) {

	/**
	 * @throws NullPointerException     when the address or the list of no-proxy hosts is {@code null}
	 * @throws IllegalArgumentException when there is a proxy password without a proxy username; the message has no
	 *                                  value
	 */
	public RequestProxy {
		Objects.requireNonNull(address, "The proxy has no address.");
		if (password != null && username == null) {
			throw new IllegalArgumentException("A proxy password needs a proxy username.");
		}
		noProxyHosts = List.copyOf(noProxyHosts);
	}

	/** Only whether the proxy has a proxy username and the number of no-proxy hosts. */
	@Override
	public String toString() {
		return "RequestProxy[authenticated=" + (username != null) + ", noProxyHosts=" + noProxyHosts.size() + "]";
	}

}
