package io.opencelium.execution.request;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.invoker.PlaceholderText;

/**
 * No record and no {@code toString()}: the URL can hold a credential. The class divides the URL at the end of the host
 * before it encodes a character or adds a parameter, so that neither can move this end.
 */
public final class RequestNodeUrl {

	private static final char AT = '@';

	private static final String NUMBER_SIGN = "#";

	private static final char QUERY_START = '?';

	private static final char PARAMETER_END = '&';

	private static final char NAME_END = '=';

	private static final char PERCENT = '%';

	private static final String PERMITTED_SYMBOLS = "-._~!$&'()*+,;=:@/?";

	private static final HexFormat HEXADECIMAL = HexFormat.of().withUpperCase();

	private final RequestAddress address;

	private final String beforeThePath;

	private final String pathAndQuery;

	private RequestNodeUrl(RequestAddress address, String beforeThePath, String pathAndQuery) {
		this.address = address;
		this.beforeThePath = beforeThePath;
		this.pathAndQuery = pathAndQuery;
	}

	static Optional<RequestNodeUrl> of(String start, String pathAndQuery) {
		return addressOf(start).map(address -> {
			int endOfHost = RequestNodeAddress.endOfHost(start);
			String startOfThePath = withEachCharacterPermitted(start.substring(endOfHost),
					RequestLimits.MAX_CHARACTERS - pathAndQuery.length());
			return new RequestNodeUrl(address, start.substring(0, endOfHost), startOfThePath + pathAndQuery);
		});
	}

	public static RequestNodeUrl ofAPage(URI url) {
		return of(url.toString(), "").orElseThrow();
	}

	static Optional<RequestAddress> addressOf(String start) {
		int endOfHost = RequestNodeAddress.endOfHost(start);
		// A number sign here comes from a value. After its encoding, the URL would have no host.
		if (endOfHost < 0 || start.startsWith(NUMBER_SIGN, endOfHost)) {
			return Optional.empty();
		}
		return RequestNodeAddress.ofPlainText(start.substring(0, endOfHost));
	}

	public RequestAddress address() {
		return address;
	}

	public boolean hasUserInformation() {
		return beforeThePath.indexOf(AT) >= 0;
	}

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
	 * Does not encode {@code pathTexts} and {@code query}: a slash or a question mark in them can change the path or
	 * the query.
	 */
	public URI with(Map<String, String> pathTexts, String query) {
		StringBuilder url = new StringBuilder(beforeThePath)
			.append(PlaceholderText.replacePlaceholders(pathAndQuery, pathTexts::get));
		if (!query.isEmpty()) {
			url.append(pathAndQuery.indexOf(QUERY_START) < 0 ? QUERY_START : PARAMETER_END).append(query);
		}
		String text = url.toString();
		// The last check before a request: the HTTP client connects to the host that this reader finds.
		if (!RequestAddress.ofPlainUrl(text).equals(Optional.of(address))) {
			throw new IllegalStateException("The request URL has another address than the URL of the node.");
		}
		return URI.create(text);
	}

	static String withEachCharacterPermitted(String text, long maxCharacters) {
		refuseAbove(maxCharacters, text.length());
		StringBuilder encoded = new StringBuilder(text.length());
		int i = 0;
		while (i < text.length()) {
			int start = i;
			while (i < text.length() && !isPermitted(text, i)) {
				i++;
			}
			if (i > start) {
				// All these characters together, so that the 2 halves of a surrogate pair stay together.
				byte[] parts = text.substring(start, i).getBytes(StandardCharsets.UTF_8);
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

	private static boolean isPermitted(String text, int i) {
		char character = text.charAt(i);
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z'
				|| character >= '0' && character <= '9' || PERMITTED_SYMBOLS.indexOf(character) >= 0
				|| character == PERCENT && isEscapeSequence(text, i);
	}

	private static boolean isEscapeSequence(String text, int percent) {
		return percent + 2 < text.length() && HexFormat.isHexDigit(text.charAt(percent + 1))
				&& HexFormat.isHexDigit(text.charAt(percent + 2));
	}

}
