package io.opencelium.core.invoker.model;

import java.util.Optional;

/**
 * The kind of a body, which its media type ({@code contentType}) gives:
 * <ul>
 * <li>{@link #JSON}: {@code application/json} and each type with the suffix {@code +json}.</li>
 * <li>{@link #XML}: {@code application/xml}, {@code text/xml} and each type with the suffix {@code +xml}.</li>
 * <li>{@link #FORM}: {@code application/x-www-form-urlencoded}.</li>
 * <li>{@link #MULTIPART}: {@code multipart/form-data}.</li>
 * <li>{@link #TEXT}: each other media type, a text or a binary content, for example {@code text/plain} or
 * {@code image/png}.</li>
 * </ul>
 * The type and the subtype are not case-sensitive, and the parameters, for example {@code charset}, do not change the
 * kind. A media type is a type and a subtype, each a token of the characters of an HTTP header that has no {@code *}:
 * a wildcard such as {@code application/*} is no media type of a body, because the header {@code Content-Type} names 1
 * type. A control character anywhere in the text, also in a parameter, makes it no media type: these are the control
 * characters of Unicode, U+0000 to U+001F and U+007F to U+009F, except the tab. The media type becomes the header
 * {@code Content-Type} of a request, and a line break in it would start another header. Spring reads a media type
 * with a cache of the texts that it has read, and a text of a file must not stay in memory after its check, so the
 * media type is read here, without a copy of the text.
 */
public enum BodyKind {

	JSON,

	XML,

	FORM,

	MULTIPART,

	TEXT;

	private static final String APPLICATION = "application";

	private static final String TEXT_TYPE = "text";

	/** The characters of a token in an HTTP header, without {@code *}. */
	private static final String TOKEN_SYMBOLS = "!#$%&'+-.^_`|~";

	/**
	 * @param contentType the text of the attribute {@code contentType} of a body
	 * @return the kind of the body; empty when the text is no media type of a type and a subtype, has a wildcard, or
	 *         has a control character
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

	/** @return {@code true} when the characters from the start to the end are the literal, in any case */
	private static boolean isCaseless(String text, int start, int end, String literal) {
		return end - start == literal.length() && text.regionMatches(true, start, literal, 0, literal.length());
	}

	/** @return {@code true} when the characters from the start to the end finish with the suffix, in any case */
	private static boolean endsCaseless(String text, int start, int end, String suffix) {
		return end - start >= suffix.length()
				&& text.regionMatches(true, end - suffix.length(), suffix, 0, suffix.length());
	}

	/** @return {@code true} when the characters from the start to the end are at least 1, all token characters */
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

	/**
	 * @return {@code true} when a character of the text is a control character of Unicode, U+0000 to U+001F or U+007F
	 *         to U+009F, other than the tab
	 */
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

	/** @return {@code true} for a letter A to Z or a to z, and for no other character */
	private static boolean isAsciiLetter(char character) {
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z';
	}

}
