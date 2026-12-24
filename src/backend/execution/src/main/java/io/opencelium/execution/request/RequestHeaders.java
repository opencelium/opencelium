package io.opencelium.execution.request;

import java.util.Locale;
import java.util.Set;

import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;

/**
 * The rules of the headers of a request. The request client applies them before it sends a request, and the preparation
 * of a node applies them before the first request of a run. So the client refuses no header that the preparation
 * accepted.
 */
public final class RequestHeaders {

	/** The headers that the HTTP client sets itself, in lower case: a value of a caller would replace or double them. */
	private static final Set<String> WRITTEN_BY_THE_HTTP_CLIENT = Set.of("connection", "content-length", "expect",
			"host", "transfer-encoding", "upgrade");

	/** The characters of a token of HTTP other than the letters and the digits. */
	private static final String TOKEN_SYMBOLS = "!#$%&'*+-.^_`|~";

	/** Spring keeps each media type that it reads in a cache of the JVM, so a very long one must not get there. */
	private static final int MAX_MEDIA_TYPE_CHARACTERS = 1000;

	private RequestHeaders() {
	}

	/**
	 * @param name the name of a header, in upper case or in lower case
	 * @return {@code true} for a header that the HTTP client sets itself from the URL, the body and its own rules:
	 *         {@code Host}, {@code Connection}, {@code Content-Length}, {@code Expect}, {@code Transfer-Encoding} and
	 *         {@code Upgrade}. Such a header of a caller has no effect.
	 */
	public static boolean isWrittenByTheHttpClient(String name) {
		return WRITTEN_BY_THE_HTTP_CLIENT.contains(name.toLowerCase(Locale.ROOT));
	}

	/**
	 * A line break in a header starts another header, and Apache HttpClient writes a header name as it is.
	 *
	 * @param name  the name of a header; {@code null} is not correct
	 * @param value the value of the header; {@code null} is not correct
	 * @return {@code true} when the name is a token of HTTP, and the value has only characters of ISO-8859-1 and no
	 *         control character other than a tab
	 */
	public static boolean isCorrect(String name, String value) {
		return isToken(name) && isFieldValue(value);
	}

	/**
	 * RestClient reads the header {@code Content-Type} of a request with a body, and it sends no request when it cannot
	 * read the header, for example for a charset that the JVM does not have. It does not read the header of a request
	 * without a body.
	 *
	 * @param value the value of the header {@code Content-Type}
	 * @return {@code true} when a request with a body can have the value; {@code false} also for a value with more than
	 *         {@value #MAX_MEDIA_TYPE_CHARACTERS} characters
	 */
	public static boolean isMediaTypeOfABody(String value) {
		if (!isFieldValue(value) || value.length() > MAX_MEDIA_TYPE_CHARACTERS) {
			return false;
		}
		try {
			MediaType.parseMediaType(value);
			return true;
		}
		catch (InvalidMediaTypeException incorrect) {
			// The exception is not kept: its text has the value.
			return false;
		}
	}

	private static boolean isToken(String name) {
		if (name == null || name.isEmpty()) {
			return false;
		}
		for (int i = 0; i < name.length(); i++) {
			char c = name.charAt(i);
			boolean letterOrDigit = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
			if (!letterOrDigit && TOKEN_SYMBOLS.indexOf(c) < 0) {
				return false;
			}
		}
		return true;
	}

	private static boolean isFieldValue(String value) {
		if (value == null) {
			return false;
		}
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (c != '\t' && (Character.isISOControl(c) || c > 0xFF)) {
				return false;
			}
		}
		return true;
	}

}
