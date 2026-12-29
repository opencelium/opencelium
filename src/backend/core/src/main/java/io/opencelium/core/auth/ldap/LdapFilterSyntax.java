package io.opencelium.core.auth.ldap;

/**
 * The LDAP provider of the JDK parses a filter only when it searches on a connection, so the check of a setting needs
 * its own parser of RFC 4515.
 */
final class LdapFilterSyntax {

	private final String text;

	private int position;

	private LdapFilterSyntax(String text) {
		this.text = text;
	}

	static boolean isFilter(String text) {
		LdapFilterSyntax syntax = new LdapFilterSyntax(text);
		return syntax.filter() && syntax.position == text.length();
	}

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

	private boolean descriptionOrOid() {
		if (isDigit(peek())) {
			return numericOid();
		}
		return isLetter(peek()) && keyCharacters();
	}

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

	private boolean keyCharacters() {
		int start = position;
		while (isLetter(peek()) || isDigit(peek()) || peek() == '-' || peek() == '_') {
			position++;
		}
		return position > start;
	}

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

	/** NUL after the end of the text: no part of a filter accepts it. */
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
