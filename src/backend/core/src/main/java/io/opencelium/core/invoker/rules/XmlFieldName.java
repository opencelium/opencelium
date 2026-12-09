package io.opencelium.core.invoker.rules;

/**
 * The names of the fields of an XML body. A field of an XML body stands for an element, an attribute of an element or
 * the text of an element:
 * <ul>
 * <li>An element has an XML name with an optional prefix: {@code ticket} or {@code p:ticket}.</li>
 * <li>An attribute has {@code @} and such a name: {@code @id}, {@code @p:state} or a namespace {@code @xmlns:p}.</li>
 * <li>The text of an element has the name {@code #text}.</li>
 * </ul>
 * An XML name is a name of XML 1.0 without a colon: it starts with a letter, {@code _} or another character of the
 * name start characters of XML 1.0, also outside ASCII, and goes on with these, digits, {@code -}, {@code .} and the
 * other name characters. The prefix and the local part are such names, and a name has at most 1 colon. The declaration
 * of a prefix is not looked for: the body of a request or a response only shows the shape of the data.
 */
final class XmlFieldName {

	private static final String TEXT = "#text";

	private static final char ATTRIBUTE_MARK = '@';

	private static final char PREFIX_SEPARATOR = ':';

	private XmlFieldName() {
	}

	/**
	 * @param name the name of a field; {@code null} when the field has none
	 * @return {@code true} for the name of an attribute, that starts with {@code @}, and for {@code #text}; the name
	 *         does not need to be correct
	 */
	static boolean isAttributeOrText(String name) {
		return name != null && (name.equals(TEXT) || !name.isEmpty() && name.charAt(0) == ATTRIBUTE_MARK);
	}

	/**
	 * @param name the name of a field of an XML body
	 * @return {@code true} when the name is the name of an element, of an attribute or {@code #text}
	 */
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

	/** @return {@code true} when the characters from the start to the end are an XML name without a colon */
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

	/** The name start characters of XML 1.0, fifth edition, without the colon. */
	private static boolean isNameStart(int character) {
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z' || character == '_'
				|| character >= 0xC0 && character <= 0xD6 || character >= 0xD8 && character <= 0xF6
				|| character >= 0xF8 && character <= 0x2FF || character >= 0x370 && character <= 0x37D
				|| character >= 0x37F && character <= 0x1FFF || character >= 0x200C && character <= 0x200D
				|| character >= 0x2070 && character <= 0x218F || character >= 0x2C00 && character <= 0x2FEF
				|| character >= 0x3001 && character <= 0xD7FF || character >= 0xF900 && character <= 0xFDCF
				|| character >= 0xFDF0 && character <= 0xFFFD || character >= 0x10000 && character <= 0xEFFFF;
	}

	/** The name characters of XML 1.0, fifth edition, without the colon. */
	private static boolean isNameCharacter(int character) {
		return isNameStart(character) || character == '-' || character == '.' || character >= '0' && character <= '9'
				|| character == 0xB7 || character >= 0x300 && character <= 0x36F
				|| character >= 0x203F && character <= 0x2040;
	}

}
