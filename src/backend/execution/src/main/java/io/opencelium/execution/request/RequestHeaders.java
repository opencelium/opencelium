package io.opencelium.execution.request;

import java.util.Locale;
import java.util.Set;

public final class RequestHeaders {

	/** A value of a caller would replace or double the one of the HTTP client. */
	private static final Set<String> WRITTEN_BY_THE_HTTP_CLIENT = Set.of("connection", "content-length", "expect",
			"host", "transfer-encoding", "upgrade");

	private static final Set<String> FORBIDDEN_METHODS = Set.of("CONNECT", "TRACE");

	private static final String TOKEN_SYMBOLS = "!#$%&'*+-.^_`|~";

	private RequestHeaders() {
	}

	public static void check(PreparedRequest request) {
		if (!isPermittedMethod(request.method())) {
			throw new IncorrectRequestException("The request has a method that is not permitted.");
		}
		request.headers().forEach((name, value) -> {
			if (!isCorrect(name, value)) {
				throw new IncorrectRequestException(
						"The request has a header name or a header value that is not valid.");
			}
		});
	}

	public static boolean isWrittenByTheHttpClient(String name) {
		return WRITTEN_BY_THE_HTTP_CLIENT.contains(name.toLowerCase(Locale.ROOT));
	}

	/** A line break in a header starts another header, and Apache HttpClient writes a header name as it is. */
	public static boolean isCorrect(String name, String value) {
		return isToken(name) && isValue(value);
	}

	public static boolean isToken(String text) {
		if (text == null || text.isEmpty()) {
			return false;
		}
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			boolean letterOrDigit = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
			if (!letterOrDigit && TOKEN_SYMBOLS.indexOf(c) < 0) {
				return false;
			}
		}
		return true;
	}

	/**
	 * A request can go through a proxy with credentials. {@code CONNECT} opens a tunnel to another system there, and
	 * the answer to {@code TRACE} can repeat the header with these credentials. A system can read a method without the
	 * case of its letters.
	 */
	public static boolean isPermittedMethod(String method) {
		return isToken(method) && !FORBIDDEN_METHODS.contains(method.toUpperCase(Locale.ROOT));
	}

	public static boolean isValue(String value) {
		if (value == null) {
			return false;
		}
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			// Apache HttpClient sends a character above 0xFF as a question mark.
			if (c != '\t' && (Character.isISOControl(c) || c > 0xFF)) {
				return false;
			}
		}
		return true;
	}

}
