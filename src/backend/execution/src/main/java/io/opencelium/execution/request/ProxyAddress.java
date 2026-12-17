package io.opencelium.execution.request;

import java.util.List;
import java.util.Optional;

/**
 * The address of an HTTP proxy, and the 1 reader of the form of a proxy URL and of a no-proxy host. The global proxy
 * of a tenant and the proxy of a connector have the same form, so each place that examines a proxy URL or a no-proxy
 * host uses this reader.
 * <p>
 * A proxy URL has only the scheme {@code http}, a host name or an IPv4 address, and a port from 1 to 65535, which it
 * can leave out for the port 80. A URL with a user part, a path, a query, a fragment or an IPv6 address does not have
 * the form. The length limit of a proxy URL is not part of the form: each caller examines it first.
 * <p>
 * A no-proxy host is a host name, an IPv4 address, an IPv6 address without brackets, or {@code *.} and a host name.
 * The host of a request matches a no-proxy host when the 2 are equal, not case-sensitive, or when the no-proxy host is
 * {@code *.} and a domain and the host ends with {@code .} and that domain, not case-sensitive. The port of a request
 * does not count.
 *
 * @param host the host name or the IPv4 address of the proxy
 * @param port the port of the proxy
 */
public record ProxyAddress(String host, int port) {

	/**
	 * @param proxyUrl a proxy URL as a body or a setting gives it
	 * @return the host and the port of the proxy URL, with the port 80 when the URL has none; empty when the text does
	 *         not have the form of a proxy URL
	 */
	public static Optional<ProxyAddress> parse(String proxyUrl) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/**
	 * @param text a no-proxy host as a setting gives it
	 * @return {@code true} when the text is a host name, an IPv4 address, an IPv6 address without brackets, or
	 *         {@code *.} and a host name
	 */
	public static boolean isNoProxyHost(String text) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/**
	 * @param requestHost  the host of a request URL as {@link java.net.URI#getHost()} gives it, an IPv6 address in
	 *                     brackets
	 * @param noProxyHosts the no-proxy hosts of the proxy
	 * @return {@code true} when the host matches a no-proxy host, so that the request goes without the proxy
	 */
	public static boolean bypasses(String requestHost, List<String> noProxyHosts) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
