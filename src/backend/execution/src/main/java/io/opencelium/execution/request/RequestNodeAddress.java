package io.opencelium.execution.request;

import java.nio.charset.StandardCharsets;
import java.util.BitSet;
import java.util.Optional;

import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.execution.reference.WorkflowReference;

/**
 * The address of the URL of a raw request node, before a run gives the values of its references. A secret can go only to
 * a known address, so a URL with a reference in the scheme, the host or the port has no address.
 * <p>
 * A URL with a reference in the user information has an address, but the value of that reference can still change the
 * host: a slash in the value ends the host before the at sign. So a caller at a run must examine the address of the URL
 * with its values before it sends a secret.
 * <p>
 * Only the text before the path decides the address. A character that a URL does not permit there gives no address,
 * because 2 readers of the URL can then find 2 hosts. In the rest of the URL such a character has no effect on the host,
 * so {@link RequestAddress}, which refuses it at each place, gets only the text before the path.
 */
public final class RequestNodeAddress {

	/** The end of the scheme. The user information and the host come after it. */
	private static final String SCHEME_END = "://";

	/** Each of these characters ends the host and the port: it starts the path, the query or the fragment. */
	private static final String HOST_ENDS = "/?#";

	private RequestNodeAddress() {
	}

	/**
	 * Gives the scheme, the host and the port of the URL. Without a port, the default port of the scheme applies. The
	 * path, the query and the fragment never change the address, also with a character that a URL does not permit, for
	 * example a space. The method goes through the URL a fixed number of times, because a URL can have megabytes.
	 * <p>
	 * The address is the one of the URL without the values of its references. The value of a reference in the user
	 * information can still change the host at a run, so this address alone does not permit a run to send a secret.
	 *
	 * @param url the URL of a raw request node, with its references, its {@code :name} parts and its escapes
	 * @return the address; nothing when a reference or a {@code :name} part is in the scheme, the host or the port, when
	 *         the user information, the host or the port has a character that is not permitted there, when the scheme is
	 *         not {@code http} or {@code https}, and when the URL has no host
	 */
	public static Optional<RequestAddress> of(String url) {
		String withoutValues = withoutReferences(url);
		int endOfHost = endOfHost(withoutValues);
		if (endOfHost < 0) {
			return Optional.empty();
		}
		return ofPlainText(PlaceholderText.withoutEscapes(withoutValues.substring(0, endOfHost)));
	}

	/**
	 * @param beforeThePath the URL up to the end of the host and the port. Each character stands for itself, but
	 *                      {@link RequestAddress#HIDDEN_VALUE} stands for a value that must not take part in the address.
	 * @return the address; empty when a character is not permitted there or a hidden value is in the scheme, the host or
	 *         the port
	 */
	static Optional<RequestAddress> ofPlainText(String beforeThePath) {
		// The Java reader of a URL permits a character outside ASCII in the user information. Another reader can change it
		// into an ASCII character, for example a wide slash into the slash that ends the host.
		return StandardCharsets.US_ASCII.newEncoder().canEncode(beforeThePath)
				? RequestAddress.ofPlainUrl(beforeThePath) : Optional.empty();
	}

	/**
	 * A character in a reference divides no URL, for example the slash in <code>{#webhook.body.$['a/b']}</code>. So the
	 * search for the parts of the URL reads a text without the references.
	 *
	 * @return the URL with 1 {@link RequestAddress#HIDDEN_VALUE} in place of each reference or of references without a
	 *         character between them
	 */
	private static String withoutReferences(String url) {
		BitSet references = WorkflowReference.positionsIn(url);
		StringBuilder text = new StringBuilder(url.length());
		int from = 0;
		int start = references.nextSetBit(from);
		while (start >= 0) {
			text.append(url, from, start).append(RequestAddress.HIDDEN_VALUE);
			from = references.nextClearBit(start);
			start = references.nextSetBit(from);
		}
		return text.append(url, from, url.length()).toString();
	}

	/**
	 * @param url a URL without a reference
	 * @return the index of the first character after the host and the port, where the path, the query or the fragment
	 *         starts; the length of a URL that has none of them, and -1 for a URL without <code>://</code>
	 */
	static int endOfHost(String url) {
		int endOfScheme = url.indexOf(SCHEME_END);
		if (endOfScheme < 0) {
			return -1;
		}
		int i = endOfScheme + SCHEME_END.length();
		while (i < url.length() && HOST_ENDS.indexOf(url.charAt(i)) < 0) {
			i++;
		}
		return i;
	}

}
