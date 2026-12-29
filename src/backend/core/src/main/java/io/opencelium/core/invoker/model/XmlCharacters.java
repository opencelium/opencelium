package io.opencelium.core.invoker.model;

public final class XmlCharacters {

	private XmlCharacters() {
	}

	/**
	 * For a text that did not come through the XML reader, for example a JSON text with the escape of U+0001. An
	 * invoker file with such a character is not well-formed, and a character reference does not help.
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
