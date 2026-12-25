package io.opencelium.execution.request;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.invoker.PlaceholderText;

/**
 * The URL of a node that has an address and the values of its placeholders, and the request URL that it gives with its
 * parameters. {@link NodeUrlText} makes it from the URL in the workflow, and {@link PageUrl} from the URL that a page of a
 * list gives.
 * <p>
 * The scheme, the user information, the host and the port go into the request URL as they are, because
 * {@link RequestNodeAddress} accepts only characters that a URL permits there. After them, the class encodes each
 * character that a URL does not permit, for example a space, and it changes no other one. An escape sequence such as
 * {@code %2F} stays, and a percent sign that starts none is encoded.
 * <p>
 * The class divides the URL at the end of the host before it encodes a character or adds a parameter. Thus neither can
 * move that end, and the request goes to the host of the address. A URL can have megabytes, so each operation goes through
 * it a fixed number of times. The object has no text form of its own, because a URL can hold a credential.
 */
public final class RequestNodeUrl {

	private static final char AT = '@';

	private static final String NUMBER_SIGN = "#";

	private static final char QUERY_START = '?';

	private static final char PARAMETER_END = '&';

	private static final char NAME_END = '=';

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

	/** The encoded path and query, with the name of each path parameter in braces at the place of its text. */
	private final String pathAndQuery;

	private RequestNodeUrl(RequestAddress address, String beforeThePath, String pathAndQuery) {
		this.address = address;
		this.beforeThePath = beforeThePath;
		this.pathAndQuery = pathAndQuery;
	}

	/**
	 * @param start        the text of the URL before the path in the workflow. Each character stands for itself. A value of
	 *                     an item can also give the start of the path there, for example {@code https://example.com/api}.
	 * @param pathAndQuery the text after it, already encoded, with the name of each path parameter in braces
	 * @return the URL; empty when it has no address
	 * @throws ItemLimitException when the encoded path and query have more than {@value RequestLimits#MAX_CHARACTERS}
	 *                            characters together, with the names of the path parameters in braces
	 */
	static Optional<RequestNodeUrl> of(String start, String pathAndQuery) {
		return addressOf(start).map(address -> {
			int endOfHost = RequestNodeAddress.endOfHost(start);
			String startOfThePath = withEachCharacterPermitted(start.substring(endOfHost),
					RequestLimits.MAX_CHARACTERS - pathAndQuery.length());
			return new RequestNodeUrl(address, start.substring(0, endOfHost), startOfThePath + pathAndQuery);
		});
	}

	/**
	 * @param url the URL of a request that {@link PageUrl} gave. It is encoded, and it has no path parameter, so it stays
	 *            as it is.
	 */
	public static RequestNodeUrl ofAPage(URI url) {
		return of(url.toString(), "").orElseThrow();
	}

	/**
	 * @param start as in {@link #of}
	 * @return the address of the URL; empty when it has none
	 */
	static Optional<RequestAddress> addressOf(String start) {
		int endOfHost = RequestNodeAddress.endOfHost(start);
		// The fragment of the node is not in the text. This number sign is the one of a value, and it would end the host.
		if (endOfHost < 0 || start.startsWith(NUMBER_SIGN, endOfHost)) {
			return Optional.empty();
		}
		return RequestNodeAddress.ofPlainText(start.substring(0, endOfHost));
	}

	/** @return the scheme, the host and the port that the request goes to */
	public RequestAddress address() {
		return address;
	}

	/** @return {@code true} when the URL has a username or a password, also an empty one */
	public boolean hasUserInformation() {
		return beforeThePath.indexOf(AT) >= 0;
	}

	/**
	 * @param name the name of a query parameter, not encoded
	 * @return {@code true} when the query of the URL has a parameter with this name, also without a value. An external
	 *         system decodes a name, so {@code start%41t} has the name {@code startAt}. The case of a name is important.
	 */
	public boolean hasQueryParameter(String name) {
		int queryStart = pathAndQuery.indexOf(QUERY_START);
		int start = queryStart < 0 ? pathAndQuery.length() : queryStart + 1;
		while (start < pathAndQuery.length()) {
			int next = pathAndQuery.indexOf(PARAMETER_END, start);
			int end = next < 0 ? pathAndQuery.length() : next;
			int equals = pathAndQuery.indexOf(NAME_END, start, end);
			String encoded = pathAndQuery.substring(start, equals < 0 ? end : equals);
			// Each percent sign of the text starts a correct escape sequence, so the decoder refuses nothing.
			if (URLDecoder.decode(encoded, StandardCharsets.UTF_8).equals(name)) {
				return true;
			}
			start = end + 1;
		}
		return false;
	}

	/**
	 * @param pathTexts the text of each path parameter, by the name of its {@code :name} part. Each one is encoded as 1
	 *                  part of a path, so it has no slash and no question mark that divides the URL.
	 * @param query     the query parameters, already encoded, for example {@code state=new&page=2}; they come after the
	 *                  query of the URL. An empty text adds nothing.
	 * @return the request URL
	 * @throws IllegalStateException when the request URL does not have the address of this URL; the message shows no part
	 *                               of the URL
	 */
	public URI with(Map<String, String> pathTexts, String query) {
		StringBuilder url = new StringBuilder(beforeThePath)
			.append(PlaceholderText.replacePlaceholders(pathAndQuery, pathTexts::get));
		if (!query.isEmpty()) {
			url.append(pathAndQuery.indexOf(QUERY_START) < 0 ? QUERY_START : PARAMETER_END).append(query);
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
	 *
	 * @param maxCharacters the most characters that the encoded text can have; 1 character can become 9
	 * @throws ItemLimitException when the encoded text has more characters; the work stops before it writes them
	 */
	static String withEachCharacterPermitted(String text, long maxCharacters) {
		refuseAbove(maxCharacters, text.length());
		StringBuilder encoded = new StringBuilder(text.length());
		int i = 0;
		while (i < text.length()) {
			int start = i;
			while (i < text.length() && !isPermitted(text, i)) {
				i++;
			}
			// These characters go to the encoder together, so that the 2 halves of a surrogate pair stay together.
			if (i > start) {
				byte[] parts = text.substring(start, i).getBytes(StandardCharsets.UTF_8);
				// Each byte becomes 3 characters, and each character after them becomes 1 or more.
				refuseAbove(maxCharacters, encoded.length() + 3L * parts.length + text.length() - i);
				for (byte part : parts) {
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

	private static void refuseAbove(long maxCharacters, long characters) {
		if (characters > maxCharacters) {
			throw new ItemLimitException(ItemLimitException.Limit.CHARACTERS);
		}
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
