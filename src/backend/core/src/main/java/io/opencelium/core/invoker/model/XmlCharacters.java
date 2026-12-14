package io.opencelium.core.invoker.model;

/**
 * The character rule of XML 1.0: a text of an invoker file holds a tab, a line feed, a carriage return, and the
 * characters from U+0020 to U+D7FF, from U+E000 to U+FFFD and from U+10000 to U+10FFFF. No other character has a place
 * in XML, also not as a character reference, so a text with one of them is no part of an invoker file, and the XML
 * form of an invoker that holds it would be no well-formed XML.
 */
public final class XmlCharacters {

	private XmlCharacters() {
	}

	/**
	 * @param text a text
	 * @return {@code true} when each character of the text is a character that XML 1.0 can hold; a surrogate that has
	 *         no partner is no character
	 */
	public static boolean holdsOnly(String text) {
		int index = 0;
		while (index < text.length()) {
			int character = text.codePointAt(index);
			if (!isXmlCharacter(character)) {
				return false;
			}
			index += Character.charCount(character);
		}
		return true;
	}

	private static boolean isXmlCharacter(int character) {
		return character == 0x9 || character == 0xA || character == 0xD || character >= 0x20 && character <= 0xD7FF
				|| character >= 0xE000 && character <= 0xFFFD || character >= 0x10000 && character <= 0x10FFFF;
	}

}
