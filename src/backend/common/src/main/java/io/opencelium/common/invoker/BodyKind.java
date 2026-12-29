package io.opencelium.common.invoker;

import java.util.Optional;

public enum BodyKind {

	JSON,

	XML,

	FORM,

	MULTIPART,

	TEXT;

	private static final String APPLICATION = "application";

	private static final String TEXT_TYPE = "text";

	/** Without {@code *}, which a token of HTTP can have: a wildcard is no media type of a body. */
	private static final String TOKEN_SYMBOLS = "!#$%&'+-.^_`|~";

	/**
	 * Not with the parser of Spring, which keeps the texts that it read in a cache. A control character is refused,
	 * because the text can become the header {@code Content-Type}, and a line break in it would start another header.
	 */
	public static Optional<BodyKind> of(String contentType) {
		if (hasControlCharacter(contentType)) {
			return Optional.empty();
		}
		int semicolon = contentType.indexOf(';');
		int end = semicolon < 0 ? contentType.length() : semicolon;
		int start = 0;
		while (start < end && isBlank(contentType.charAt(start))) {
			start++;
		}
		while (end > start && isBlank(contentType.charAt(end - 1))) {
			end--;
		}
		int slash = contentType.indexOf('/', start);
		if (slash < 0 || slash >= end || !isToken(contentType, start, slash) || !isToken(contentType, slash + 1, end)) {
			return Optional.empty();
		}
		return Optional.of(kindOf(contentType, start, slash, end));
	}

	private static BodyKind kindOf(String text, int start, int slash, int end) {
		int subtype = slash + 1;
		if (isCaseless(text, start, slash, APPLICATION) && isCaseless(text, subtype, end, "json")
				|| endsCaseless(text, subtype, end, "+json")) {
			return JSON;
		}
		boolean xmlType = isCaseless(text, start, slash, APPLICATION) || isCaseless(text, start, slash, TEXT_TYPE);
		if (xmlType && isCaseless(text, subtype, end, "xml") || endsCaseless(text, subtype, end, "+xml")) {
			return XML;
		}
		if (isCaseless(text, start, slash, APPLICATION)
				&& isCaseless(text, subtype, end, "x-www-form-urlencoded")) {
			return FORM;
		}
		if (isCaseless(text, start, slash, "multipart") && isCaseless(text, subtype, end, "form-data")) {
			return MULTIPART;
		}
		return TEXT;
	}

	private static boolean isCaseless(String text, int start, int end, String literal) {
		return end - start == literal.length() && text.regionMatches(true, start, literal, 0, literal.length());
	}

	private static boolean endsCaseless(String text, int start, int end, String suffix) {
		return end - start >= suffix.length()
				&& text.regionMatches(true, end - suffix.length(), suffix, 0, suffix.length());
	}

	private static boolean isToken(String text, int start, int end) {
		if (start >= end) {
			return false;
		}
		for (int i = start; i < end; i++) {
			char character = text.charAt(i);
			boolean token = isAsciiLetter(character) || character >= '0' && character <= '9'
					|| TOKEN_SYMBOLS.indexOf(character) >= 0;
			if (!token) {
				return false;
			}
		}
		return true;
	}

	private static boolean hasControlCharacter(String text) {
		for (int i = 0; i < text.length(); i++) {
			char character = text.charAt(i);
			if (Character.isISOControl(character) && character != '\t') {
				return true;
			}
		}
		return false;
	}

	private static boolean isBlank(char character) {
		return character == ' ' || character == '\t';
	}

	private static boolean isAsciiLetter(char character) {
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z';
	}

}
