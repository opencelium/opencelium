package io.opencelium.execution.request;

import java.util.Locale;
import java.util.Set;

/**
 * The rules of the method and of the headers of a request. The request client applies them before it sends a request. The
 * run of the authentication steps and the code of a node apply them earlier, to tell which part is incorrect. So the
 * client refuses no method and no header that they accepted. The value of the header {@code Content-Type} has no rule of
 * its own: it goes out as it is, also when it is no media type.
 */
public final class RequestHeaders {

	/** The headers that the HTTP client sets itself, in lower case: a value of a caller would replace or double them. */
	private static final Set<String> WRITTEN_BY_THE_HTTP_CLIENT = Set.of("connection", "content-length", "expect",
			"host", "transfer-encoding", "upgrade");

	/** The methods that no request has, in upper case. */
	private static final Set<String> FORBIDDEN_METHODS = Set.of("CONNECT", "TRACE");

	/** The characters of a token of HTTP other than the letters and the digits. */
	private static final String TOKEN_SYMBOLS = "!#$%&'*+-.^_`|~";

	private RequestHeaders() {
	}

	/**
	 * Refuses a request with a method that {@link #isPermittedMethod} does not accept or a header that {@link #isCorrect}
	 * does not accept.
	 *
	 * @throws IncorrectRequestException when the method or a header is not correct
	 */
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
		return isToken(name) && isValue(value);
	}

	/**
	 * @param text the name of a header, or an HTTP method; {@code null} is no token
	 * @return {@code true} for a token of HTTP: 1 or more ASCII letters, digits and symbols such as a hyphen, and no space
	 *         and no line break
	 */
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
	 * A request can go through a proxy with a username and a password. {@code CONNECT} opens a tunnel to another system
	 * through that proxy, and the answer to {@code TRACE} can repeat the header with the credentials of the proxy. A system
	 * can read a method without the case of the letters, so {@code trace} is not permitted either.
	 *
	 * @param method an HTTP method; {@code null} is not permitted
	 * @return {@code true} for each token of HTTP other than {@code CONNECT} and {@code TRACE}, also for a method that HTTP
	 *         does not define
	 */
	public static boolean isPermittedMethod(String method) {
		return isToken(method) && !FORBIDDEN_METHODS.contains(method.toUpperCase(Locale.ROOT));
	}

	/**
	 * @param value the value of a header, also a media type; {@code null} is not correct
	 * @return {@code true} when the value has only characters of ISO-8859-1 and no control character other than a tab
	 */
	public static boolean isValue(String value) {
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
