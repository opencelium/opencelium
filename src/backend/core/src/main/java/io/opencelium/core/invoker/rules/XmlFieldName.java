package io.opencelium.core.invoker.rules;

final class XmlFieldName {

	private static final String TEXT = "#text";

	private static final char ATTRIBUTE_MARK = '@';

	private static final char PREFIX_SEPARATOR = ':';

	private XmlFieldName() {
	}

	static boolean isAttributeOrText(String name) {
		return name != null && (name.equals(TEXT) || !name.isEmpty() && name.charAt(0) == ATTRIBUTE_MARK);
	}

	static boolean isValid(String name) {
		if (name.equals(TEXT)) {
			return true;
		}
		int start = !name.isEmpty() && name.charAt(0) == ATTRIBUTE_MARK ? 1 : 0;
		int colon = name.indexOf(PREFIX_SEPARATOR, start);
		if (colon < 0) {
			return isNameWithoutColon(name, start, name.length());
		}
		return isNameWithoutColon(name, start, colon) && isNameWithoutColon(name, colon + 1, name.length());
	}

	private static boolean isNameWithoutColon(String text, int start, int end) {
		if (start >= end) {
			return false;
		}
		int i = start;
		boolean first = true;
		while (i < end) {
			int character = text.codePointAt(i);
			if (first ? !isNameStart(character) : !isNameCharacter(character)) {
				return false;
			}
			first = false;
			i += Character.charCount(character);
		}
		return true;
	}

	/** This method and {@link #isNameCharacter} have the characters of XML 1.0, fifth edition, without the colon. */
	private static boolean isNameStart(int character) {
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z' || character == '_'
				|| character >= 0xC0 && character <= 0xD6 || character >= 0xD8 && character <= 0xF6
				|| character >= 0xF8 && character <= 0x2FF || character >= 0x370 && character <= 0x37D
				|| character >= 0x37F && character <= 0x1FFF || character >= 0x200C && character <= 0x200D
				|| character >= 0x2070 && character <= 0x218F || character >= 0x2C00 && character <= 0x2FEF
				|| character >= 0x3001 && character <= 0xD7FF || character >= 0xF900 && character <= 0xFDCF
				|| character >= 0xFDF0 && character <= 0xFFFD || character >= 0x10000 && character <= 0xEFFFF;
	}

	private static boolean isNameCharacter(int character) {
		return isNameStart(character) || character == '-' || character == '.' || character >= '0' && character <= '9'
				|| character == 0xB7 || character >= 0x300 && character <= 0x36F
				|| character >= 0x203F && character <= 0x2040;
	}

}
