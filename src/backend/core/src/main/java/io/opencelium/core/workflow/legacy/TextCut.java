package io.opencelium.core.workflow.legacy;

final class TextCut {

	private static final int MAX_CHARACTERS_IN_AN_ERROR = 100;

	private TextCut() {
	}

	static String forAnError(String text) {
		return cut(text, MAX_CHARACTERS_IN_AN_ERROR);
	}

	static String cut(String text, int maxCharacters) {
		return text.codePointCount(0, text.length()) <= maxCharacters ? text
				: text.substring(0, text.offsetByCodePoints(0, maxCharacters));
	}

}
