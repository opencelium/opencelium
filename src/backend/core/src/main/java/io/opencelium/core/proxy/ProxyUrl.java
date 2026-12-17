package io.opencelium.core.proxy;

/**
 * The form of a proxy URL, the same for the global proxy and for the connector proxy: only the scheme {@code http}, a
 * host name or an IP address, and a port from 1 to 65535 that the URL can leave out for the port 80. A URL with a
 * username, a password, a path, a query or a fragment does not have the form. The length of the URL is not part of the
 * form: each caller examines its limit of 255 characters first, so that it can name the 2 problems apart.
 */
public final class ProxyUrl {

	private ProxyUrl() {
	}

	/**
	 * @param text a proxy URL as a body or a setting gives it
	 * @return {@code true} when the text has the form of a proxy URL
	 */
	public static boolean isValid(String text) {
		throw new UnsupportedOperationException("ProxyUrl.isValid is not implemented yet.");
	}

}
