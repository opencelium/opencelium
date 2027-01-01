package io.opencelium.core.workflow.legacy;

final class TextCut {

	private TextCut() {
	}

	static String cut(String text, int maxCharacters) {
		return text.codePointCount(0, text.length()) <= maxCharacters ? text
				: text.substring(0, text.offsetByCodePoints(0, maxCharacters));
	}

}
