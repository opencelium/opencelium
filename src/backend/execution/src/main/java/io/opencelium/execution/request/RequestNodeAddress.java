package io.opencelium.execution.request;

import java.util.Optional;

/**
 * The address of the URL of a raw request node, before a run gives the values of its references. A secret can go only to
 * a known address, so a URL whose scheme, host or port depends on a run has no address.
 */
public final class RequestNodeAddress {

	private RequestNodeAddress() {
	}

	/**
	 * Gives the scheme, the host and the port of the URL. Without a port, the default port of the scheme applies. The
	 * path, the query and the fragment never change the address, also with a character that a URL does not permit, for
	 * example a space.
	 *
	 * @param url the URL of a raw request node, with its references, its {@code :name} parts and its escapes
	 * @return the address; nothing when a reference or a {@code :name} part is in the scheme, the host or the port, when
	 *         the user information, the host or the port has a character that is not permitted there, when the scheme is
	 *         not {@code http} or {@code https}, and when the URL has no host
	 */
	public static Optional<RequestAddress> of(String url) {
		throw new UnsupportedOperationException();
	}

}
