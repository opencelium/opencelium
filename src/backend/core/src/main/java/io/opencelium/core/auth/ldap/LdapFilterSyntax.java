package io.opencelium.core.auth.ldap;

/**
 * The syntax of an LDAP search filter, as RFC 4515 gives it: a filter in parentheses with the operators {@code &},
 * {@code |} and {@code !}, and the items for equality, presence, substring, ordering, approximate match and extensible
 * match. The JDK provider parses a filter only when it searches on a connection, so a rule that must refuse a filter
 * that is not a filter, before any request, examines the text here. The check examines the form and not the meaning:
 * it does not know the attributes of an LDAP directory.
 * <p>
 * A value holds no unescaped {@code (}, {@code )}, {@code \} or NUL; a {@code \} is followed by 2 hexadecimal digits;
 * a {@code *} is only in the value of an equality item, where it makes a presence or a substring item.
 */
final class LdapFilterSyntax {

	private final String text;

	private int position;

	private LdapFilterSyntax(String text) {
		this.text = text;
	}

	/**
	 * @param text a text for a search filter
	 * @return {@code true} when the whole text is 1 filter of the syntax of RFC 4515
	 */
	static boolean isFilter(String text) {
		LdapFilterSyntax syntax = new LdapFilterSyntax(text);
		return syntax.filter() && syntax.position == text.length();
	}

	/** {@code filter = "(" filtercomp ")"} */
	private boolean filter() {
		if (!consume('(')) {
			return false;
		}
		boolean valid = switch (peek()) {
			case '&', '|' -> {
				position++;
				yield filterList();
			}
			case '!' -> {
				position++;
				yield filter();
			}
			default -> item();
		};
		return valid && consume(')');
	}

	/** {@code filterlist = 1*filter} */
	private boolean filterList() {
		if (peek() != '(') {
			return false;
		}
		while (peek() == '(') {
			if (!filter()) {
				return false;
			}
		}
		return true;
	}

	/** A simple, presence, substring or extensible item. */
	private boolean item() {
		boolean hasAttribute = peek() != ':';
		if (hasAttribute && !attributeDescription()) {
			return false;
		}
		if (peek() == ':') {
			return extensible(hasAttribute);
		}
		return switch (peek()) {
			case '=' -> {
				position++;
				yield value(true);
			}
			case '~', '>', '<' -> {
				position++;
				yield consume('=') && value(false);
			}
			default -> false;
		};
	}

	/**
	 * {@code [":dn"] [":" matchingrule] ":=" value} after an optional attribute: without an attribute, the matching
	 * rule is necessary.
	 */
	private boolean extensible(boolean hasAttribute) {
		boolean hasRule = false;
		boolean hasDnAttributes = false;
		while (consume(':')) {
			if (peek() == '=') {
				position++;
				return (hasAttribute || hasRule) && value(false);
			}
			if (!hasDnAttributes && !hasRule && text.regionMatches(true, position, "dn:", 0, 3)) {
				position += 2;
				hasDnAttributes = true;
			}
			else if (!hasRule && descriptionOrOid()) {
				hasRule = true;
			}
			else {
				return false;
			}
		}
		return false;
	}

	/** {@code attributedescription = attributetype *( ";" option )} */
	private boolean attributeDescription() {
		if (!descriptionOrOid()) {
			return false;
		}
		while (peek() == ';') {
			position++;
			if (!keyCharacters()) {
				return false;
			}
		}
		return true;
	}

	/** A descriptor that starts with a letter, or a numeric OID of numbers and dots. */
	private boolean descriptionOrOid() {
		if (isDigit(peek())) {
			return numericOid();
		}
		return isLetter(peek()) && keyCharacters();
	}

	/** {@code numericoid = number 1*( "." number )} */
	private boolean numericOid() {
		if (!digits()) {
			return false;
		}
		int dots = 0;
		while (peek() == '.') {
			position++;
			if (!digits()) {
				return false;
			}
			dots++;
		}
		return dots > 0;
	}

	private boolean digits() {
		int start = position;
		while (isDigit(peek())) {
			position++;
		}
		return position > start;
	}

	/** At least 1 letter, digit, hyphen or underscore. */
	private boolean keyCharacters() {
		int start = position;
		while (isLetter(peek()) || isDigit(peek()) || peek() == '-' || peek() == '_') {
			position++;
		}
		return position > start;
	}

	/**
	 * {@code valueencoding}: each character is a normal character or an escape of 2 hexadecimal digits. The value ends
	 * before the next {@code )}.
	 *
	 * @param allowStar whether an unescaped {@code *} is part of the value, as in a substring item
	 */
	private boolean value(boolean allowStar) {
		while (position < text.length() && peek() != ')') {
			char character = peek();
			if (character == '(' || character == '\0' || character == '*' && !allowStar) {
				return false;
			}
			if (character == '\\') {
				if (position + 2 >= text.length() || !isHex(text.charAt(position + 1))
						|| !isHex(text.charAt(position + 2))) {
					return false;
				}
				position += 2;
			}
			position++;
		}
		return true;
	}

	private boolean consume(char expected) {
		if (peek() == expected) {
			position++;
			return true;
		}
		return false;
	}

	/** The character at the position, or NUL after the end of the text, which no part of a filter accepts. */
	private char peek() {
		return position < text.length() ? text.charAt(position) : '\0';
	}

	private static boolean isLetter(char character) {
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z';
	}

	private static boolean isDigit(char character) {
		return character >= '0' && character <= '9';
	}

	private static boolean isHex(char character) {
		return isDigit(character) || character >= 'a' && character <= 'f' || character >= 'A' && character <= 'F';
	}

}
