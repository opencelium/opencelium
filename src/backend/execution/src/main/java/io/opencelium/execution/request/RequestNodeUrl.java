package io.opencelium.execution.request;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.PlaceholderText;

/**
 * The URL of a raw request node that has an address, and the request URL that it gives with its parameters.
 * <p>
 * The scheme, the user information, the host and the port go into the request URL as they are, because
 * {@link RequestNodeAddress} accepts only characters that a URL permits there. After them, the class encodes each
 * character that a URL does not permit, for example a space, and it changes no other one. An escape sequence of the node
 * such as {@code %2F} stays, and a percent sign that starts none is encoded. A raw request has no item, so a brace is
 * plain text that a URL does not permit, and <code>{tenant:id}</code> has the {@code :name} part {@code :id}. The
 * fragment is no part of a request, so the request URL has none.
 * <p>
 * The class divides the URL at the end of the host before it encodes a character or adds a parameter. Thus neither can
 * move that end, and the request goes to the host of the address. A URL can have megabytes, so each operation goes through
 * it a fixed number of times. The object has no text form of its own, because a URL can hold a credential.
 */
public final class RequestNodeUrl {

	private static final char AT = '@';

	private static final char FRAGMENT_START = '#';

	private static final char QUERY_START = '?';

	private static final char PERCENT = '%';

	/**
	 * The characters other than the ASCII letters and digits that a URL permits in a path and in a query. A question mark
	 * starts the query, and each later one is a part of it.
	 */
	private static final String PERMITTED_SYMBOLS = "-._~!$&'()*+,;=:@/?";

	private static final HexFormat HEXADECIMAL = HexFormat.of().withUpperCase();

	private final RequestAddress address;

	/** The scheme, the user information, the host and the port. */
	private final String beforeThePath;

	/** The path and the query as the node has them, with the {@code :name} parts and the escapes. */
	private final String pathAndQuery;

	private RequestNodeUrl(RequestAddress address, String beforeThePath, String pathAndQuery) {
		this.address = address;
		this.beforeThePath = beforeThePath;
		this.pathAndQuery = pathAndQuery;
	}

	/**
	 * @param url the URL of a raw request node without a reference, with its {@code :name} parts and its escapes
	 * @return the URL; empty when {@link RequestNodeAddress} gives it no address
	 */
	public static Optional<RequestNodeUrl> of(String url) {
		return RequestNodeAddress.of(url).map(address -> {
			int endOfHost = RequestNodeAddress.endOfHost(url);
			int fragment = url.indexOf(FRAGMENT_START, endOfHost);
			return new RequestNodeUrl(address, PlaceholderText.withoutEscapes(url.substring(0, endOfHost)),
					url.substring(endOfHost, fragment < 0 ? url.length() : fragment));
		});
	}

	/**
	 * @param url the URL of a raw request node without a reference, also a URL without an address
	 * @return the name of each {@code :name} part in the path, each name 1 time, also of a part that is in the fragment
	 */
	public static Set<String> pathNames(String url) {
		return RequestUrl.pathCopies(url, RequestUrl.Braces.PLAIN_TEXT).keySet();
	}

	/**
	 * A small URL can name 1 path parameter very many times. The caller can thus find the size of the request URL before
	 * it makes the URL.
	 *
	 * @param url the URL of a raw request node without a reference, also a URL without an address
	 * @return how many times the text of each path parameter goes into the request URL, by name; a name that is only in
	 *         the fragment is not in the map
	 */
	public static Map<String, Integer> pathCopies(String url) {
		int fragment = url.indexOf(FRAGMENT_START);
		return RequestUrl.pathCopies(fragment < 0 ? url : url.substring(0, fragment), RequestUrl.Braces.PLAIN_TEXT);
	}

	/** @return {@code true} when the URL has a username or a password, also an empty one */
	public boolean hasUserInformation() {
		return beforeThePath.indexOf(AT) >= 0;
	}

	/**
	 * @param pathTexts the text of each path parameter, by the name of its {@code :name} part. It is already encoded as 1
	 *                  part of a path, so it has no slash and no question mark that divides the URL.
	 * @param query     the query parameters, already encoded, for example {@code state=new&page=2}; they come after the
	 *                  query of the URL. An empty text adds nothing.
	 * @return the request URL
	 * @throws IllegalStateException when the request URL does not have the address of this URL; the message shows no part
	 *                               of the URL
	 */
	public URI with(Map<String, String> pathTexts, String query) {
		String encoded = RequestUrl.fill(pathAndQuery, RequestUrl.Braces.PLAIN_TEXT,
				text -> withEachCharacterPermitted(PlaceholderText.withoutEscapes(text)), pathTexts,
				UnaryOperator.identity());
		StringBuilder url = new StringBuilder(beforeThePath).append(encoded);
		if (!query.isEmpty()) {
			url.append(encoded.indexOf(QUERY_START) < 0 ? QUERY_START : '&').append(query);
		}
		String text = url.toString();
		// The last guard before a request: the HTTP client connects to the host that this reader finds.
		if (!RequestAddress.ofPlainUrl(text).equals(Optional.of(address))) {
			throw new IllegalStateException("The request URL has another address than the URL of the node.");
		}
		return URI.create(text);
	}

	/**
	 * The text with each character encoded in UTF-8 that a URL does not permit in its path and its query. Half of a
	 * surrogate pair has no form in UTF-8. It gives an encoded question mark, which starts no query.
	 */
	private static String withEachCharacterPermitted(String text) {
		StringBuilder encoded = new StringBuilder(text.length());
		int i = 0;
		while (i < text.length()) {
			int start = i;
			while (i < text.length() && !isPermitted(text, i)) {
				i++;
			}
			// These characters go to the encoder together, so that the 2 halves of a surrogate pair stay together.
			if (i > start) {
				for (byte part : text.substring(start, i).getBytes(StandardCharsets.UTF_8)) {
					encoded.append(PERCENT).append(HEXADECIMAL.toHexDigits(part));
				}
			}
			if (i < text.length()) {
				encoded.append(text.charAt(i));
				i++;
			}
		}
		return encoded.toString();
	}

	/** @return {@code true} when a URL permits the character at the index; a percent sign only as the start of an escape */
	private static boolean isPermitted(String text, int i) {
		char character = text.charAt(i);
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z'
				|| character >= '0' && character <= '9' || PERMITTED_SYMBOLS.indexOf(character) >= 0
				|| character == PERCENT && isEscapeSequence(text, i);
	}

	/** @return {@code true} when 2 hexadecimal digits come after the percent sign at the index */
	private static boolean isEscapeSequence(String text, int percent) {
		return percent + 2 < text.length() && HexFormat.isHexDigit(text.charAt(percent + 1))
				&& HexFormat.isHexDigit(text.charAt(percent + 2));
	}

}
