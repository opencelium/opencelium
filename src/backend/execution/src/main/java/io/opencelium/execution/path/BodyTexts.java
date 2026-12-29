package io.opencelium.execution.path;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code concat()} joins these texts, so they must have the form of a {@link LinkedHashMap} and an {@link ArrayList}.
 * Those copy the text of each level into the level above it. No log line and no error may show a text, because the body
 * can hold a credential.
 */
final class BodyTexts {

	private final EvaluationGuard guard;

	BodyTexts(EvaluationGuard guard) {
		this.guard = guard;
	}

	Map<String, Object> newObject() {
		return new TextObject();
	}

	List<Object> newArray() {
		return new TextArray();
	}

	private String textOf(Object value) {
		// concat() asks for the text of 1 object at thousands of places, and Jayway asks for the one of the full body
		// at each call of a function with a path as its argument: both without a check.
		guard.checkNow();
		StringBuilder text = new StringBuilder();
		write(value, text);
		return text.toString();
	}

	private void write(Object value, StringBuilder text) {
		guard.check();
		switch (value) {
			case TextObject object -> {
				text.append('{');
				String separator = "";
				for (Map.Entry<String, Object> entry : object.entrySet()) {
					text.append(separator).append(entry.getKey()).append('=');
					write(entry.getValue(), text);
					separator = ", ";
				}
				text.append('}');
			}
			case TextArray array -> {
				text.append('[');
				String separator = "";
				for (Object element : array) {
					text.append(separator);
					write(element, text);
					separator = ", ";
				}
				text.append(']');
			}
			case null, default -> text.append(value);
		}
	}

	private final class TextObject extends LinkedHashMap<String, Object> {

		private static final long serialVersionUID = 1L;

		@Override
		public String toString() {
			return textOf(this);
		}

	}

	private final class TextArray extends ArrayList<Object> {

		private static final long serialVersionUID = 1L;

		@Override
		public String toString() {
			return textOf(this);
		}

	}

}
